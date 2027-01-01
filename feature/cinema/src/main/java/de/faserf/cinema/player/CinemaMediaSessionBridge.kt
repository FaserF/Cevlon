// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import de.faserf.common.FaserfLogger
import java.util.concurrent.atomic.AtomicReference

/**
 * Lightweight Android platform [MediaSession] bridge for [CinemaPlayerActivity].
 * Publishes now-playing metadata, playback position/state, and routes transport controls
 * (play, pause, seek, stop) back to the active Cinema player instance.
 */
class CinemaMediaSessionBridge(
    context: Context,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onStop: () -> Unit,
) {
    private val session: MediaSession? = runCatching {
        MediaSession(context.applicationContext, SESSION_TAG).apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = this@CinemaMediaSessionBridge.onPlay()
                    override fun onPause() = this@CinemaMediaSessionBridge.onPause()
                    override fun onSeekTo(pos: Long) = this@CinemaMediaSessionBridge.onSeekTo(pos.coerceAtLeast(0L))
                    override fun onStop() = this@CinemaMediaSessionBridge.onStop()
                },
            )
            isActive = true
        }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Failed initializing Cinema MediaSession", err)
    }.getOrNull()

    @Volatile private var isPlayingNow: Boolean = false
    @Volatile private var lastPositionMs: Long = 0L

    init {
        activeBridgeRef.set(this)
    }

    fun updateMetadata(
        title: String,
        subtitle: String = "",
        artworkUri: String? = null,
        durationMs: Long = 0L,
    ) {
        val activeSession = session ?: return
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, title)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, title)
        if (subtitle.isNotBlank()) {
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, subtitle)
            builder.putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
        }
        if (!artworkUri.isNullOrBlank()) {
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, artworkUri)
            builder.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, artworkUri)
        }
        if (durationMs > 0L) {
            builder.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        }
        runCatching { activeSession.setMetadata(builder.build()) }
            .onFailure { FaserfLogger.w(TAG, "Failed updating MediaSession metadata", it) }
    }

    fun updatePlaybackState(
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        speed: Float = 1.0f,
        isStopped: Boolean = false,
    ) {
        isPlayingNow = isPlaying && !isStopped
        lastPositionMs = positionMs.coerceAtLeast(0L)
        val activeSession = session ?: return
        val stateCode = when {
            isStopped -> PlaybackState.STATE_STOPPED
            isBuffering -> PlaybackState.STATE_BUFFERING
            isPlaying -> PlaybackState.STATE_PLAYING
            else -> PlaybackState.STATE_PAUSED
        }
        val state = PlaybackState.Builder()
            .setActions(SUPPORTED_ACTIONS)
            .setState(stateCode, positionMs.coerceAtLeast(0L), if (isPlaying) speed else 0f)
            .build()
        runCatching { activeSession.setPlaybackState(state) }
            .onFailure { FaserfLogger.w(TAG, "Failed updating MediaSession state", it) }
    }

    fun release() {
        isPlayingNow = false
        activeBridgeRef.compareAndSet(this, null)
        val activeSession = session ?: return
        runCatching {
            activeSession.isActive = false
            activeSession.release()
        }.onFailure {
            FaserfLogger.w(TAG, "Failed releasing Cinema MediaSession", it)
        }
    }

    companion object {
        private const val TAG = "CinemaMediaSession"
        private const val SESSION_TAG = "FaserfCinemaPlayer"
        private val activeBridgeRef = AtomicReference<CinemaMediaSessionBridge?>(null)
        private const val SUPPORTED_ACTIONS =
            PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP

        fun isActive(): Boolean = activeBridgeRef.get() != null

        fun isPlaying(): Boolean = activeBridgeRef.get()?.isPlayingNow == true

        /** Dispatches transport commands to the active fullscreen Cinema player on the main looper. */
        fun dispatchMediaCommand(action: String, positionMs: Long = 0L, deltaMs: Long = 0L): Boolean {
            val normalized = action.lowercase()
            if (normalized !in setOf("play", "pause", "play_pause", "toggle", "toggle_play", "stop", "seek", "seek_delta")) {
                return false
            }
            val bridge = activeBridgeRef.get() ?: return false
            val run = {
                runCatching {
                    when (normalized) {
                        "play" -> bridge.onPlay()
                        "pause" -> bridge.onPause()
                        "play_pause", "toggle", "toggle_play" -> {
                            if (bridge.isPlayingNow) bridge.onPause() else bridge.onPlay()
                        }
                        "stop" -> bridge.onStop()
                        "seek" -> bridge.onSeekTo(positionMs.coerceAtLeast(0L))
                        "seek_delta" -> bridge.onSeekTo((bridge.lastPositionMs + deltaMs).coerceAtLeast(0L))
                    }
                }.onFailure { err -> FaserfLogger.w(TAG, "dispatchMediaCommand($normalized) failed: ${err.message}") }
            }
            val main = Looper.getMainLooper()
            if (Looper.myLooper() == main) run() else Handler(main).post { run() }
            return true
        }
    }
}
