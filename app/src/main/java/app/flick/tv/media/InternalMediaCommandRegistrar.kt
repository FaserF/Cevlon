// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import android.os.Handler
import android.os.Looper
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
    private val SUPPORTED_MUSIC_ACTIONS = setOf(
        "play", "pause", "stop", "play_pause", "toggle", "toggle_play",
        "next", "previous", "prev", "seek", "seek_delta",
    )

    private fun runOnMain(block: () -> Unit) {
        val main = Looper.getMainLooper()
        if (Looper.myLooper() == main) block() else Handler(main).post { runCatching(block) }
    }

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
                if (action !in SUPPORTED_MUSIC_ACTIONS) return false
                val ctl = ecosystem.playbackController
                runOnMain {
                    when (action) {
                        "play" -> if (!ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                        "pause", "stop" -> if (ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                        "play_pause", "toggle", "toggle_play" -> ctl.togglePlayPause()
                        "next" -> ctl.skipNext()
                        "previous", "prev" -> ctl.skipPrevious()
                        "seek" -> ctl.seekToMs(positionMs.coerceAtLeast(0L))
                        "seek_delta" -> ctl.seekToMs((ctl.uiState.value.positionMs + deltaMs).coerceAtLeast(0L))
                    }
                }
                return true
            }
            fun dispatchVideo(): Boolean {
                val vctl = ecosystem.videoHubController
                return when (action) {
                    "next" -> { runOnMain { vctl.skipNext() }; true }
                    "previous", "prev" -> { runOnMain { vctl.skipPrevious() }; true }
                    "stop" -> {
                        runOnMain {
                            VideoPlaybackService.dispatchMediaCommand(action, positionMs, deltaMs, speed)
                            vctl.dismissPlayer()
                        }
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
