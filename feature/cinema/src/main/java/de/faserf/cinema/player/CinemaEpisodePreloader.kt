// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

/** Computed Netflix-style preloading & Up-Next countdown state for Cinema playback. */
data class UpNextComputation(
    val shouldPreload: Boolean,
    val shouldShowUpNext: Boolean,
    val remainingMs: Long,
    val countdownSec: Int,
    val countdownProgress: Float,
)

/**
 * Smart lookahead preloader for Cinema episodes & Video queues.
 * Computes preload/credits windows and warms the first 256 KB of the next stream in background.
 */
object CinemaEpisodePreloader {
    const val DEFAULT_PRELOAD_THRESHOLD_MS = 45_000L
    const val DEFAULT_COUNTDOWN_WINDOW_MS = 10_000L
    private const val PREWARM_RANGE_BYTES = 262_143L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmedUrls: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun compute(
        positionMs: Long,
        durationMs: Long,
        hasNext: Boolean,
        creditsStartMs: Long? = null,
        dismissed: Boolean = false,
        preloadThresholdMs: Long = DEFAULT_PRELOAD_THRESHOLD_MS,
        countdownWindowMs: Long = DEFAULT_COUNTDOWN_WINDOW_MS,
    ): UpNextComputation {
        if (!hasNext || durationMs <= 0L) {
            return UpNextComputation(
                shouldPreload = false,
                shouldShowUpNext = false,
                remainingMs = (durationMs - positionMs).coerceAtLeast(0L),
                countdownSec = (countdownWindowMs / 1000L).toInt(),
                countdownProgress = 0f,
            )
        }
        val safePos = positionMs.coerceAtLeast(0L)
        val remaining = (durationMs - safePos).coerceAtLeast(0L)
        val inCredits = creditsStartMs != null && creditsStartMs > 0L && safePos >= creditsStartMs
        val shouldPreload = inCredits || remaining <= preloadThresholdMs
        val shouldShow = !dismissed && (inCredits || remaining <= countdownWindowMs + 2_000L)

        val windowSec = (countdownWindowMs / 1000L).coerceAtLeast(1L).toInt()
        val (countdownSec, progress) = if (shouldShow) {
            val startEdge = if (inCredits && creditsStartMs != null) {
                creditsStartMs
            } else {
                (durationMs - countdownWindowMs - 2_000L).coerceAtLeast(0L)
            }
            val elapsed = (safePos - startEdge).coerceAtLeast(0L)
            val leftMs = (countdownWindowMs - elapsed).coerceAtLeast(0L)
            val sec = ((leftMs + 999L) / 1000L).toInt().coerceAtLeast(0)
            val prog = (elapsed.toFloat() / countdownWindowMs.coerceAtLeast(1L).toFloat()).coerceIn(0f, 1f)
            sec to prog
        } else {
            windowSec to 0f
        }

        return UpNextComputation(
            shouldPreload = shouldPreload,
            shouldShowUpNext = shouldShow,
            remainingMs = remaining,
            countdownSec = countdownSec,
            countdownProgress = progress,
        )
    }

    /** Warms the initial byte range of [streamUrl] once per session for zero-flash next-episode start. */
    fun warmNextStream(
        streamUrl: String?,
        headers: Map<String, String> = emptyMap(),
    ) {
        val url = streamUrl?.trim().orEmpty()
        if (url.isBlank() || (!url.startsWith("http://", true) && !url.startsWith("https://", true))) return
        if (!warmedUrls.add(url)) return
        scope.launch {
            runCatching {
                val conn = (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4_000
                    readTimeout = 4_000
                    setRequestProperty("Range", "bytes=0-$PREWARM_RANGE_BYTES")
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    val code = conn.responseCode
                    if (code != HttpURLConnection.HTTP_PARTIAL && code != HttpURLConnection.HTTP_OK) return@runCatching
                    val maxBytes = (PREWARM_RANGE_BYTES + 1L).toInt()
                    val buf = ByteArray(8_192)
                    var total = 0
                    conn.inputStream.use { input ->
                        while (total < maxBytes) {
                            val toRead = minOf(buf.size, maxBytes - total)
                            val read = input.read(buf, 0, toRead)
                            if (read <= 0) break
                            total += read
                        }
                    }
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    fun isWarmed(streamUrl: String?): Boolean = !streamUrl.isNullOrBlank() && streamUrl.trim() in warmedUrls

    fun reset() {
        warmedUrls.clear()
    }
}
