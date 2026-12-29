// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.receivers.CastIdleReturnPolicy
import de.faserf.cast.receivers.DlnaDmrReceiver
import de.faserf.cast.receivers.ExternalCastPlaybackState
import de.faserf.cast.receivers.ExternalCastReceiverCallback
import de.faserf.cast.receivers.IncomingExternalCastEvent
import de.faserf.cast.receivers.NativeVirtualAppCastRouter
import de.faserf.cast.receivers.ProtocolTargetPreferences
import de.faserf.cast.receivers.VirtualAppCastTarget
import de.faserf.cast.receivers.YouTubeLoungeReceiver
import de.faserf.common.CastOnlySettings
import de.faserf.common.FaserfLogger
import de.faserf.mediahub.controller.searchCatalog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.Closeable

/**
 * Coordinates external Cast receivers on Android TV using `de.faserf:cast-core`
 * (SmartTube-style Official YouTube Lounge MDX/TV-Code pairing + UPnP/DLNA MediaRenderer).
 *
 * Launches and steers Cevlon's native Virtual Apps directly (zero generic cast UI).
 */
class AndroidExternalCastHost(
    private val deviceNameProvider: () -> String,
    private val initialYoutubeScreenIdProvider: () -> String = { "" },
    private val onYoutubeScreenIdAllocated: (String) -> Unit = {},
    private val onEvent: (IncomingExternalCastEvent) -> Unit,
    private val playbackStateProvider: () -> ExternalCastPlaybackState = { ExternalCastPlaybackState() },
) : Closeable {
    private var youtubeLounge: YouTubeLoungeReceiver? = null
    private var dlnaDmr: DlnaDmrReceiver? = null
    private val _youtubePairingCode = MutableStateFlow("")
    val youtubePairingCode: StateFlow<String> = _youtubePairingCode.asStateFlow()
    private val _pairedYoutubeClients = MutableStateFlow<List<String>>(emptyList())
    val pairedYoutubeClients: StateFlow<List<String>> = _pairedYoutubeClients.asStateFlow()

    private val callback = ExternalCastReceiverCallback { ev ->
        when (ev) {
            is IncomingExternalCastEvent.PairingCodeUpdated -> _youtubePairingCode.value = ev.code
            is IncomingExternalCastEvent.RemoteClientsUpdated -> _pairedYoutubeClients.value = ev.clientNames
            else -> Unit
        }
        onEvent(ev)
    }

    fun applySettings(settings: CastOnlySettings) {
        val devName = deviceNameProvider().ifBlank { "Android TV" }
        if (settings.youtubeLoungeEnabled) {
            if (youtubeLounge == null) {
                youtubeLounge = YouTubeLoungeReceiver(
                    deviceName = devName,
                    initialScreenId = initialYoutubeScreenIdProvider(),
                    callback = callback,
                    onScreenIdAllocated = onYoutubeScreenIdAllocated,
                ).also {
                    runCatching { it.start() }
                        .onFailure { err -> FaserfLogger.w(TAG, "YouTube Lounge receiver start failed", err) }
                }
            }
        } else {
            youtubeLounge?.close()
            youtubeLounge = null
            _youtubePairingCode.value = ""
            _pairedYoutubeClients.value = emptyList()
        }

        if (settings.dlnaDmrEnabled) {
            if (dlnaDmr == null) {
                dlnaDmr = DlnaDmrReceiver(
                    deviceName = devName,
                    callback = callback,
                    playbackStateProvider = playbackStateProvider,
                ).also {
                    runCatching { it.start() }
                        .onFailure { err -> FaserfLogger.w(TAG, "DLNA DMR receiver start failed", err) }
                }
            }
        } else {
            dlnaDmr?.close()
            dlnaDmr = null
        }
    }

    fun refreshYoutubePairingCode(): String? = youtubeLounge?.refreshPairingCode()?.also { _youtubePairingCode.value = it }

    fun resetYoutubePairing(): String? = youtubeLounge?.resetAndUnlinkAll()?.also {
        _youtubePairingCode.value = it
        _pairedYoutubeClients.value = emptyList()
    }

    fun publishPlaybackState(state: ExternalCastPlaybackState) {
        youtubeLounge?.publishPlaybackState(state)
    }

    fun activeProtocolSummary(): List<String> = buildList {
        add("Cevlon Cast")
        if (youtubeLounge != null) add("YouTube Lounge")
        if (dlnaDmr != null) add("DLNA DMR")
    }

    override fun close() {
        if (activeInstance === this) activeInstance = null
        runCatching { youtubeLounge?.close() }
        runCatching { dlnaDmr?.close() }
        youtubeLounge = null
        dlnaDmr = null
    }

    companion object {
        private const val TAG = "AndroidExternalCastHost"

        @Volatile
        var activeInstance: AndroidExternalCastHost? = null
            internal set

        /**
         * Attaches external receivers to [app.flick.tv.FaserfEcosystemHost] routing directly into
         * native Virtual Apps (`VideoHub`, `Music`, `Cinema`, `Shorts`) with live state feedback.
         */
        fun attachToHost(
            host: app.flick.tv.FaserfEcosystemHost,
            scope: kotlinx.coroutines.CoroutineScope,
        ): AndroidExternalCastHost {
            var lastVideoId = ""
            var lastListId = ""
            var lastIdleSinceMs = 0L

            fun currentState(): ExternalCastPlaybackState {
                val snap = host.playbackController.uiState.value
                return ExternalCastPlaybackState(
                    isPlaying = snap.isPlaying,
                    isPaused = snap.track != null && !snap.isPlaying,
                    positionMs = snap.positionMs,
                    durationMs = snap.durationMs,
                    volumePercent = 100,
                    currentUri = snap.track?.id.orEmpty(),
                    currentTitle = snap.track?.title.orEmpty(),
                    videoId = lastVideoId,
                    listId = lastListId,
                )
            }

            val receiver = AndroidExternalCastHost(
                deviceNameProvider = { host.configStore.current.deviceName.ifBlank { "Android TV" } },
                initialYoutubeScreenIdProvider = { host.configStore.current.castOnly.youtubeScreenId },
                onYoutubeScreenIdAllocated = { freshId ->
                    host.configStore.update { cur ->
                        cur.copy(castOnly = cur.castOnly.copy(youtubeScreenId = freshId))
                    }
                },
                playbackStateProvider = ::currentState,
                onEvent = { ev ->
                    val cfg = host.configStore.current.castOnly
                    val prefs = ProtocolTargetPreferences(
                        youtubeTarget = VirtualAppCastTarget.fromWire(cfg.youtubeTargetApp),
                        spotifyTarget = VirtualAppCastTarget.fromWire(cfg.spotifyTargetApp),
                        dlnaTarget = VirtualAppCastTarget.fromWire(cfg.dlnaTargetApp),
                        shortsTarget = VirtualAppCastTarget.fromWire(cfg.shortsTargetApp),
                    )
                    when (ev) {
                        is IncomingExternalCastEvent.PlayYouTubeVideo -> {
                            lastVideoId = ev.videoId
                            lastListId = ev.listId
                            lastIdleSinceMs = 0L
                            when (NativeVirtualAppCastRouter.resolveTarget(ev, prefs)) {
                                VirtualAppCastTarget.SHORTS_HUB ->
                                    host.openOverlay(app.flick.tv.EcosystemOverlay.Shorts(initialUrlOrId = ev.videoId))
                                VirtualAppCastTarget.CINEMA ->
                                    host.openOverlay(app.flick.tv.EcosystemOverlay.Cinema(initialItemId = ev.videoId))
                                else -> host.openVideoOrBridge(ev.videoId, finishOnEnded = false)
                            }
                        }
                        is IncomingExternalCastEvent.PlayUrl -> {
                            lastIdleSinceMs = 0L
                            when (NativeVirtualAppCastRouter.resolveTarget(ev, prefs)) {
                                VirtualAppCastTarget.MUSIC_HUB -> {
                                    host.openOverlay(app.flick.tv.EcosystemOverlay.Music)
                                    host.playbackController.searchCatalog(ev.title.ifBlank { ev.url })
                                }
                                VirtualAppCastTarget.VIDEO_HUB ->
                                    host.openVideoOrBridge(ev.url, finishOnEnded = false)
                                VirtualAppCastTarget.SHORTS_HUB ->
                                    host.openOverlay(app.flick.tv.EcosystemOverlay.Shorts(initialUrlOrId = ev.url))
                                else ->
                                    host.openOverlay(app.flick.tv.EcosystemOverlay.Cinema(initialItemId = ev.url))
                            }
                        }
                        is IncomingExternalCastEvent.Play -> {
                            lastIdleSinceMs = 0L
                            if (!host.playbackController.uiState.value.isPlaying) host.playbackController.togglePlayPause()
                        }
                        is IncomingExternalCastEvent.Pause -> {
                            lastIdleSinceMs = System.currentTimeMillis()
                            if (host.playbackController.uiState.value.isPlaying) host.playbackController.togglePlayPause()
                        }
                        is IncomingExternalCastEvent.Stop -> {
                            lastIdleSinceMs = System.currentTimeMillis()
                            if (host.playbackController.uiState.value.isPlaying) host.playbackController.togglePlayPause()
                        }
                        is IncomingExternalCastEvent.SeekMs ->
                            host.playbackController.seekToMs(ev.positionMs)
                        is IncomingExternalCastEvent.Next ->
                            host.playbackController.skipNext()
                        is IncomingExternalCastEvent.Previous ->
                            host.playbackController.skipPrevious()
                        is IncomingExternalCastEvent.QueueAdd -> {
                            val target = NativeVirtualAppCastRouter.resolveTarget(ev, prefs)
                            if (target == VirtualAppCastTarget.MUSIC_HUB && ev.title.isNotBlank()) {
                                host.playbackController.searchCatalog(ev.title)
                            } else if (target == VirtualAppCastTarget.VIDEO_HUB) {
                                host.openVideoOrBridge(ev.uriOrId, finishOnEnded = false)
                            }
                        }
                        is IncomingExternalCastEvent.SetVolume -> {
                            val am = host.context.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager
                            am?.let { audio ->
                                val max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC)
                                val targetVol = ((ev.volumePercent.coerceIn(0, 100) / 100.0) * max).toInt().coerceIn(0, max)
                                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, targetVol, 0)
                            }
                        }
                        is IncomingExternalCastEvent.SetShuffle -> {
                            if (host.playbackController.uiState.value.shuffle != ev.enabled) {
                                host.playbackController.toggleShuffle()
                            }
                        }
                        is IncomingExternalCastEvent.SetRepeat -> {
                            val want = ev.mode.lowercase()
                            val cur = host.playbackController.uiState.value.repeatMode.lowercase()
                            if (cur != want) host.playbackController.cycleRepeatMode()
                        }
                        is IncomingExternalCastEvent.QueueReorder ->
                            host.playbackController.reorderQueue(ev.fromIndex, ev.toIndex)
                        is IncomingExternalCastEvent.QueueRemove ->
                            host.playbackController.removeFromQueue(ev.index)
                        else -> Unit
                    }
                },
            )
            activeInstance = receiver
            scope.launch(Dispatchers.IO) {
                host.configStore.state.collect { cfg ->
                    receiver.applySettings(cfg.castOnly)
                }
            }
            scope.launch(Dispatchers.IO) {
                while (true) {
                    delay(5_000L)
                    val st = currentState()
                    receiver.publishPlaybackState(st)
                    val cfg = host.configStore.current.castOnly
                    if (!st.isPlaying) {
                        if (lastIdleSinceMs == 0L) lastIdleSinceMs = System.currentTimeMillis()
                        val policy = CastIdleReturnPolicy(
                            returnToAmbientOnStopSec = cfg.returnToAmbientOnStopSec,
                            returnToAmbientOnPauseSec = cfg.returnToAmbientOnPauseSec,
                            returnInFullTvMode = cfg.returnInFullTvMode,
                        )
                        val shouldReturn = NativeVirtualAppCastRouter.shouldReturnToAmbient(
                            isCastOnlyMode = cfg.castOnlyMode,
                            isFullTvMode = !cfg.castOnlyMode,
                            isDesktopMode = false,
                            isPlaying = st.isPlaying,
                            isPaused = st.isPaused,
                            idleMs = System.currentTimeMillis() - lastIdleSinceMs,
                            policy = policy,
                        )
                        if (shouldReturn) {
                            lastIdleSinceMs = 0L
                            host.closeOverlay()
                        }
                    } else {
                        lastIdleSinceMs = 0L
                    }
                }
            }
            return receiver
        }
    }
}
