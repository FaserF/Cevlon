// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.receivers.DlnaDmrReceiver
import de.faserf.cast.receivers.ExternalCastPlaybackState
import de.faserf.cast.receivers.ExternalCastReceiverCallback
import de.faserf.cast.receivers.IncomingExternalCastEvent
import de.faserf.cast.receivers.YouTubeLoungeReceiver
import de.faserf.common.CastOnlySettings
import de.faserf.common.FaserfLogger
import kotlinx.coroutines.launch
import java.io.Closeable

/**
 * Coordinates external Cast receivers on Android TV using the centralized pure-JVM receivers
 * from `de.faserf:cast-core` (YouTube Lounge MDX/DIAL + UPnP/DLNA MediaRenderer).
 *
 * Respects `CastOnlySettings` toggles (auto-enabled cleanly in Cast-Only mode).
 */
class AndroidExternalCastHost(
    private val deviceNameProvider: () -> String,
    private val onEvent: (IncomingExternalCastEvent) -> Unit,
    private val playbackStateProvider: () -> ExternalCastPlaybackState = { ExternalCastPlaybackState() },
) : Closeable {
    private var youtubeLounge: YouTubeLoungeReceiver? = null
    private var dlnaDmr: DlnaDmrReceiver? = null
    private val callback = ExternalCastReceiverCallback { ev -> onEvent(ev) }

    fun applySettings(settings: CastOnlySettings) {
        val devName = deviceNameProvider().ifBlank { "Android TV" }
        if (settings.youtubeLoungeEnabled) {
            if (youtubeLounge == null) {
                youtubeLounge = YouTubeLoungeReceiver(
                    deviceName = devName,
                    callback = callback,
                ).also {
                    runCatching { it.start() }
                        .onFailure { err -> FaserfLogger.w(TAG, "YouTube Lounge receiver start failed", err) }
                }
            }
        } else {
            youtubeLounge?.close()
            youtubeLounge = null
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

    fun activeProtocolSummary(): List<String> = buildList {
        add("Cevlon Cast")
        if (youtubeLounge != null) add("YouTube Lounge")
        if (dlnaDmr != null) add("DLNA DMR")
    }

    override fun close() {
        runCatching { youtubeLounge?.close() }
        runCatching { dlnaDmr?.close() }
        youtubeLounge = null
        dlnaDmr = null
    }

    companion object {
        private const val TAG = "AndroidExternalCastHost"

        /** Attaches external receivers (YouTube Lounge + DLNA DMR) to a [app.flick.tv.FaserfEcosystemHost] lifecycle. */
        fun attachToHost(
            host: app.flick.tv.FaserfEcosystemHost,
            scope: kotlinx.coroutines.CoroutineScope,
        ): AndroidExternalCastHost {
            val receiver = AndroidExternalCastHost(
                deviceNameProvider = { host.configStore.current.deviceName.ifBlank { "Android TV" } },
                onEvent = { ev ->
                    when (ev) {
                        is IncomingExternalCastEvent.PlayYouTubeVideo ->
                            host.openVideoOrBridge(ev.videoId, finishOnEnded = false)
                        is IncomingExternalCastEvent.PlayUrl ->
                            host.openOverlay(app.flick.tv.EcosystemOverlay.Cinema(initialItemId = ev.url))
                        else -> Unit
                    }
                },
            )
            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                host.configStore.state.collect { cfg ->
                    receiver.applySettings(cfg.castOnly)
                }
            }
            return receiver
        }
    }
}
