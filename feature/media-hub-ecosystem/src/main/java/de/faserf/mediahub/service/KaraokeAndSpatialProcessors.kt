// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import kotlin.math.PI
import kotlin.math.exp

/**
 * Clean-room DSP kernels for:
 * 1) Bass-preserving Mid/Side karaoke vocal suppressor (keeps <180 Hz kick/sub centered).
 * 2) Click-free Mid/Side stereo spatial widener with makeup gain and glide.
 * 3) Schroeder Freeverb-style 4-comb + 2-allpass low-CPU stereo reverb.
 */
object KaraokeAndSpatialDsp {
    /** 1-pole lowpass coefficient for a given cutoff frequency (Hz). */
    fun lowpassAlpha(cutoffHz: Float, sampleRateHz: Int): Float {
        val dt = 1.0 / sampleRateHz.coerceAtLeast(8_000)
        val rc = 1.0 / (2.0 * PI * cutoffHz.coerceAtLeast(20f))
        return (dt / (rc + dt)).toFloat().coerceIn(0.001f, 0.99f)
    }

    /**
     * Suppresses centered mid-band vocals while preserving low-frequency stereo bass below [bassCrossoverHz].
     * `suppression` in `0f..1f` (0 = dry, 1 = full vocal suppression above 180 Hz).
     */
    class BassPreservingKaraoke(
        private val sampleRateHz: Int = 48_000,
        private val bassCrossoverHz: Float = 180f,
    ) {
        private val alpha = lowpassAlpha(bassCrossoverHz, sampleRateHz)
        private var lpL = 0f
        private var lpR = 0f

        fun reset() { lpL = 0f; lpR = 0f }

        fun processStereoInPlace(interleaved: FloatArray, frameCount: Int, suppression: Float) {
            val s = suppression.coerceIn(0f, 1f)
            if (s <= 0.001f) return
            val limit = (frameCount * 2).coerceAtMost(interleaved.size)
            var i = 0
            while (i + 1 < limit) {
                val l = interleaved[i]
                val r = interleaved[i + 1]
                lpL += alpha * (l - lpL)
                lpR += alpha * (r - lpR)
                val hiL = l - lpL
                val hiR = r - lpR
                val midHi = (hiL + hiR) * 0.5f
                val sideHi = (hiL - hiR) * 0.5f
                val attenuatedMid = midHi * (1f - s)
                interleaved[i] = (lpL + attenuatedMid + sideHi).coerceIn(-1f, 1f)
                interleaved[i + 1] = (lpR + attenuatedMid - sideHi).coerceIn(-1f, 1f)
                i += 2
            }
        }
    }

    /** Mid/Side stereo widener (`width = 1.0f` dry, `0.0f` mono, `1.8f` wide). */
    class StereoSpatializer {
        private var currentWidth = 1.0f

        fun processStereoInPlace(interleaved: FloatArray, frameCount: Int, targetWidth: Float) {
            val w = targetWidth.coerceIn(0f, 2.5f)
            val limit = (frameCount * 2).coerceAtMost(interleaved.size)
            var i = 0
            while (i + 1 < limit) {
                currentWidth += (w - currentWidth) * 0.015f
                val l = interleaved[i]
                val r = interleaved[i + 1]
                val mid = (l + r) * 0.5f
                val side = (l - r) * 0.5f * currentWidth
                interleaved[i] = (mid + side).coerceIn(-1f, 1f)
                interleaved[i + 1] = (mid - side).coerceIn(-1f, 1f)
                i += 2
            }
        }
    }

    /** Schroeder 4-comb + 2-allpass reverb with sample-rate-scaled RT60 decay and zero-copy bypass. */
    class CompactReverb(sampleRateHz: Int = 48_000, rt60Sec: Float = 1.4f) {
        private val sr = sampleRateHz.coerceAtLeast(8_000)
        private val scale = sr / 44_100f
        private val combDelays = intArrayOf(1116, 1188, 1277, 1356).map { (it * scale).toInt().coerceAtLeast(16) }
        private val combBufs = combDelays.map { FloatArray(it) }
        private val combIdx = IntArray(combDelays.size)
        private val combLp = FloatArray(combDelays.size)
        private val safeRt60 = if (rt60Sec.isFinite()) rt60Sec.coerceIn(0.3f, 5.0f) else 1.2f
        private val combFeedback = combDelays.map { d ->
            exp(-6.907755278982137 * d.toDouble() / (safeRt60 * sr.toDouble())).toFloat().coerceIn(0.3f, 0.92f)
        }.toFloatArray()
        private val allpassDelays = intArrayOf(556, 441).map { (it * scale).toInt().coerceAtLeast(8) }
        private val allpassBufs = allpassDelays.map { FloatArray(it) }
        private val allpassIdx = IntArray(allpassDelays.size)

        fun reset() {
            combBufs.forEach { it.fill(0f) }
            combIdx.fill(0)
            combLp.fill(0f)
            allpassBufs.forEach { it.fill(0f) }
            allpassIdx.fill(0)
        }

        fun processStereoInPlace(interleaved: FloatArray, frameCount: Int, wetMix: Float) {
            val wet = wetMix.coerceIn(0f, 0.85f)
            if (wet <= 0.001f) return
            val dry = 1f - wet * 0.4f
            val limit = (frameCount * 2).coerceAtMost(interleaved.size)
            var i = 0
            while (i + 1 < limit) {
                val monoIn = (interleaved[i] + interleaved[i + 1]) * 0.25f
                var acc = 0f
                for (c in combBufs.indices) {
                    val buf = combBufs[c]
                    val idx = combIdx[c]
                    val out = buf[idx]
                    combLp[c] = out * 0.7f + combLp[c] * 0.3f
                    buf[idx] = monoIn + combLp[c] * combFeedback[c]
                    combIdx[c] = (idx + 1) % buf.size
                    acc += out
                }
                var rev = acc * 0.25f
                for (a in allpassBufs.indices) {
                    val buf = allpassBufs[a]
                    val idx = allpassIdx[a]
                    val bufOut = buf[idx]
                    val y = -rev * 0.5f + bufOut
                    buf[idx] = rev + bufOut * 0.5f
                    allpassIdx[a] = (idx + 1) % buf.size
                    rev = y
                }
                interleaved[i] = (interleaved[i] * dry + rev * wet).coerceIn(-1f, 1f)
                interleaved[i + 1] = (interleaved[i + 1] * dry + rev * wet).coerceIn(-1f, 1f)
                i += 2
            }
        }
    }
}
