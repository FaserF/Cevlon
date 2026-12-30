// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sqrt

/** 6-state live PCM spectral and bit-depth verification verdict. */
enum class LosslessIntegrityVerdict(val label: String, val detail: String) {
    CHECKING("Checking…", "Gathering enough loud frames to verify spectrum."),
    HI_RES_VERIFIED("Hi-Res Verified", "Genuine ultrasonic content extends above 24 kHz."),
    LOSSLESS_VERIFIED("Lossless Verified", "Full audible spectrum extends cleanly past 21.5 kHz."),
    BIT_DEPTH_16_ONLY("16-bit in 24-bit", "Upper 24-bit container carries zero-padded 16-bit PCM."),
    UPSAMPLED("Upsampled", "Hi-res sample rate container with frequency cutoff below 22.5 kHz."),
    LOSSY_SOURCE("Lossy Source", "Sharp high-frequency shelf below 19.6 kHz indicates lossy transcode."),
    NOT_CONFIRMED("Not Confirmed", "High-frequency energy sits in the ambiguous 19.6–21.2 kHz band."),
}

/**
 * Accumulating gated spectral verifier: skips quiet intros, gates windows below [gateDbfs],
 * averages power spectra across [minWindows] Hann-windowed 2048-pt frames, and checks 24-bit LSBs.
 */
class AccumulatingSpectralVerifier(
    private val fftSize: Int = 2048,
    private val minWindows: Int = 24,
    private val gateDbfs: Double = -45.0,
) {
    private val hann = DoubleArray(fftSize) { i -> 0.5 * (1.0 - cos(2.0 * PI * i / (fftSize - 1))) }
    private val powerSum = DoubleArray(fftSize / 2)
    private var accumulatedWindows = 0
    private var observedNonZeroLowByte = false
    private var lowByteChecked = false
    private var sampleRateHz = 44_100
    private var containerBitDepth = 16
    private var skippedIntroSamples = 0L

    fun reset(sampleRateHz: Int, bitDepth: Int) {
        this.sampleRateHz = sampleRateHz.coerceAtLeast(8_000)
        this.containerBitDepth = bitDepth.coerceAtLeast(16)
        powerSum.fill(0.0)
        accumulatedWindows = 0
        observedNonZeroLowByte = false
        lowByteChecked = false
        skippedIntroSamples = 0L
    }

    /** Optional 24-bit raw sample LSB check (pass `(sample24 and 0xFF) != 0`). */
    fun observeLowByteActivity(nonZero: Boolean) {
        lowByteChecked = true
        if (nonZero) observedNonZeroLowByte = true
    }

    /** Feeds mono normalized float samples in [-1, 1]; returns updated verdict. */
    fun feedMonoWindow(samples: FloatArray, skipIntroCheck: Boolean = false): LosslessIntegrityVerdict {
        if (!skipIntroCheck) {
            val minIntro = sampleRateHz.toLong() * 5L
            if (skippedIntroSamples < minIntro) {
                skippedIntroSamples += samples.size
                return LosslessIntegrityVerdict.CHECKING
            }
        }
        if (samples.size < fftSize) return verdict()
        var energy = 0.0
        for (i in 0 until fftSize) energy += samples[i] * samples[i]
        val rmsDbfs = 20.0 * log10(sqrt(energy / fftSize).coerceAtLeast(1e-9))
        if (rmsDbfs < gateDbfs) return verdict()

        val real = DoubleArray(fftSize) { i -> samples[i] * hann[i] }
        val imag = DoubleArray(fftSize)
        Radix2Fft.transformInPlace(real, imag)
        for (k in 0 until fftSize / 2) {
            powerSum[k] += real[k] * real[k] + imag[k] * imag[k]
        }
        accumulatedWindows++
        return verdict()
    }

    fun verdict(): LosslessIntegrityVerdict {
        if (accumulatedWindows < minWindows) return LosslessIntegrityVerdict.CHECKING
        val binHz = sampleRateHz.toDouble() / fftSize.toDouble()
        val hannGain = fftSize * 0.25
        val powerNorm = hannGain * hannGain
        val avgDb = DoubleArray(fftSize / 2) { k ->
            10.0 * log10((powerSum[k] / accumulatedWindows / powerNorm).coerceAtLeast(1e-18))
        }
        fun bandPowerStats(loHz: Double, hiHz: Double): Pair<Double, Double> {
            val lo = (loHz / binHz).toInt().coerceIn(0, avgDb.lastIndex)
            val hi = (hiHz / binHz).toInt().coerceIn(lo, avgDb.lastIndex)
            var totalLinear = 0.0
            var peakDb = -180.0
            for (k in lo..hi) {
                totalLinear += (powerSum[k] / accumulatedWindows / powerNorm)
                if (avgDb[k] > peakDb) peakDb = avgDb[k]
            }
            val totalDb = 10.0 * log10(totalLinear.coerceAtLeast(1e-18))
            return totalDb to peakDb
        }
        val (midDb, midPeakDb) = bandPowerStats(500.0, 10_000.0)
        if (midDb < -65.0) return LosslessIntegrityVerdict.CHECKING

        val cutoffHz = estimateCutoffHz(avgDb, midPeakDb, binHz)
        return when {
            sampleRateHz > 48_000 && cutoffHz > 24_000.0 -> {
                if (containerBitDepth >= 24 && lowByteChecked && !observedNonZeroLowByte) LosslessIntegrityVerdict.BIT_DEPTH_16_ONLY
                else LosslessIntegrityVerdict.HI_RES_VERIFIED
            }
            sampleRateHz > 48_000 && cutoffHz < 22_500.0 -> LosslessIntegrityVerdict.UPSAMPLED
            cutoffHz < 19_600.0 -> LosslessIntegrityVerdict.LOSSY_SOURCE
            cutoffHz < 21_200.0 -> LosslessIntegrityVerdict.NOT_CONFIRMED
            containerBitDepth >= 24 && lowByteChecked && !observedNonZeroLowByte -> LosslessIntegrityVerdict.BIT_DEPTH_16_ONLY
            else -> LosslessIntegrityVerdict.LOSSLESS_VERIFIED
        }
    }

    private fun estimateCutoffHz(avgDb: DoubleArray, midPeakDb: Double, binHz: Double): Double {
        val threshold = midPeakDb - 36.0
        for (k in avgDb.lastIndex downTo 1) {
            if (avgDb[k] >= threshold) return k * binHz
        }
        return 0.0
    }
}

/** Shared in-place radix-2 Cooley-Tukey FFT used by both the visualizer and spectral verifier. */
internal object Radix2Fft {
    fun transformInPlace(real: DoubleArray, imag: DoubleArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val half = len shr 1
            val angle = -2.0 * PI / len
            val wLenR = kotlin.math.cos(angle)
            val wLenI = kotlin.math.sin(angle)
            var i = 0
            while (i < n) {
                var wR = 1.0
                var wI = 0.0
                for (k in 0 until half) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + half] * wR - imag[i + k + half] * wI
                    val vI = real[i + k + half] * wI + imag[i + k + half] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + half] = uR - vR
                    imag[i + k + half] = uI - vI
                    val nextWr = wR * wLenR - wI * wLenI
                    wI = wR * wLenI + wI * wLenR
                    wR = nextWr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
