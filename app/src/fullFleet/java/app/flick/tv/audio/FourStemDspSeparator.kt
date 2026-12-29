// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.audio

import de.faserf.mediacore.engine.StemMixLevels
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Pure JVM 4-stem stereo DSP separator used as the clean-room fallback whenever no
 * on-device ONNX stem model is installed or thermal headroom restricts NPU execution.
 *
 * Decomposition guarantees exact unity reconstruction when all 4 stem gains are `1.0f`:
 * - **Bass** (`< 160 Hz`): zero-phase forward-backward 2nd-order Butterworth LP (`filtfilt`)
 * - **Vocals**: center-panned mid signal passed through a vocal-range band-pass biquad
 * - **Drums**: percussive transient bursts isolated via fast/slow envelope contrast
 * - **Other**: harmonic & wide-stereo residual (`input - bass - vocals - drums`)
 */
object FourStemDspSeparator {
    const val BASS_CUTOFF_HZ = 160.0
    const val VOCAL_CENTER_HZ = 1100.0
    const val VOCAL_Q = 0.65

    fun separate(
        pcm: FloatArray,
        sampleRateHz: Int,
        mix: StemMixLevels,
    ): FloatArray {
        val frames = pcm.size / 2
        if (frames == 0) return pcm.copyOf()
        val safeRate = sampleRateHz.coerceAtLeast(8_000).toDouble()

        val inL = FloatArray(frames) { pcm[it * 2] }
        val inR = FloatArray(frames) { pcm[it * 2 + 1] }
        val lpCoeffs = Biquad.lowPass(BASS_CUTOFF_HZ, q = 0.7071, sampleRateHz = safeRate)
        val bassL = lpCoeffs.filtfilt(inL)
        val bassR = lpCoeffs.filtfilt(inR)
        val vocalBp = Biquad.bandPass(VOCAL_CENTER_HZ, q = VOCAL_Q, sampleRateHz = safeRate)

        val out = FloatArray(pcm.size)
        var fastEnv = 0f
        var slowEnv = 0f
        val fastAlpha = (1.0 - exp(-1.0 / (safeRate * 0.002))).toFloat().coerceIn(0.01f, 0.8f)
        val slowAlpha = (1.0 - exp(-1.0 / (safeRate * 0.080))).toFloat().coerceIn(0.0005f, 0.1f)

        val vGain = mix.vocalsGain.coerceIn(0f, 2f)
        val dGain = mix.drumsGain.coerceIn(0f, 2f)
        val bGain = mix.bassGain.coerceIn(0f, 2f)
        val oGain = mix.otherGain.coerceIn(0f, 2f)

        for (i in 0 until frames) {
            val lIdx = i * 2
            val rIdx = lIdx + 1

            val highL = inL[i] - bassL[i]
            val highR = inR[i] - bassR[i]

            val mid = 0.5f * (highL + highR)
            val vocal = vocalBp.process(mid)

            val remL = highL - vocal
            val remR = highR - vocal

            val energy = 0.5f * (abs(remL) + abs(remR))
            if (i == 0) {
                fastEnv = energy
                slowEnv = energy
            } else {
                fastEnv += fastAlpha * (energy - fastEnv)
                slowEnv += slowAlpha * (energy - slowEnv)
            }

            val transientRatio = if (slowEnv > 1e-5f) (fastEnv - slowEnv) / slowEnv else 0f
            val drumMask = ((transientRatio - 0.15f) * 2.0f).coerceIn(0f, 1f)

            val drumsL = remL * drumMask
            val drumsR = remR * drumMask

            val otherL = remL - drumsL
            val otherR = remR - drumsR

            val mixedL = bassL[i] * bGain + vocal * vGain + drumsL * dGain + otherL * oGain
            val mixedR = bassR[i] * bGain + vocal * vGain + drumsR * dGain + otherR * oGain

            out[lIdx] = mixedL.coerceIn(-1f, 1f)
            out[rIdx] = mixedR.coerceIn(-1f, 1f)
        }
        if (pcm.size % 2 == 1) {
            out[pcm.lastIndex] = pcm.last()
        }
        return out
    }

    private class Biquad(
        private val b0: Float,
        private val b1: Float,
        private val b2: Float,
        private val a1: Float,
        private val a2: Float,
    ) {
        private var z1 = 0f
        private var z2 = 0f

        fun process(input: Float): Float {
            val output = b0 * input + z1
            z1 = b1 * input - a1 * output + z2
            z2 = b2 * input - a2 * output
            return output
        }

        fun filtfilt(signal: FloatArray): FloatArray {
            val n = signal.size
            val tmp = FloatArray(n)
            var fz1 = 0f
            var fz2 = 0f
            for (i in 0 until n) {
                val x = signal[i]
                val y = b0 * x + fz1
                fz1 = b1 * x - a1 * y + fz2
                fz2 = b2 * x - a2 * y
                tmp[i] = y
            }
            val out = FloatArray(n)
            var bz1 = 0f
            var bz2 = 0f
            for (i in n - 1 downTo 0) {
                val x = tmp[i]
                val y = b0 * x + bz1
                bz1 = b1 * x - a1 * y + bz2
                bz2 = b2 * x - a2 * y
                out[i] = y
            }
            return out
        }

        companion object {
            fun lowPass(freqHz: Double, q: Double, sampleRateHz: Double): Biquad {
                val clamped = freqHz.coerceIn(10.0, sampleRateHz * 0.45)
                val w0 = 2.0 * PI * clamped / sampleRateHz
                val cosW = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val a0 = 1.0 + alpha
                return Biquad(
                    b0 = ((1.0 - cosW) * 0.5 / a0).toFloat(),
                    b1 = ((1.0 - cosW) / a0).toFloat(),
                    b2 = ((1.0 - cosW) * 0.5 / a0).toFloat(),
                    a1 = ((-2.0 * cosW) / a0).toFloat(),
                    a2 = ((1.0 - alpha) / a0).toFloat(),
                )
            }

            fun bandPass(freqHz: Double, q: Double, sampleRateHz: Double): Biquad {
                val clamped = freqHz.coerceIn(40.0, sampleRateHz * 0.45)
                val w0 = 2.0 * PI * clamped / sampleRateHz
                val cosW = cos(w0)
                val alpha = sin(w0) / (2.0 * q)
                val a0 = 1.0 + alpha
                return Biquad(
                    b0 = (alpha / a0).toFloat(),
                    b1 = 0f,
                    b2 = (-alpha / a0).toFloat(),
                    a1 = ((-2.0 * cosW) / a0).toFloat(),
                    a2 = ((1.0 - alpha) / a0).toFloat(),
                )
            }
        }
    }
}
