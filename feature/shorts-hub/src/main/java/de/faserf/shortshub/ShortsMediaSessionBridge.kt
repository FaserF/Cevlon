// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import de.faserf.common.FaserfLogger

/**
 * Platform [MediaSession] bridge for the Shorts Virtual App so Android Media Player,
 * lockscreen controls, and Bluetooth headsets can control or stop active Shorts playback.
 */
class ShortsMediaSessionBridge(
    context: Context,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onStop: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onSkipToNext: () -> Unit,
    private val onSkipToPrevious: () -> Unit,
) {
    private val session: MediaSession? = runCatching {
        MediaSession(context.applicationContext, SESSION_TAG).apply {
            setCallback(
                object : MediaSession.Callback() {
                    override fun onPlay() = this@ShortsMediaSessionBridge.onPlay()
                    override fun onPause() = this@ShortsMediaSessionBridge.onPause()
                    override fun onStop() = this@ShortsMediaSessionBridge.onStop()
                    override fun onSeekTo(pos: Long) = this@ShortsMediaSessionBridge.onSeekTo(pos.coerceAtLeast(0L))
                    override fun onSkipToNext() = this@ShortsMediaSessionBridge.onSkipToNext()
                    override fun onSkipToPrevious() = this@ShortsMediaSessionBridge.onSkipToPrevious()
                },
            )
            isActive = true
        }
    }.onFailure { err ->
        FaserfLogger.w(TAG, "Failed initializing Shorts MediaSession", err)
    }.getOrNull()

    fun setActive(active: Boolean) {
        val activeSession = session ?: return
        runCatching {
            if (!active) {
                updatePlaybackState(isPlaying = false, isBuffering = false, positionMs = 0L, isStopped = true)
            }
            activeSession.isActive = active
        }.onFailure {
            FaserfLogger.w(TAG, "Failed updating Shorts MediaSession active=$active", it)
        }
    }

    fun updateMetadata(
        title: String,
        creator: String = "",
        artworkUri: String? = null,
        durationMs: Long = 0L,
    ) {
        val activeSession = session ?: return
        val displayTitle = title.ifBlank { "Shorts" }
        val builder = MediaMetadata.Builder()
            .putString(MediaMetadata.METADATA_KEY_TITLE, displayTitle)
            .putString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, displayTitle)
        if (creator.isNotBlank()) {
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE, creator)
            builder.putString(MediaMetadata.METADATA_KEY_ARTIST, creator)
        }
        if (!artworkUri.isNullOrBlank()) {
            builder.putString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI, artworkUri)
            builder.putString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI, artworkUri)
        }
        if (durationMs > 0L) {
            builder.putLong(MediaMetadata.METADATA_KEY_DURATION, durationMs)
        }
        runCatching { activeSession.setMetadata(builder.build()) }
            .onFailure { FaserfLogger.w(TAG, "Failed updating Shorts MediaSession metadata", it) }
    }

    fun updatePlaybackState(
        isPlaying: Boolean,
        isBuffering: Boolean,
        positionMs: Long,
        speed: Float = 1.0f,
        isStopped: Boolean = false,
    ) {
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
            .onFailure { FaserfLogger.w(TAG, "Failed updating Shorts MediaSession state", it) }
    }

    fun release() {
        val activeSession = session ?: return
        runCatching {
            updatePlaybackState(isPlaying = false, isBuffering = false, positionMs = 0L, isStopped = true)
            activeSession.isActive = false
            activeSession.release()
        }.onFailure {
            FaserfLogger.w(TAG, "Failed releasing Shorts MediaSession", it)
        }
    }

    companion object {
        private const val TAG = "ShortsMediaSession"
        private const val SESSION_TAG = "FaserfShortsHub"
        private const val SUPPORTED_ACTIONS =
            PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_STOP or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS
    }
}
