// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import app.flick.tv.FaserfEcosystemHost
import de.faserf.cinema.player.CinemaMediaSessionBridge
import de.faserf.hamqtt.InternalMediaCommandBridge
import de.faserf.videohub.service.VideoPlaybackService

/**
 * Connects [InternalMediaCommandBridge] directly to Cevlon's internal Music, Video, and Cinema
 * controllers so TV remote commands from Companion WS, MQTT, Hub, or ADB work even when
 * NotificationListenerService or loopback ADB is unavailable.
 */
object InternalMediaCommandRegistrar {
    @Volatile private var registered = false

    fun shouldKeepHandoffSocketAlive(ecosystem: FaserfEcosystemHost): Boolean {
        if (app.flick.tv.BuildConfig.TV_ONLY || de.faserf.common.DeviceModeHelper.isTvHardware(ecosystem.context)) {
            return true
        }
        val cinemaSnap = CinemaPlaybackBroadcastReceiver.state.value
        return CinemaMediaSessionBridge.isActive() ||
            cinemaSnap.active ||
            VideoPlaybackService.isActivelyPlaying() ||
            runCatching { ecosystem.playbackController.uiState.value.isPlaying }.getOrDefault(false)
    }

    fun ensureRegistered(ecosystem: FaserfEcosystemHost) {
        if (registered) return
        registered = true
        runCatching { CinemaPlaybackBroadcastReceiver.register(ecosystem.context.applicationContext) }
        InternalMediaCommandBridge.register { action, positionMs, deltaMs, speed ->
            val musicUi = runCatching { ecosystem.playbackController.uiState.value }.getOrNull()
            val videoUi = runCatching { ecosystem.videoHubController.uiState.value }.getOrNull()
            val cinemaSnap = CinemaPlaybackBroadcastReceiver.state.value
            val cinemaPlaying = CinemaMediaSessionBridge.isPlaying() || (cinemaSnap.active && cinemaSnap.isPlaying)
            val cinemaActive = CinemaMediaSessionBridge.isActive() || cinemaSnap.active
            fun dispatchMusic(): Boolean {
                val ctl = ecosystem.playbackController
                return when (action) {
                    "play" -> { if (!ctl.uiState.value.isPlaying) ctl.togglePlayPause(); true }
                    "pause", "stop" -> { if (ctl.uiState.value.isPlaying) ctl.togglePlayPause(); true }
                    "play_pause", "toggle", "toggle_play" -> { ctl.togglePlayPause(); true }
                    "next" -> { ctl.skipNext(); true }
                    "previous", "prev" -> { ctl.skipPrevious(); true }
                    "seek" -> { ctl.seekToMs(positionMs.coerceAtLeast(0L)); true }
                    "seek_delta" -> { ctl.seekToMs((ctl.uiState.value.positionMs + deltaMs).coerceAtLeast(0L)); true }
                    else -> false
                }
            }
            fun dispatchVideo(): Boolean {
                val vctl = ecosystem.videoHubController
                return when (action) {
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
            when {
                cinemaPlaying -> CinemaMediaSessionBridge.dispatchMediaCommand(ecosystem.context, action, positionMs, deltaMs)
                VideoPlaybackService.isActivelyPlaying() -> dispatchVideo()
                musicUi?.isPlaying == true -> dispatchMusic()
                cinemaActive -> CinemaMediaSessionBridge.dispatchMediaCommand(ecosystem.context, action, positionMs, deltaMs)
                videoUi?.activePlayingItem != null || VideoPlaybackService.hasActivePlayer() ->
                    dispatchVideo() || (musicUi?.track != null && dispatchMusic())
                musicUi?.track != null -> dispatchMusic()
                else -> false
            }
        }
    }
}
