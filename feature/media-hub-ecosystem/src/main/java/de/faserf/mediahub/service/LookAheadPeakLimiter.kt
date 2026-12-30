// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * Clean-room ring-buffered look-ahead peak limiter preventing hard clipping after EQ/LUFS gain.
 * Transparent unity gain when signal stays below [ceiling].
 */
class LookAheadPeakLimiter(
    sampleRateHz: Int = 48_000,
    channels: Int = 2,
    private val ceiling: Float = 0.99f,
    lookAheadMs: Float = 15f,
    releaseMs: Float = 50f,
) {
    private val ch = channels.coerceAtLeast(1)
    private val delayFrames = ((sampleRateHz.coerceAtLeast(8_000) * lookAheadMs) / 1000f).toInt().coerceIn(8, 2048)
    private val ring = FloatArray(delayFrames * ch)
    private val framePeaks = FloatArray(delayFrames)
    private var writeIdx = 0
    private var currentGain = 1.0f
    private val attackCoeff = 1.0f / delayFrames.toFloat()
    private val releaseCoeff = exp(-1.0 / (sampleRateHz.coerceAtLeast(8_000) * releaseMs / 1000.0)).toFloat()

    fun reset() {
        ring.fill(0f)
        framePeaks.fill(0f)
        writeIdx = 0
        currentGain = 1.0f
    }

    /** Processes interleaved float PCM in place. */
    fun processInPlace(samples: FloatArray, frameCount: Int) {
        val total = (frameCount * ch).coerceAtMost(samples.size)
        var offset = 0
        while (offset + ch <= total) {
            var peak = 0f
            for (c in 0 until ch) {
                peak = max(peak, abs(samples[offset + c]))
            }
            val base = writeIdx * ch
            framePeaks[writeIdx] = peak

            var windowPeak = 0f
            for (i in framePeaks.indices) {
                if (framePeaks[i] > windowPeak) windowPeak = framePeaks[i]
            }
            val targetGain = if (windowPeak > ceiling) ceiling / windowPeak else 1.0f
            currentGain = if (targetGain < currentGain) {
                max(targetGain, currentGain - (1.0f - targetGain) * attackCoeff).coerceAtMost(targetGain.coerceAtLeast(0.01f))
            } else {
                releaseCoeff * currentGain + (1f - releaseCoeff) * 1.0f
            }

            for (c in 0 until ch) {
                val delayed = ring[base + c]
                ring[base + c] = samples[offset + c]
                samples[offset + c] = (delayed * currentGain).coerceIn(-ceiling, ceiling)
            }
            writeIdx = (writeIdx + 1) % delayFrames
            offset += ch
        }
    }
}
