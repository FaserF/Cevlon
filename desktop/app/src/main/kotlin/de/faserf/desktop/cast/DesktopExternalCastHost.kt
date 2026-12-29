// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.cast

import de.faserf.cast.receivers.DlnaDmrReceiver
import de.faserf.cast.receivers.ExternalCastPlaybackState
import de.faserf.cast.receivers.ExternalCastReceiverCallback
import de.faserf.cast.receivers.IncomingExternalCastEvent
import de.faserf.cast.receivers.WsCastFrameProtocol
import de.faserf.cast.receivers.YouTubeLoungeReceiver
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.audio.DesktopSpotifyConnectReceiver
import de.faserf.desktop.linux.LinuxAirPlayBridge
import de.faserf.desktop.linux.LinuxPlatform
import de.faserf.tvshell.CastReceiverConfig
import java.io.Closeable
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Coordinates all external Cast receivers on Linux TV OS, HA Add-on HDMI, and Windows Desktop:
 * - Spotify Connect (`librespot-java`, now enabled on Linux as well as Windows)
 * - YouTube Lounge MDX + DIAL SSDP (`YouTubeLoungeReceiver`)
 * - UPnP / DLNA MediaRenderer (`DlnaDmrReceiver`)
 * - Optional AirPlay 2 / RAOP (`LinuxAirPlayBridge` wrapping `uxplay`)
 * - `/ws/cast` H.264 + PCM screen/audio mirror sink piped to `mpv` when active
 */
class DesktopExternalCastHost(
    private val dataDir: File,
    private val deviceNameProvider: () -> String,
    private val initialYoutubeScreenIdProvider: () -> String = { "" },
    private val onYoutubeScreenIdAllocated: (String) -> Unit = {},
    private val onEvent: (IncomingExternalCastEvent) -> Unit,
    private val playbackStateProvider: () -> ExternalCastPlaybackState = { ExternalCastPlaybackState() },
) : Closeable {
    private val spotifyConnect = DesktopSpotifyConnectReceiver(
        dataDir = dataDir,
        deviceNameProvider = deviceNameProvider,
    )
    private var youtubeLounge: YouTubeLoungeReceiver? = null
    private var dlnaDmr: DlnaDmrReceiver? = null
    private var airPlayBridge: LinuxAirPlayBridge? = null
    private var mpvMirrorProcess: Process? = null
    private val mirrorActive = AtomicBoolean(false)

    @Volatile var currentConfig: CastReceiverConfig = CastReceiverConfig()
        private set
    @Volatile var youtubePairingCode: String = ""
        private set
    @Volatile var pairedYoutubeClients: List<String> = emptyList()
        private set

    private val callback = ExternalCastReceiverCallback { event ->
        when (event) {
            is IncomingExternalCastEvent.PairingCodeUpdated -> youtubePairingCode = event.code
            is IncomingExternalCastEvent.RemoteClientsUpdated -> pairedYoutubeClients = event.clientNames
            else -> Unit
        }
        onEvent(event)
    }

    fun refreshYoutubePairingCode(): String? = youtubeLounge?.refreshPairingCode()?.also { youtubePairingCode = it }

    fun resetYoutubePairing(): String? = youtubeLounge?.resetAndUnlinkAll()?.also {
        youtubePairingCode = it
        pairedYoutubeClients = emptyList()
    }

    fun publishPlaybackState(state: ExternalCastPlaybackState) {
        youtubeLounge?.publishPlaybackState(state)
    }

    fun applyConfig(config: CastReceiverConfig) {
        currentConfig = config
        val devName = deviceNameProvider().ifBlank { "Cevlon TV" }
        // Spotify Connect
        if (config.spotifyConnectEnabled) {
            runCatching { spotifyConnect.start() }
                .onFailure { DesktopLog.w(TAG, it) { "Spotify Connect failed to start" } }
        } else {
            runCatching { spotifyConnect.stop() }
        }
        // YouTube Lounge MDX / DIAL
        if (config.youtubeLoungeEnabled) {
            if (youtubeLounge == null) {
                youtubeLounge = YouTubeLoungeReceiver(
                    deviceName = devName,
                    initialScreenId = initialYoutubeScreenIdProvider(),
                    callback = callback,
                    onScreenIdAllocated = onYoutubeScreenIdAllocated,
                ).also {
                    runCatching { it.start() }
                        .onFailure { err -> DesktopLog.w(TAG, err) { "YouTube Lounge receiver failed to start" } }
                }
            }
        } else {
            youtubeLounge?.close()
            youtubeLounge = null
        }
        // DLNA MediaRenderer
        if (config.dlnaDmrEnabled) {
            if (dlnaDmr == null) {
                dlnaDmr = DlnaDmrReceiver(
                    deviceName = devName,
                    callback = callback,
                    playbackStateProvider = playbackStateProvider,
                ).also {
                    runCatching { it.start() }
                        .onFailure { err -> DesktopLog.w(TAG, err) { "DLNA DMR receiver failed to start" } }
                }
            }
        } else {
            dlnaDmr?.close()
            dlnaDmr = null
        }
        // Optional AirPlay (Linux uxplay)
        if (LinuxPlatform.isLinux() && config.airplayEnabled) {
            val bridge = airPlayBridge ?: LinuxAirPlayBridge(deviceName = devName).also { airPlayBridge = it }
            if (bridge.isInstalled()) {
                bridge.start().onFailure { DesktopLog.w(TAG, it) { "AirPlay bridge failed to start" } }
            }
        } else {
            airPlayBridge?.close()
            airPlayBridge = null
        }
    }

    /** Handles binary `/ws/cast` H.264/PCM frames from Android `PhoneCastService`. */
    fun handleWsCastFrame(rawFrame: ByteArray) {
        if (!currentConfig.screenMirrorEnabled) return
        val frame = WsCastFrameProtocol.decode(rawFrame)
        if (frame.isStop) {
            stopScreenMirror()
            onEvent(IncomingExternalCastEvent.ScreenMirrorStopped())
            return
        }
        if (!frame.isAudio && frame.payload.isNotEmpty()) {
            pipeH264ToMpv(WsCastFrameProtocol.ensureAnnexB(frame.payload))
        }
        onEvent(IncomingExternalCastEvent.ScreenMirrorFrame(frame.isAudio, frame.timestampUs, frame.payload))
    }

    private fun pipeH264ToMpv(annexB: ByteArray) {
        try {
            if (mirrorActive.compareAndSet(false, true) || mpvMirrorProcess?.isAlive != true) {
                runCatching { mpvMirrorProcess?.destroy() }
                mpvMirrorProcess = ProcessBuilder(
                    "mpv",
                    "--no-terminal",
                    "--fs",
                    "--force-window=immediate",
                    "--profile=low-latency",
                    "--untimed",
                    "--demuxer=rawvideo",
                    "--demuxer-lavf-format=h264",
                    "--title=Cevlon Screen Mirror",
                    "-",
                ).redirectErrorStream(true).start()
            }
            mpvMirrorProcess?.outputStream?.let { out ->
                out.write(annexB)
                out.flush()
            }
        } catch (err: Exception) {
            DesktopLog.d(TAG) { "Screen mirror mpv pipe closed: ${err.message}" }
            stopScreenMirror()
        }
    }

    fun stopScreenMirror() {
        mirrorActive.set(false)
        val proc = mpvMirrorProcess
        mpvMirrorProcess = null
        runCatching { proc?.outputStream?.close() }
        runCatching { proc?.destroy() }
    }

    fun activeStatusSummary(): Map<String, Boolean> = mapOf(
        "spotify_connect" to currentConfig.spotifyConnectEnabled,
        "youtube_lounge" to (youtubeLounge != null),
        "dlna_dmr" to (dlnaDmr != null),
        "airplay" to (airPlayBridge?.isRunning() == true),
        "screen_mirror" to mirrorActive.get(),
    )

    override fun close() {
        stopScreenMirror()
        runCatching { spotifyConnect.stop() }
        runCatching { youtubeLounge?.close() }
        runCatching { dlnaDmr?.close() }
        runCatching { airPlayBridge?.close() }
        youtubeLounge = null
        dlnaDmr = null
        airPlayBridge = null
    }

    companion object {
        private const val TAG = "DesktopExternalCastHost"
    }
}
