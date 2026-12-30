// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.state

/**
 * Midnight-wrapping scheduled Bedtime quiet window policy:
 * dims UI to OLED blackout, enables Night EQ, and arms auto-sleep during configured hours.
 */
data class BedtimeSchedulePolicy(
    val enabled: Boolean = false,
    val startMinuteOfDay: Int = 23 * 60,
    val endMinuteOfDay: Int = 7 * 60,
    val enableAmoledDim: Boolean = true,
    val enableNightEq: Boolean = true,
    val autoSleepMinutes: Int = 30,
) {
    fun isActive(minuteOfDay: Int): Boolean {
        if (!enabled) return false
        val m = minuteOfDay.mod(1440)
        val s = startMinuteOfDay.mod(1440)
        val e = endMinuteOfDay.mod(1440)
        if (s == e) return true
        return if (s < e) m in s until e else (m >= s || m < e)
    }
}

/**
 * Tracks early skips (`playedMs < earlyThresholdMs`) per track ID to support opt-in
 * habitual auto-skip in queues and radio mixes.
 */
class SkipAffinityTracker(
    private val earlyThresholdMs: Long = 20_000L,
    private val autoSkipAfterCount: Int = 3,
) {
    private val counts = mutableMapOf<String, Int>()

    fun recordPlaybackEnd(trackId: String, playedMs: Long, completed: Boolean) {
        if (trackId.isBlank()) return
        if (completed || playedMs >= earlyThresholdMs) {
            counts.remove(trackId)
        } else {
            counts[trackId] = (counts[trackId] ?: 0) + 1
        }
    }

    fun shouldAutoSkip(trackId: String): Boolean = (counts[trackId] ?: 0) >= autoSkipAfterCount
    fun skipCount(trackId: String): Int = counts[trackId] ?: 0
}

/**
 * Detects a track's "best part" timestamp from chorus repetition in synced lyrics
 * or peak intensity inside a heatmap array.
 */
object BestPartDetector {
    fun fromLyricsLines(lines: List<Pair<Long, String>>): Long? {
        if (lines.size < 4) return null
        val freq = linkedMapOf<String, MutableList<Long>>()
        for ((ts, raw) in lines) {
            val norm = raw.trim().lowercase().replace(Regex("[^a-z0-9 ]"), "")
            if (norm.length < 12) continue
            freq.getOrPut(norm) { mutableListOf() }.add(ts)
        }
        val repeated = freq.values.filter { it.size >= 2 }.maxByOrNull { it.size } ?: return null
        return repeated.firstOrNull()
    }

    fun fromHeatmap(values: FloatArray, durationMs: Long): Long? {
        if (values.isEmpty() || durationMs <= 0L) return null
        var bestIdx = 0
        var bestVal = -1f
        for (i in values.indices) {
            if (values[i] > bestVal) {
                bestVal = values[i]
                bestIdx = i
            }
        }
        return if (bestVal > 0f) (bestIdx.toLong() * durationMs) / values.size else null
    }
}

/** Pure podcast progress tracker with >=97% completion rule. */
object PodcastCompletionPolicy {
    const val COMPLETE_THRESHOLD = 0.97

    fun isCompleted(positionMs: Long, durationMs: Long): Boolean {
        if (durationMs <= 0L) return false
        return positionMs.toDouble() / durationMs.toDouble() >= COMPLETE_THRESHOLD
    }
}
