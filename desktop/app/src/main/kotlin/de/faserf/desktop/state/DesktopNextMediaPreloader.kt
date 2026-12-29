// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.net.HttpURLConnection
import java.net.URL
import java.util.Collections

/** Computed Netflix-style preloading & Up-Next countdown state for Desktop playback. */
data class DesktopUpNextState(
    val shouldPreload: Boolean,
    val shouldShowUpNext: Boolean,
    val remainingSec: Double,
    val countdownSec: Int,
    val countdownProgress: Float,
)

/**
 * Lookahead preloader for Windows Desktop Cinema episodes & Video queue items.
 * Warms initial stream range once per URL and drives zero-flash Up-Next transitions.
 */
object DesktopNextMediaPreloader {
    const val DEFAULT_PRELOAD_SEC = 45.0
    const val DEFAULT_COUNTDOWN_SEC = 10.0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmed: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())

    fun compute(
        positionSec: Double,
        durationSec: Double,
        hasNext: Boolean,
        creditsStartSec: Double? = null,
        dismissed: Boolean = false,
        preloadSec: Double = DEFAULT_PRELOAD_SEC,
        countdownWindowSec: Double = DEFAULT_COUNTDOWN_SEC,
    ): DesktopUpNextState {
        if (!hasNext || durationSec <= 0.0) {
            return DesktopUpNextState(
                shouldPreload = false,
                shouldShowUpNext = false,
                remainingSec = (durationSec - positionSec).coerceAtLeast(0.0),
                countdownSec = countdownWindowSec.toInt(),
                countdownProgress = 0f,
            )
        }
        val safePos = positionSec.coerceAtLeast(0.0)
        val remaining = (durationSec - safePos).coerceAtLeast(0.0)
        val inCredits = creditsStartSec != null && creditsStartSec > 0.0 && safePos >= creditsStartSec
        val shouldPreload = inCredits || remaining <= preloadSec
        val shouldShow = !dismissed && (inCredits || remaining <= countdownWindowSec + 2.0)

        val (leftSec, progress) = if (shouldShow) {
            val startEdge = if (inCredits && creditsStartSec != null) {
                creditsStartSec
            } else {
                (durationSec - countdownWindowSec - 2.0).coerceAtLeast(0.0)
            }
            val elapsed = (safePos - startEdge).coerceAtLeast(0.0)
            val left = (countdownWindowSec - elapsed).coerceAtLeast(0.0)
            kotlin.math.ceil(left).toInt() to (elapsed / countdownWindowSec.coerceAtLeast(1.0)).toFloat().coerceIn(0f, 1f)
        } else {
            countdownWindowSec.toInt() to 0f
        }

        return DesktopUpNextState(
            shouldPreload = shouldPreload,
            shouldShowUpNext = shouldShow,
            remainingSec = remaining,
            countdownSec = leftSec,
            countdownProgress = progress,
        )
    }

    fun warmUrl(url: String?, headers: Map<String, String> = emptyMap()) {
        val clean = url?.trim().orEmpty()
        if (clean.isBlank() || (!clean.startsWith("http://", true) && !clean.startsWith("https://", true))) return
        if (!warmed.add(clean)) return
        scope.launch {
            runCatching {
                val conn = (URL(clean).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 4_000
                    readTimeout = 4_000
                    setRequestProperty("Range", "bytes=0-262143")
                    headers.forEach { (k, v) -> setRequestProperty(k, v) }
                }
                try {
                    conn.inputStream.use { it.readBytes() }
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    fun isWarmed(url: String?): Boolean = !url.isNullOrBlank() && url.trim() in warmed

    fun reset() = warmed.clear()
}
