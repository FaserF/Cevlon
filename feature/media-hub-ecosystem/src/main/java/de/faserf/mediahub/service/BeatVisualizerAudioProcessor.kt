// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/** Throttled real-time FFT spectrum & kick/bass onset snapshot. */
data class BeatSpectrumFrame(
    val bands: FloatArray = FloatArray(32),
    val peaks: FloatArray = FloatArray(32),
    val bassEnergy: Float = 0f,
    val onsetDetected: Boolean = false,
)

/**
 * Zero-copy passthrough Media3 [AudioProcessor] that computes a 1024-pt radix-2 FFT
 * into 32 log-spaced bands + bass onset impulse ONLY when [visualizerVisible] is true
 * (preserving hardware audio offload eligibility when hidden).
 */
class BeatVisualizerAudioProcessor(
    private val bandCount: Int = 32,
    private val fftSize: Int = 1024,
) : BaseAudioProcessor() {
    @Volatile var visualizerVisible: Boolean = false

    private val _spectrum = MutableStateFlow(BeatSpectrumFrame(FloatArray(bandCount), FloatArray(bandCount)))
    val spectrum: StateFlow<BeatSpectrumFrame> = _spectrum.asStateFlow()

    private val ring = FloatArray(fftSize)
    private var ringIdx = 0
    private var lastEmitNs = 0L
    private var smoothBands = FloatArray(bandCount)
    private var peakBands = FloatArray(bandCount)
    private var avgBass = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        return if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            inputAudioFormat
        } else {
            AudioProcessor.AudioFormat.NOT_SET
        }
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining <= 0) return
        val out = replaceOutputBuffer(remaining)
        val copy = inputBuffer.duplicate()
        out.put(copy)
        out.flip()

        if (visualizerVisible) {
            samplePcm(inputBuffer)
            val now = System.nanoTime()
            if (now - lastEmitNs >= 16_000_000L) {
                lastEmitNs = now
                computeAndEmit(inputAudioFormat.sampleRate.coerceAtLeast(8_000))
            }
        }
        inputBuffer.position(inputBuffer.limit())
    }

    private fun samplePcm(buf: ByteBuffer) {
        val dup = buf.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        val ch = inputAudioFormat.channelCount.coerceAtLeast(1)
        if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
            while (dup.remaining() >= 2 * ch) {
                var sum = 0f
                for (c in 0 until ch) sum += dup.short / 32768f
                ring[ringIdx] = sum / ch
                ringIdx = (ringIdx + 1) % fftSize
            }
        } else if (inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT) {
            while (dup.remaining() >= 4 * ch) {
                var sum = 0f
                for (c in 0 until ch) sum += dup.float
                ring[ringIdx] = (sum / ch).coerceIn(-1f, 1f)
                ringIdx = (ringIdx + 1) % fftSize
            }
        }
    }

    private val hann = DoubleArray(fftSize) { i -> 0.5 * (1.0 - kotlin.math.cos(2.0 * kotlin.math.PI * i / (fftSize - 1))) }

    private fun computeAndEmit(sampleRateHz: Int) {
        val real = DoubleArray(fftSize) { i -> ring[(ringIdx + i) % fftSize].toDouble() * hann[i] }
        val imag = DoubleArray(fftSize)
        Radix2Fft.transformInPlace(real, imag)
        val next = computeLogBands(real, imag, sampleRateHz, bandCount)
        var bassSum = 0f
        for (b in 0 until bandCount) {
            val v = next[b]
            smoothBands[b] = if (v > smoothBands[b]) v else smoothBands[b] * 0.78f + v * 0.22f
            peakBands[b] = max(v, (peakBands[b] - 0.025f).coerceAtLeast(0f))
            if (b < 4) bassSum += smoothBands[b]
        }
        val bass = bassSum / 4f
        val onset = bass > avgBass * 1.38f && bass > 0.14f
        avgBass = avgBass * 0.90f + bass * 0.10f
        _spectrum.value = BeatSpectrumFrame(smoothBands.copyOf(), peakBands.copyOf(), bass, onset)
    }

    companion object {
        /** Pure log-spaced spectral band mapping exposed for unit testing. */
        fun computeLogBands(real: DoubleArray, imag: DoubleArray, sampleRateHz: Int, bandCount: Int): FloatArray {
            val half = real.size / 2
            val minHz = 40.0
            val maxHz = (sampleRateHz * 0.45).coerceAtLeast(minHz * 2.0)
            val logRatio = ln(maxHz / minHz)
            val out = FloatArray(bandCount)
            for (b in 0 until bandCount) {
                val f0 = minHz * exp(logRatio * b / bandCount)
                val f1 = minHz * exp(logRatio * (b + 1) / bandCount)
                val k0 = (f0 * real.size / sampleRateHz).toInt().coerceIn(1, half - 1)
                val k1 = (f1 * real.size / sampleRateHz).toInt().coerceIn(k0, half - 1)
                var sum = 0.0
                for (k in k0..k1) {
                    sum += sqrt(real[k] * real[k] + imag[k] * imag[k])
                }
                val avg = sum / ((k1 - k0 + 1) * real.size * 0.25)
                out[b] = avg.toFloat().coerceIn(0f, 1f)
            }
            return out
        }
    }
}
