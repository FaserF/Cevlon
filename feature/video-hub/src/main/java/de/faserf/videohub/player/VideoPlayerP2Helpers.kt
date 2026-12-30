// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import java.util.Locale

/** Pure-JVM Video Hub P2 helpers: finish-time ETA, OLED dim factor, audio/AFR delays. */
object VideoPlayerP2Helpers {
    /** Computes finish wall-clock ETA label accounting for playback speed. */
    fun formatFinishEta(
        nowEpochMs: Long,
        remainingMs: Long,
        playbackSpeed: Float = 1.0f,
    ): String {
        val speed = playbackSpeed.coerceIn(0.25f, 4.0f)
        val effectiveRemMs = (remainingMs.coerceAtLeast(0L) / speed).toLong()
        val endMs = nowEpochMs + effectiveRemMs
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = endMs }
        return String.format(Locale.US, "%02d:%02d", cal.get(java.util.Calendar.HOUR_OF_DAY), cal.get(java.util.Calendar.MINUTE))
    }

    /** Clamps OLED dimming scrim alpha cleanly (0 = off, 0.75 = max night dim). */
    fun clampOledDimAlpha(requested: Float): Float = requested.coerceIn(0f, 0.75f)

    /** Clamps Media3 audio delay compensation in milliseconds (-500..+500 ms). */
    fun clampAudioDelayMs(delayMs: Long): Long = delayMs.coerceIn(-500L, 500L)

    /** Clamps AFR (Auto Frame Rate) HDMI handshake pause delay (0..5000 ms). */
    fun clampAfrPauseDelayMs(delayMs: Long): Long = delayMs.coerceIn(0L, 5_000L)
}
