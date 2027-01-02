// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Snapshot emitted by Cinema's `:player` process over explicit in-app broadcasts.
 */
data class CinemaPlaybackSnapshot(
    val active: Boolean = false,
    val mediaId: String = "",
    val title: String = "",
    val subtitle: String = "",
    val artworkUrl: String = "",
    val isPlaying: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val updatedAtMs: Long = 0L,
) {
    fun toEnvelope(): NowPlayingEnvelope = if (!active || title.isBlank()) {
        NowPlayingEnvelope.Empty
    } else {
        NowPlayingEnvelope(
            source = NowPlayingSource.CINEMA,
            title = title,
            subtitle = listOf(subtitle, "Media").filter { it.isNotBlank() }.joinToString(" · "),
            artworkUrl = artworkUrl,
            isPlaying = isPlaying,
            positionMs = positionMs,
            durationMs = durationMs,
            mediaId = mediaId,
            canSwitchAudioVideo = false,
            isRetained = !isPlaying,
            canDismiss = true,
            controlKind = MediaControlKind.MOVIE_SERIES,
            appLabel = "Media",
            canSeek = true,
            canHandoff = true,
            sessionFingerprint = "cinema:$mediaId:$title",
        )
    }
}

/**
 * Live receiver tracking Cinema `:player` IPC playback broadcasts so the launcher's
 * omnipresent mini-player, backdrop, and ambilight reflect active Cinema playback.
 */
class CinemaPlaybackBroadcastReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        if (intent?.action != ACTION_CINEMA_PLAYBACK_STATE) return
        val active = intent.getBooleanExtra(EXTRA_ACTIVE, false)
        if (!active) {
            _state.value = CinemaPlaybackSnapshot(active = false)
            return
        }
        _state.value = CinemaPlaybackSnapshot(
            active = true,
            mediaId = intent.getStringExtra(EXTRA_MEDIA_ID).orEmpty(),
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            subtitle = intent.getStringExtra(EXTRA_SUBTITLE).orEmpty(),
            artworkUrl = intent.getStringExtra(EXTRA_ARTWORK_URL).orEmpty(),
            isPlaying = intent.getBooleanExtra(EXTRA_IS_PLAYING, false),
            positionMs = intent.getLongExtra(EXTRA_POSITION_MS, 0L).coerceAtLeast(0L),
            durationMs = intent.getLongExtra(EXTRA_DURATION_MS, 0L).coerceAtLeast(0L),
            updatedAtMs = System.currentTimeMillis(),
        )
    }

    companion object {
        const val ACTION_CINEMA_PLAYBACK_STATE = "de.faserf.cinema.ACTION_PLAYBACK_STATE"
        const val EXTRA_ACTIVE = "active"
        const val EXTRA_MEDIA_ID = "media_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_SUBTITLE = "subtitle"
        const val EXTRA_ARTWORK_URL = "artwork_url"
        const val EXTRA_IS_PLAYING = "is_playing"
        const val EXTRA_POSITION_MS = "position_ms"
        const val EXTRA_DURATION_MS = "duration_ms"
        internal const val STALE_PAUSED_TTL_MS = 15 * 60_000L

        private val _state = MutableStateFlow(CinemaPlaybackSnapshot())
        val state: StateFlow<CinemaPlaybackSnapshot> = _state.asStateFlow()

        internal fun isSnapshotStale(
            snapshot: CinemaPlaybackSnapshot,
            nowMs: Long,
            playerProcessAlive: Boolean?,
        ): Boolean {
            if (!snapshot.active) return true
            if (playerProcessAlive == false) return true
            if (!snapshot.isPlaying && snapshot.updatedAtMs > 0L && nowMs - snapshot.updatedAtMs > STALE_PAUSED_TTL_MS) {
                return true
            }
            return false
        }

        fun isEffectivelyActive(context: Context, nowMs: Long = System.currentTimeMillis()): Boolean {
            val snap = _state.value
            if (!snap.active) return false
            val playerProcName = "${context.packageName}:player"
            val alive: Boolean? = runCatching {
                val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
                val procs = am?.runningAppProcesses
                if (procs.isNullOrEmpty()) null else procs.any { it.processName == playerProcName }
            }.getOrNull()
            return if (isSnapshotStale(snap, nowMs, alive)) {
                clear()
                false
            } else {
                true
            }
        }

        fun updateSnapshot(snapshot: CinemaPlaybackSnapshot) {
            _state.value = snapshot
        }

        fun clear() {
            _state.value = CinemaPlaybackSnapshot()
        }

        fun register(context: Context): CinemaPlaybackBroadcastReceiver {
            val receiver = CinemaPlaybackBroadcastReceiver()
            val filter = IntentFilter(ACTION_CINEMA_PLAYBACK_STATE)
            ContextCompat.registerReceiver(
                context.applicationContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            return receiver
        }

        fun unregister(context: Context, receiver: CinemaPlaybackBroadcastReceiver) {
            runCatching { context.applicationContext.unregisterReceiver(receiver) }
        }
    }
}
