// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.audio

import de.faserf.mediacore.engine.StemMixLevels
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FourStemDspSeparatorTest {
    private val sampleRate = 48_000

    @Test
    fun unityGainsReconstructInputExactly() {
        val frames = 2_048
        val pcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val t = i.toDouble() / sampleRate
            pcm[i * 2] = (0.3 * sin(2 * PI * 75.0 * t) + 0.25 * sin(2 * PI * 1_100.0 * t)).toFloat()
            pcm[i * 2 + 1] = (0.3 * sin(2 * PI * 75.0 * t) + 0.25 * sin(2 * PI * 1_100.0 * t) + 0.15 * sin(2 * PI * 3_200.0 * t)).toFloat()
        }
        val out = FourStemDspSeparator.separate(
            pcm = pcm,
            sampleRateHz = sampleRate,
            mix = StemMixLevels(vocalsGain = 1f, drumsGain = 1f, bassGain = 1f, otherGain = 1f),
        )
        assertEquals(pcm.size, out.size)
        for (i in pcm.indices) {
            assertEquals("Mismatch at sample $i", pcm[i], out[i], 1e-4f)
        }
    }

    @Test
    fun bassGainAttenuatesLowFrequencySignalIndependently() {
        val frames = 9_600
        val pcm = stereoSine(frames, freqHz = 70.0, amp = 0.6f, sideSign = 1f)
        val full = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 1f, 1f))
        val mutedBass = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 0f, 1f))
        val mutedVocals = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(0f, 1f, 1f, 1f))

        val bassMutedRms = rms(mutedBass, startSample = 4_000, endSample = 15_000)
        val vocalMutedRms = rms(mutedVocals, startSample = 4_000, endSample = 15_000)
        val fullRms = rms(full, startSample = 4_000, endSample = 15_000)

        assertTrue("Expected muted bass RMS ($bassMutedRms) << full RMS ($fullRms)", bassMutedRms < fullRms * 0.15f)
        assertTrue("Expected muted vocals RMS ($vocalMutedRms) close to full RMS ($fullRms)", vocalMutedRms > fullRms * 0.9f)
    }

    @Test
    fun vocalsGainAttenuatesCenterMidVocalBandIndependently() {
        val frames = 9_600
        val pcm = stereoSine(frames, freqHz = 1_100.0, amp = 0.6f, sideSign = 1f)
        val full = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 1f, 1f))
        val mutedVocals = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(0f, 1f, 1f, 1f))
        val mutedBass = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 0f, 1f))

        val vocalMutedRms = rms(mutedVocals, startSample = 4_000, endSample = 15_000)
        val bassMutedRms = rms(mutedBass, startSample = 4_000, endSample = 15_000)
        val fullRms = rms(full, startSample = 4_000, endSample = 15_000)

        assertTrue("Expected muted vocals RMS ($vocalMutedRms) << full RMS ($fullRms)", vocalMutedRms < fullRms * 0.15f)
        assertTrue("Expected muted bass RMS ($bassMutedRms) close to full RMS ($fullRms)", bassMutedRms > fullRms * 0.9f)
    }

    @Test
    fun drumsGainAttenuatesPercussiveTransients() {
        val frames = 6_000
        val pcm = FloatArray(frames * 2)
        for (hit in listOf(3_000, 4_200, 5_400)) {
            for (k in 0 until 80) {
                val env = (1f - k / 80f)
                val v = 0.8f * env * if (k % 2 == 0) 1f else -1f
                pcm[(hit + k) * 2] = v
                pcm[(hit + k) * 2 + 1] = -v
            }
        }
        val full = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 1f, 1f))
        val mutedDrums = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 0f, 1f, 1f))
        val mutedOther = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 1f, 0f))

        val fullPeak = peakWindow(full, 3_000, 3_080)
        val drumMutedPeak = peakWindow(mutedDrums, 3_000, 3_080)
        val otherMutedPeak = peakWindow(mutedOther, 3_000, 3_080)

        assertTrue("Expected muted drums peak ($drumMutedPeak) < full peak ($fullPeak)", drumMutedPeak < fullPeak * 0.5f)
        assertTrue("Expected muted other peak ($otherMutedPeak) to retain transient energy", otherMutedPeak > fullPeak * 0.5f)
    }

    @Test
    fun otherGainAttenuatesWideStereoHarmonicResidual() {
        val frames = 16_000
        val pcm = stereoSine(frames, freqHz = 3_500.0, amp = 0.5f, sideSign = -1f)
        val full = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 1f, 1f))
        val mutedOther = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(1f, 1f, 1f, 0f))
        val mutedVocals = FourStemDspSeparator.separate(pcm, sampleRate, StemMixLevels(0f, 1f, 1f, 1f))

        val otherMutedRms = rms(mutedOther, startSample = 22_000, endSample = 30_000)
        val vocalMutedRms = rms(mutedVocals, startSample = 22_000, endSample = 30_000)
        val fullRms = rms(full, startSample = 22_000, endSample = 30_000)

        assertTrue("Expected muted other RMS ($otherMutedRms) << full RMS ($fullRms)", otherMutedRms < fullRms * 0.1f)
        assertTrue("Expected muted vocals RMS ($vocalMutedRms) close to full RMS ($fullRms)", vocalMutedRms > fullRms * 0.95f)
    }

    @Test
    fun emptyAndBoostedInputsAreSafeAndClamped() {
        val empty = FourStemDspSeparator.separate(FloatArray(0), sampleRate, StemMixLevels())
        assertEquals(0, empty.size)

        val loud = stereoSine(256, freqHz = 440.0, amp = 0.95f, sideSign = 1f)
        val boosted = FourStemDspSeparator.separate(loud, sampleRate, StemMixLevels(2f, 2f, 2f, 2f))
        for (sample in boosted) {
            assertTrue("Sample out of [-1, 1]: $sample", sample in -1f..1f)
        }
    }

    private fun stereoSine(frames: Int, freqHz: Double, amp: Float, sideSign: Float): FloatArray {
        val pcm = FloatArray(frames * 2)
        for (i in 0 until frames) {
            val s = amp * sin(2 * PI * freqHz * i.toDouble() / sampleRate).toFloat()
            pcm[i * 2] = s
            pcm[i * 2 + 1] = s * sideSign
        }
        return pcm
    }

    private fun rms(pcm: FloatArray, startSample: Int, endSample: Int = pcm.size): Float {
        var sum = 0.0
        var count = 0
        val safeEnd = endSample.coerceAtMost(pcm.size)
        for (i in startSample until safeEnd) {
            sum += pcm[i] * pcm[i]
            count++
        }
        return sqrt(sum / count.coerceAtLeast(1)).toFloat()
    }

    private fun peakWindow(pcm: FloatArray, startFrame: Int, endFrame: Int): Float {
        var peak = 0f
        for (i in startFrame * 2 until (endFrame * 2).coerceAtMost(pcm.size)) {
            peak = maxOf(peak, abs(pcm[i]))
        }
        return peak
    }
}
