// SPDX-License-Identifier: GPL-3.0-only
// TV D-pad SeekBurst & throttled Scrubber state; see THIRD_PARTY_NOTICES.md.
package de.faserf.cinema.player

/**
 * Accumulates rapid/held D-Pad Left/Right presses into a single batched seek flushed on
 * key-up or after [debounceMs] of inactivity, with progressive repeat acceleration.
 */
class CinemaSeekBurst(
    private val debounceMs: Long = DEBOUNCE_MS,
) {
    var active: Boolean = false
        private set
    var previewMs: Long = 0L
        private set
    private var lastPressAtMs: Long = 0L
    private var burstCount: Int = 0

    fun step(
        forward: Boolean,
        repeatCount: Int,
        baseStepSeconds: Int,
        currentPosMs: Long,
        durationMs: Long,
        nowMs: Long,
    ): Long {
        if (!active) {
            active = true
            previewMs = currentPosMs
            burstCount = 0
        }
        burstCount++
        lastPressAtMs = nowMs
        val multiplier = when {
            repeatCount >= 12 || burstCount >= 16 -> 6L
            repeatCount >= 6 || burstCount >= 8 -> 3L
            repeatCount >= 2 || burstCount >= 4 -> 2L
            else -> 1L
        }
        val deltaMs = baseStepSeconds.coerceAtLeast(1) * 1_000L * multiplier * if (forward) 1L else -1L
        previewMs = (previewMs + deltaMs).coerceIn(0L, durationMs.coerceAtLeast(0L))
        return previewMs
    }

    fun shouldFlush(nowMs: Long): Boolean = active && nowMs - lastPressAtMs >= debounceMs

    fun flush(): Long? {
        if (!active) return null
        active = false
        burstCount = 0
        return previewMs
    }

    fun cancel() {
        active = false
        burstCount = 0
    }

    companion object {
        const val DEBOUNCE_MS = 800L
    }
}

/**
 * Live-follow scrubber policy: throttles live seek updates to [liveSeekThrottleMs],
 * clamps drag near end with [endMarginMs] so scrubbing cannot accidentally trigger EOF,
 * and reverts to origin on cancel.
 */
class CinemaScrubberState(
    private val liveSeekThrottleMs: Long = LIVE_SEEK_THROTTLE_MS,
    private val endMarginMs: Long = END_MARGIN_MS,
) {
    var dragging: Boolean = false
        private set
    var originMs: Long = 0L
        private set
    var previewMs: Long = 0L
        private set
    private var lastLiveSeekAtMs: Long = 0L

    fun begin(currentPosMs: Long) {
        dragging = true
        originMs = currentPosMs
        previewMs = currentPosMs
        lastLiveSeekAtMs = 0L
    }

    /** Returns a throttled live seek target when due, or null. */
    fun update(targetMs: Long, durationMs: Long, nowMs: Long): Long? {
        val maxTarget = (durationMs - endMarginMs).coerceAtLeast(0L)
        previewMs = if (durationMs > 0L) targetMs.coerceIn(0L, maxTarget) else 0L
        if (nowMs - lastLiveSeekAtMs >= liveSeekThrottleMs) {
            lastLiveSeekAtMs = nowMs
            return previewMs
        }
        return null
    }

    fun commit(): Long {
        dragging = false
        return previewMs
    }

    fun cancel(): Long {
        dragging = false
        return originMs
    }

    companion object {
        const val LIVE_SEEK_THROTTLE_MS = 200L
        const val END_MARGIN_MS = 5_000L
    }
}
