// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.util.concurrent.ConcurrentHashMap

/** Preferences & cancelable 15s post-play purge scheduler for music cache/preloading. */
object PlaybackCachePreferences {
    private const val PREFS_NAME = "cevlon_music_cache_prefs"
    private const val KEY_PRELOAD_ENABLED = "preload_enabled"
    private const val KEY_PRELOAD_COUNT = "preload_count"
    private const val KEY_POST_PLAY_PURGE = "post_play_purge_enabled"
    private const val KEY_KEEP_PLAYING_CLOSED = "keep_playing_when_closed"
    private const val KEY_MINI_LYRIC_SIZE_SP = "mini_lyric_size_sp"

    const val DEFAULT_PRELOAD_COUNT = 2
    const val MIN_PRELOAD_COUNT = 1
    const val MAX_PRELOAD_COUNT = 10
    const val POST_PLAY_PURGE_DELAY_MS = 15_000L

    private val handler = Handler(Looper.getMainLooper())
    private val pendingPurges = ConcurrentHashMap<String, Runnable>()

    fun isPreloadingEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_PRELOAD_ENABLED, true)

    fun setPreloadingEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_PRELOAD_ENABLED, enabled).apply()
    }

    fun getPreloadCount(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getInt(KEY_PRELOAD_COUNT, DEFAULT_PRELOAD_COUNT)
            .coerceIn(MIN_PRELOAD_COUNT, MAX_PRELOAD_COUNT)

    fun setPreloadCount(context: Context, count: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_PRELOAD_COUNT, count.coerceIn(MIN_PRELOAD_COUNT, MAX_PRELOAD_COUNT)).apply()
    }

    fun isPostPlayPurgeEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_POST_PLAY_PURGE, true)

    fun setPostPlayPurgeEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_POST_PLAY_PURGE, enabled).apply()
    }

    fun isKeepPlayingWhenClosed(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_KEEP_PLAYING_CLOSED, true)

    fun setKeepPlayingWhenClosed(context: Context, keep: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putBoolean(KEY_KEEP_PLAYING_CLOSED, keep).apply()
    }

    fun getMiniLyricFontSp(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_MINI_LYRIC_SIZE_SP, 15)

    fun setMiniLyricFontSp(context: Context, sp: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt(KEY_MINI_LYRIC_SIZE_SP, sp.coerceIn(12, 22)).apply()
    }

    /** Schedules eviction of a non-pinned track 15s after advancing away; cancels if replayed. */
    fun onTrackAdvanced(
        previousKey: String,
        newKey: String,
        enabled: Boolean,
        isPinned: (String) -> Boolean,
        onEvict: (String) -> Unit,
    ) {
        if (newKey.isNotBlank()) cancelPurge(newKey)
        if (!enabled || previousKey.isBlank() || previousKey == newKey || isPinned(previousKey)) return
        cancelPurge(previousKey)
        val task = Runnable {
            pendingPurges.remove(previousKey)
            if (!isPinned(previousKey)) onEvict(previousKey)
        }
        pendingPurges[previousKey] = task
        handler.postDelayed(task, POST_PLAY_PURGE_DELAY_MS)
    }

    fun cancelPurge(key: String) {
        pendingPurges.remove(key)?.let { handler.removeCallbacks(it) }
    }

    fun pendingPurgeCount(): Int = pendingPurges.size
}
