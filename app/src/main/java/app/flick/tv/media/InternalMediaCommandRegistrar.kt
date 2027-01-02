// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import app.flick.tv.FaserfEcosystemHost
import de.faserf.cinema.player.CinemaMediaSessionBridge
import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.InternalMediaCommandBridge
import de.faserf.mediahub.controller.pausePlayback
import de.faserf.mediahub.controller.resumePlayback
import de.faserf.mediahub.controller.stopPlayback
import de.faserf.videohub.service.VideoPlaybackService
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Connects [InternalMediaCommandBridge] directly to Cevlon's internal Music, Video, and Cinema
 * controllers so TV remote commands from Companion WS, MQTT, Hub, or ADB work even when
 * NotificationListenerService or loopback ADB is unavailable.
 */
object InternalMediaCommandRegistrar {
    private val registered = AtomicBoolean(false)
    private val SUPPORTED_MUSIC_ACTIONS = setOf(
        "play", "pause", "stop", "play_pause", "toggle", "toggle_play",
        "next", "previous", "prev", "seek", "seek_delta",
    )

    private fun runOnMain(block: () -> Unit) {
        val main = Looper.getMainLooper()
        if (Looper.myLooper() == main) {
            block()
        } else {
            Handler(main).post {
                runCatching(block).onFailure { FaserfLogger.w("InternalMediaCmd", "Main dispatch failed: ${it.message}") }
            }
        }
    }

    fun handleMediaKeyEvent(keyCode: Int, repeatCount: Int): Boolean {
        if (repeatCount != 0) return false
        val action = when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_STOP -> "stop"
            KeyEvent.KEYCODE_MEDIA_PAUSE -> "pause"
            KeyEvent.KEYCODE_MEDIA_PLAY -> "play"
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> "play_pause"
            KeyEvent.KEYCODE_MEDIA_NEXT -> "next"
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> "previous"
            else -> return false
        }
        return InternalMediaCommandBridge.dispatch(action)
    }

    fun shouldKeepHandoffSocketAlive(ecosystem: FaserfEcosystemHost): Boolean {
        if (app.flick.tv.BuildConfig.TV_ONLY || de.faserf.common.DeviceModeHelper.isTvHardware(ecosystem.context)) {
            return true
        }
        val cinemaActive = CinemaMediaSessionBridge.isActive() ||
            CinemaPlaybackBroadcastReceiver.isEffectivelyActive(ecosystem.context)
        val musicPlaying = ecosystem.isPlaybackInitialized.value &&
            runCatching { ecosystem.playbackController.uiState.value.isPlaying }.getOrDefault(false)
        return cinemaActive ||
            VideoPlaybackService.isActivelyPlaying() ||
            musicPlaying
    }

    fun ensureRegistered(ecosystem: FaserfEcosystemHost) {
        if (!registered.compareAndSet(false, true)) return
        runCatching { CinemaPlaybackBroadcastReceiver.register(ecosystem.context.applicationContext) }
            .onFailure { FaserfLogger.w("InternalMediaCmd", "Cinema receiver register failed: ${it.message}") }
        InternalMediaCommandBridge.register { action, positionMs, deltaMs, speed ->
            val cmd = action.trim().lowercase()
            val musicUi = if (ecosystem.isPlaybackInitialized.value) {
                runCatching { ecosystem.playbackController.uiState.value }.getOrNull()
            } else {
                null
            }
            val videoUi = runCatching { ecosystem.videoHubController.uiState.value }.getOrNull()
            val cinemaEffActive = CinemaPlaybackBroadcastReceiver.isEffectivelyActive(ecosystem.context)
            val cinemaSnap = CinemaPlaybackBroadcastReceiver.state.value
            val cinemaPlaying = CinemaMediaSessionBridge.isPlaying() || (cinemaEffActive && cinemaSnap.isPlaying)
            val cinemaActive = CinemaMediaSessionBridge.isActive() || cinemaEffActive
            fun dispatchMusic(): Boolean {
                if (cmd !in SUPPORTED_MUSIC_ACTIONS) return false
                val ctl = ecosystem.playbackController
                runOnMain {
                    when (cmd) {
                        "play" -> ctl.resumePlayback()
                        "pause" -> ctl.pausePlayback()
                        "stop" -> ctl.stopPlayback()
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
                return when (cmd) {
                    "next" -> { runOnMain { vctl.skipNext() }; true }
                    "previous", "prev" -> { runOnMain { vctl.skipPrevious() }; true }
                    "stop" -> {
                        runOnMain {
                            VideoPlaybackService.dispatchMediaCommand(cmd, positionMs, deltaMs, speed)
                            vctl.dismissPlayer()
                        }
                        true
                    }
                    else -> VideoPlaybackService.dispatchMediaCommand(cmd, positionMs, deltaMs, speed)
                }
            }
            when {
                cinemaPlaying -> CinemaMediaSessionBridge.dispatchMediaCommand(ecosystem.context, cmd, positionMs, deltaMs)
                VideoPlaybackService.isActivelyPlaying() -> dispatchVideo()
                musicUi?.isPlaying == true -> dispatchMusic()
                cinemaActive -> CinemaMediaSessionBridge.dispatchMediaCommand(ecosystem.context, cmd, positionMs, deltaMs)
                videoUi?.activePlayingItem != null || VideoPlaybackService.hasActivePlayer() ->
                    dispatchVideo() || (musicUi?.track != null && dispatchMusic())
                musicUi?.track != null -> dispatchMusic()
                else -> false
            }
        }
    }
}
