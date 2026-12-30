// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import kotlin.math.abs

/** Adaptive layout tier driven strictly by window size (phone, foldable, tablet, landscape). */
enum class MediaWindowLayout {
    COMPACT_PORTRAIT,
    SHORT_LANDSCAPE,
    WIDE_PANE;

    companion object {
        fun from(widthDp: Int, heightDp: Int): MediaWindowLayout = when {
            heightDp < 520 && widthDp > heightDp -> SHORT_LANDSCAPE
            widthDp >= 840 || (widthDp >= 640 && heightDp >= 560) -> WIDE_PANE
            else -> COMPACT_PORTRAIT
        }
    }
}

/**
 * Bounded slew-rate playback clock preventing visual micro-jitter on synced lyrics
 * while snapping immediately on seeks/discontinuities (> [hardSnapThresholdMs]).
 */
class SlewRatePlaybackClock(
    private val deadbandMs: Long = 15L,
    private val maxCatchupRatio: Double = 0.08,
    private val hardSnapThresholdMs: Long = 600L,
) {
    private var virtualMs: Double = 0.0
    private var lastTickNs: Long = 0L
    private var initialized: Boolean = false

    fun reset(positionMs: Long = 0L, nowNs: Long = System.nanoTime()) {
        virtualMs = positionMs.coerceAtLeast(0L).toDouble()
        lastTickNs = nowNs
        initialized = true
    }

    fun sample(reportedPositionMs: Long, isPlaying: Boolean, playbackSpeed: Float = 1f, nowNs: Long = System.nanoTime()): Long {
        val target = reportedPositionMs.coerceAtLeast(0L).toDouble()
        if (!initialized) {
            reset(reportedPositionMs, nowNs)
            return reportedPositionMs.coerceAtLeast(0L)
        }
        val dtSec = ((nowNs - lastTickNs).coerceIn(0L, 500_000_000L)) / 1_000_000_000.0
        lastTickNs = nowNs
        val drift = target - virtualMs
        if (!isPlaying || abs(drift) > hardSnapThresholdMs) {
            virtualMs = target
            return virtualMs.toLong()
        }
        val advance = dtSec * 1000.0 * playbackSpeed.coerceIn(0.25f, 3f)
        val correction = if (abs(drift) <= deadbandMs) 0.0 else (drift * maxCatchupRatio).coerceIn(-advance * 0.5 - 8.0, advance * 0.5 + 8.0)
        // Monotonic forward guard while playing
        virtualMs = maxOf(virtualMs, virtualMs + advance + correction)
        return virtualMs.toLong().coerceAtLeast(0L)
    }
}

/** Smooth crossfade metadata hold: keeps outgoing track metadata/lyrics until 50% crossfade. */
object SongBlendPolicy {
    fun shouldShowIncoming(crossfadeActive: Boolean, progress01: Float): Boolean =
        !crossfadeActive || progress01 >= 0.5f
}

/** TV low-RAM / 32-bit device performance degradation profile. */
data class TvDevicePerfProfile(
    val animateBackdrop: Boolean,
    val artworkDecodeSizePx: Int,
    val allowBlurEffects: Boolean,
) {
    companion object {
        fun forDevice(isLowRam: Boolean, is32BitAbi: Boolean): TvDevicePerfProfile =
            if (isLowRam || is32BitAbi) {
                TvDevicePerfProfile(animateBackdrop = false, artworkDecodeSizePx = 256, allowBlurEffects = false)
            } else {
                TvDevicePerfProfile(animateBackdrop = true, artworkDecodeSizePx = 520, allowBlurEffects = true)
            }
    }
}
