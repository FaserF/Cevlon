// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import app.flick.tv.FaserfEcosystemHost
import de.faserf.hamqtt.InternalMediaCommandBridge
import de.faserf.videohub.service.VideoPlaybackService

/**
 * Connects [InternalMediaCommandBridge] directly to Cevlon's internal Music and Video
 * controllers so TV remote commands from Companion WS, MQTT, or Hub work even when
 * NotificationListenerService or loopback ADB is unavailable.
 */
object InternalMediaCommandRegistrar {
    @Volatile private var registered = false

    fun ensureRegistered(ecosystem: FaserfEcosystemHost) {
        if (registered) return
        registered = true
        InternalMediaCommandBridge.register { action, positionMs, deltaMs, speed ->
            val musicUi = runCatching { ecosystem.playbackController.uiState.value }.getOrNull()
            val videoUi = runCatching { ecosystem.videoHubController.uiState.value }.getOrNull()
            val musicActive = musicUi?.track != null && (musicUi.isPlaying || videoUi?.activePlayingItem == null)
            when {
                musicActive -> {
                    val ctl = ecosystem.playbackController
                    when (action) {
                        "play" -> { if (!ctl.uiState.value.isPlaying) ctl.togglePlayPause(); true }
                        "pause", "stop" -> { if (ctl.uiState.value.isPlaying) ctl.togglePlayPause(); true }
                        "play_pause", "toggle" -> { ctl.togglePlayPause(); true }
                        "next" -> { ctl.skipNext(); true }
                        "previous", "prev" -> { ctl.skipPrevious(); true }
                        "seek" -> { ctl.seekToMs(positionMs.coerceAtLeast(0L)); true }
                        "seek_delta" -> {
                            ctl.seekToMs((ctl.uiState.value.positionMs + deltaMs).coerceAtLeast(0L))
                            true
                        }
                        else -> false
                    }
                }
                videoUi?.activePlayingItem != null -> {
                    val vctl = ecosystem.videoHubController
                    when (action) {
                        "next" -> vctl.skipNext()
                        "previous", "prev" -> vctl.skipPrevious()
                        "stop" -> {
                            VideoPlaybackService.dispatchMediaCommand(action, positionMs, deltaMs, speed)
                            vctl.dismissPlayer()
                            true
                        }
                        else -> VideoPlaybackService.dispatchMediaCommand(action, positionMs, deltaMs, speed)
                    }
                }
                else -> VideoPlaybackService.dispatchMediaCommand(action, positionMs, deltaMs, speed)
            }
        }
    }
}
