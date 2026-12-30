// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import de.faserf.mediacore.engine.AdaptiveDynamicRangeProcessor
import de.faserf.mediacore.engine.HapticPulseFrame
import de.faserf.mediacore.engine.MusicHapticsAnalyzer
import de.faserf.mediacore.engine.SurroundDownmixMath
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Media3 `BaseAudioProcessor` applying ReplayGain linear gain, Adaptive DRC normalization,
 * Camelot bass-swap low-shelf EQ crossover, mono fold, and Phone-only haptic pulse analysis.
 *
 * Designed to sit right beside `CrossfadeFilterAudioProcessor` inside [DualDeckPlayerEngine].
 */
@UnstableApi
class RhythmDspAudioProcessor(
    private val isTvDevice: Boolean = false,
    private val onHapticFrame: ((HapticPulseFrame) -> Unit)? = null,
    private val onBeatEnergy: ((Float) -> Unit)? = null,
) : BaseAudioProcessor() {
    @Volatile var replayGainLinear: Float = 1.0f
    @Volatile var adaptiveDrcEnabled: Boolean = false
    @Volatile var monoFoldEnabled: Boolean = false
    @Volatile var bassBoostDb: Float = 0.0f
    @Volatile var deckLowCutDb: Float = 0.0f
    @Volatile var hapticsEnabled: Boolean = false
    @Volatile var surroundDownmixEnabled: Boolean = true
    @Volatile var sampleRateCapHz: Int = 0

    private val drc = AdaptiveDynamicRangeProcessor(48_000)
    private val hapticsAnalyzer = MusicHapticsAnalyzer(48_000)
    private var peakLimiter = LookAheadPeakLimiter()
    private var sampleBuffer = FloatArray(0)
    private var hapticsFrameCounter = 0
    private var energyFrameCounter = 0
    private var smoothedEnergy = 0f

    // One-pole / biquad low-shelf state per channel (up to 8ch)
    private var shelfX1 = FloatArray(8)
    private var shelfX2 = FloatArray(8)
    private var shelfY1 = FloatArray(8)
    private var shelfY2 = FloatArray(8)
    private var cachedShelfDb = Float.NaN
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f
    private var a1 = 0f; private var a2 = 0f

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT &&
            inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT
        ) {
            return AudioProcessor.AudioFormat.NOT_SET
        }
        val sr = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
        drc.setSampleRate(sr)
        hapticsAnalyzer.configureFilters(sr)
        peakLimiter = LookAheadPeakLimiter(sampleRateHz = sr, channels = inputAudioFormat.channelCount.coerceAtLeast(1))
        cachedShelfDb = Float.NaN
        return inputAudioFormat
    }

    override fun onFlush() {
        drc.reset()
        hapticsAnalyzer.reset()
        peakLimiter.reset()
        shelfX1.fill(0f); shelfX2.fill(0f); shelfY1.fill(0f); shelfY2.fill(0f)
        hapticsFrameCounter = 0
        energyFrameCounter = 0
        smoothedEnergy = 0f
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return

        val needsDsp = kotlin.math.abs(replayGainLinear - 1.0f) > 0.005f ||
            adaptiveDrcEnabled ||
            monoFoldEnabled ||
            (surroundDownmixEnabled && inputAudioFormat.channelCount >= 6) ||
            kotlin.math.abs(bassBoostDb + deckLowCutDb) > 0.25f ||
            (!isTvDevice && hapticsEnabled && onHapticFrame != null)

        val channels = inputAudioFormat.channelCount.coerceAtLeast(1)
        val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val bytesPerSample = if (isFloat) 4 else 2
        val sampleCount = remaining / bytesPerSample
        val frameCount = sampleCount / channels

        if (!needsDsp) {
            if (onBeatEnergy != null && frameCount > 0) {
                val sr = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
                energyFrameCounter += frameCount
                if (energyFrameCounter >= sr / 15) {
                    energyFrameCounter = 0
                    val startPos = inputBuffer.position()
                    var sumSq = 0f
                    val step = (sampleCount / 64).coerceAtLeast(1)
                    var n = 0
                    var i = 0
                    while (i < sampleCount) {
                        val s = if (isFloat) inputBuffer.getFloat(startPos + i * 4) else inputBuffer.getShort(startPos + i * 2) / 32768.0f
                        sumSq += s * s
                        n++
                        i += step
                    }
                    val rms = if (n > 0) sqrt(sumSq / n) else 0f
                    smoothedEnergy = smoothedEnergy * 0.55f + (rms * 3.2f).coerceIn(0f, 1f) * 0.45f
                    onBeatEnergy.invoke(smoothedEnergy)
                }
            }
            val out = replaceOutputBuffer(remaining)
            out.put(inputBuffer)
            out.flip()
            return
        }

        if (frameCount <= 0) {
            inputBuffer.position(inputBuffer.limit())
            return
        }
        if (sampleBuffer.size < sampleCount) sampleBuffer = FloatArray(sampleCount)

        if (isFloat) {
            for (i in 0 until sampleCount) sampleBuffer[i] = inputBuffer.float
        } else {
            for (i in 0 until sampleCount) sampleBuffer[i] = inputBuffer.short / 32768.0f
        }

        val rg = replayGainLinear.coerceIn(0.1f, 4.0f)
        if (kotlin.math.abs(rg - 1.0f) > 0.005f) {
            for (i in 0 until sampleCount) sampleBuffer[i] *= rg
        }

        val totalShelfDb = (bassBoostDb + deckLowCutDb).coerceIn(-24f, 12f)
        if (kotlin.math.abs(totalShelfDb) > 0.25f) {
            updateLowShelfIfNeeded(totalShelfDb, inputAudioFormat.sampleRate.coerceAtLeast(8_000))
            applyLowShelf(sampleBuffer, frameCount, channels)
        }

        if (adaptiveDrcEnabled) {
            drc.processInPlace(sampleBuffer, frameCount, channels, enabled = true)
        }

        if (surroundDownmixEnabled && channels >= 6) {
            val stereo = SurroundDownmixMath.downmixToStereo(sampleBuffer, frameCount, channels)
            for (f in 0 until frameCount) {
                val base = f * channels
                sampleBuffer[base] = stereo[f * 2]
                sampleBuffer[base + 1] = stereo[f * 2 + 1]
                for (ch in 2 until channels) sampleBuffer[base + ch] = 0f
            }
        }
        if (monoFoldEnabled && channels >= 2) {
            for (f in 0 until frameCount) {
                val base = f * channels
                var sum = 0f
                for (ch in 0 until channels) sum += sampleBuffer[base + ch]
                val avg = sum / channels
                for (ch in 0 until channels) sampleBuffer[base + ch] = avg
            }
        }

        if (!isTvDevice && hapticsEnabled && onHapticFrame != null) {
            val frame = hapticsAnalyzer.analyzeInterleaved(sampleBuffer, frameCount, channels)
            hapticsFrameCounter += frameCount
            if (frame.isKick || hapticsFrameCounter >= inputAudioFormat.sampleRate / 20) {
                hapticsFrameCounter = 0
                onHapticFrame.invoke(frame)
            }
        }
        if (onBeatEnergy != null && frameCount > 0) {
            val sr = inputAudioFormat.sampleRate.coerceAtLeast(8_000)
            energyFrameCounter += frameCount
            if (energyFrameCounter >= sr / 15) {
                energyFrameCounter = 0
                var sumSq = 0f
                val step = (sampleCount / 64).coerceAtLeast(1)
                var n = 0
                var i = 0
                while (i < sampleCount) {
                    val s = sampleBuffer[i]
                    sumSq += s * s
                    n++
                    i += step
                }
                val rms = if (n > 0) sqrt(sumSq / n) else 0f
                smoothedEnergy = smoothedEnergy * 0.55f + (rms * 3.2f).coerceIn(0f, 1f) * 0.45f
                onBeatEnergy.invoke(smoothedEnergy)
            }
        }

        peakLimiter.processInPlace(sampleBuffer, frameCount)
        val out = replaceOutputBuffer(sampleCount * bytesPerSample)
        if (isFloat) {
            for (i in 0 until sampleCount) out.putFloat(sampleBuffer[i].coerceIn(-1f, 1f))
        } else {
            for (i in 0 until sampleCount) {
                val s = (sampleBuffer[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                out.putShort(s)
            }
        }
        out.flip()
    }

    private fun updateLowShelfIfNeeded(gainDb: Float, sr: Int) {
        if (cachedShelfDb == gainDb) return
        cachedShelfDb = gainDb
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * 140.0 / sr
        val cosW = cos(w0)
        val alpha = sin(w0) / 2.0 * sqrt((a + 1.0 / a) * (1.0 / 0.75 - 1.0) + 2.0)
        val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1.0) + (a - 1.0) * cosW + twoSqrtAAlpha
        b0 = ((a * ((a + 1.0) - (a - 1.0) * cosW + twoSqrtAAlpha)) / a0).toFloat()
        b1 = ((2.0 * a * ((a - 1.0) - (a + 1.0) * cosW)) / a0).toFloat()
        b2 = ((a * ((a + 1.0) - (a - 1.0) * cosW - twoSqrtAAlpha)) / a0).toFloat()
        a1 = ((-2.0 * ((a - 1.0) + (a + 1.0) * cosW)) / a0).toFloat()
        a2 = (((a + 1.0) + (a - 1.0) * cosW - twoSqrtAAlpha) / a0).toFloat()
    }

    private fun applyLowShelf(buf: FloatArray, frameCount: Int, channels: Int) {
        val chCount = channels.coerceAtMost(shelfX1.size)
        for (f in 0 until frameCount) {
            val base = f * channels
            for (ch in 0 until chCount) {
                val x = buf[base + ch]
                val y = b0 * x + b1 * shelfX1[ch] + b2 * shelfX2[ch] - a1 * shelfY1[ch] - a2 * shelfY2[ch]
                shelfX2[ch] = shelfX1[ch]; shelfX1[ch] = x
                shelfY2[ch] = shelfY1[ch]; shelfY1[ch] = y
                buf[base + ch] = y
            }
        }
    }
}
