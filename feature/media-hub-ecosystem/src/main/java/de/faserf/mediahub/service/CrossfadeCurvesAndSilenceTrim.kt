// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Crossfade gain curves for dual-deck music transitions. */
enum class CrossfadeCurve {
    LINEAR,
    EQUAL_POWER,
    S_CURVE,
    EXPONENTIAL_DIP;

    /** Returns `(outgoingGain, incomingGain)` pair for normalized transition progress `t` in `[0, 1]`. */
    fun gains(progress01: Float): Pair<Float, Float> {
        val t = progress01.coerceIn(0f, 1f)
        return when (this) {
            LINEAR -> (1f - t) to t
            EQUAL_POWER -> cos(t * PI.toFloat() * 0.5f) to sin(t * PI.toFloat() * 0.5f)
            S_CURVE -> {
                val smooth = t * t * (3f - 2f * t)
                (1f - smooth) to smooth
            }
            EXPONENTIAL_DIP -> {
                val outG = (1f - t) * (1f - t)
                val inG = t * t
                outG to inG
            }
        }
    }
}

/**
 * Clean-room podcast silence trimmer policy: detects sustained low-energy frames below [thresholdDbfs]
 * longer than [minSilenceMs] so speech players can smoothly skip dead air.
 */
class PodcastSilenceDetector(
    private val thresholdDbfs: Float = -42f,
    private val minSilenceMs: Long = 600L,
) {
    private var silenceAccumMs: Long = 0L

    fun reset() { silenceAccumMs = 0L }

    /** Returns `true` when the current frame lies inside a skippable dead-air gap. */
    fun feedFrame(rmsDbfs: Float, frameDurationMs: Long): Boolean {
        if (rmsDbfs < thresholdDbfs) {
            silenceAccumMs += frameDurationMs.coerceAtLeast(0L)
            return silenceAccumMs >= minSilenceMs
        }
        silenceAccumMs = 0L
        return false
    }

    /** Computes total normalized RMS energy (equal-power sanity helper). */
    fun combinedPower(outGain: Float, inGain: Float): Float =
        sqrt((outGain * outGain + inGain * inGain).coerceAtLeast(0f))
}
