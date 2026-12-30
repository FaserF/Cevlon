// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class Wave4AudioEngineParityTest {

    @Test
    fun pcmWidenerZeroPads16To24And32BitExact() {
        val sample: Short = 0x1234
        val b24 = PcmBitDepthWidenerAudioProcessor.widen16To24PackedLe(sample)
        assertEquals(0.toByte(), b24[0])
        assertEquals(0x34.toByte(), b24[1])
        assertEquals(0x12.toByte(), b24[2])
        assertEquals(0x12340000, PcmBitDepthWidenerAudioProcessor.widen16To32Int(sample))
    }

    @Test
    fun lookAheadPeakLimiterPreventsClipping() {
        val limiter = LookAheadPeakLimiter(sampleRateHz = 48_000, channels = 2, ceiling = 0.99f)
        val buf = FloatArray(4096) { i -> 2.0f * sin(2.0 * PI * 440.0 * (i / 2) / 48_000.0).toFloat() }
        limiter.processInPlace(buf, 2048)
        for (sample in buf) {
            assertTrue("Sample exceeded ceiling: $sample", abs(sample) <= 0.991f)
        }
    }

    @Test
    fun bassPreservingKaraokeRetainsSubBassAndSuppressesMidHigh() {
        val sr = 48_000
        val karaoke = KaraokeAndSpatialDsp.BassPreservingKaraoke(sr, bassCrossoverHz = 180f)
        val bass = FloatArray(4000) { i -> 0.5f * sin(2.0 * PI * 80.0 * (i / 2) / sr).toFloat() }
        karaoke.processStereoInPlace(bass, 2000, suppression = 1.0f)
        val bassTailRms = TrackEnvelopeAndBeatPlanner.rmsDbfs(bass.copyOfRange(2000, 4000))
        assertTrue("Expected 80 Hz bass preserved, got $bassTailRms dB", bassTailRms > -12f)

        karaoke.reset()
        val vocal = FloatArray(4000) { i -> 0.5f * sin(2.0 * PI * 1500.0 * (i / 2) / sr).toFloat() }
        karaoke.processStereoInPlace(vocal, 2000, suppression = 1.0f)
        val vocalTailRms = TrackEnvelopeAndBeatPlanner.rmsDbfs(vocal.copyOfRange(2000, 4000))
        assertTrue("Expected centered 1.5 kHz vocal attenuated, got $vocalTailRms dB", vocalTailRms < -24f)
    }

    @Test
    fun spectralVerifierDetectsLossyAndHiRes() {
        val verifier = AccumulatingSpectralVerifier(fftSize = 1024, minWindows = 4, gateDbfs = -45.0)
        verifier.reset(sampleRateHz = 44_100, bitDepth = 16)
        // Multi-tone mid-band signal (1 + 4 + 8 kHz) => empty above 19.6 kHz => LOSSY_SOURCE
        val midOnly = FloatArray(1024) { i ->
            val t = i / 44_100.0
            (0.25 * sin(2.0 * PI * 1000.0 * t) + 0.25 * sin(2.0 * PI * 4000.0 * t) + 0.25 * sin(2.0 * PI * 8000.0 * t)).toFloat()
        }
        var verdict = LosslessIntegrityVerdict.CHECKING
        repeat(5) { verdict = verifier.feedMonoWindow(midOnly, skipIntroCheck = true) }
        assertEquals(LosslessIntegrityVerdict.LOSSY_SOURCE, verdict)

        // 96 kHz / 24-bit with 4 kHz + 26 kHz ultrasonic content
        val hiRes = FloatArray(1024) { i ->
            val t = i / 96_000.0
            (0.35 * sin(2.0 * PI * 4000.0 * t) + 0.25 * sin(2.0 * PI * 26_000.0 * t)).toFloat()
        }
        verifier.reset(sampleRateHz = 96_000, bitDepth = 24)
        verifier.observeLowByteActivity(true)
        repeat(5) { verdict = verifier.feedMonoWindow(hiRes, skipIntroCheck = true) }
        assertEquals(LosslessIntegrityVerdict.HI_RES_VERIFIED, verdict)

        // Without calling observeLowByteActivity, 24-bit hi-res must NOT falsely report BIT_DEPTH_16_ONLY
        verifier.reset(sampleRateHz = 96_000, bitDepth = 24)
        repeat(5) { verdict = verifier.feedMonoWindow(hiRes, skipIntroCheck = true) }
        assertEquals(LosslessIntegrityVerdict.HI_RES_VERIFIED, verdict)

        verifier.reset(sampleRateHz = 96_000, bitDepth = 24)
        verifier.observeLowByteActivity(false)
        repeat(5) { verdict = verifier.feedMonoWindow(hiRes, skipIntroCheck = true) }
        assertEquals(LosslessIntegrityVerdict.BIT_DEPTH_16_ONLY, verdict)

        // 96 kHz / 16-bit with only 4 kHz => UPSAMPLED
        val lowBand96 = FloatArray(1024) { i ->
            (0.45 * sin(2.0 * PI * 4000.0 * i / 96_000.0)).toFloat()
        }
        verifier.reset(sampleRateHz = 96_000, bitDepth = 16)
        repeat(5) { verdict = verifier.feedMonoWindow(lowBand96, skipIntroCheck = true) }
        assertEquals(LosslessIntegrityVerdict.UPSAMPLED, verdict)
    }

    @Test
    fun automixBypassesConsecutiveAlbumAndPodcastAndMatchesTempo() {
        val a = TrackMixShape("1", estimatedBpm = 120f, albumId = "alb1", trackNumber = 1)
        val b = TrackMixShape("2", estimatedBpm = 124f, albumId = "alb1", trackNumber = 2)
        assertTrue(TrackEnvelopeAndBeatPlanner.planTransition(a, b, 6_000L).bypassCrossfade)

        val pod = TrackMixShape("p", isPodcast = true)
        assertTrue(TrackEnvelopeAndBeatPlanner.planTransition(a, pod, 6_000L).bypassCrossfade)

        val c = TrackMixShape("3", estimatedBpm = 124f, albumId = "alb2", trackNumber = 1)
        val plan = TrackEnvelopeAndBeatPlanner.planTransition(a, c, 6_000L)
        assertFalse(plan.bypassCrossfade)
        assertTrue(plan.incomingTempoRatio in 0.94f..1.06f)
    }

    @Test
    fun thermalBudgetAndOutputLagMatrices() {
        val extreme = MediaThermalAndPowerGuard.computeBudget(MediaPowerMode.EXTREME, 0, false, false)
        assertFalse(extreme.allowAnimations)
        assertEquals(0, extreme.maxPrefetchTracks)

        val hot = MediaThermalAndPowerGuard.computeBudget(MediaPowerMode.STANDARD, 3, false, false)
        assertFalse(hot.allowPrefetch)

        val normal = MediaThermalAndPowerGuard.computeBudget(MediaPowerMode.STANDARD, 0, false, false)
        assertTrue(normal.allowAnimations)
        assertEquals(3, normal.maxPrefetchTracks)

        assertEquals(200L, OutputLagEstimator.computeLagMs(isBluetoothA2dp = true))
        assertEquals(0L, OutputLagEstimator.computeLagMs(isBluetoothA2dp = false))
    }

    @Test
    fun beatVisualizerFftMapsToneToCorrectLogBand() {
        val n = 1024
        val sr = 48_000
        val real = DoubleArray(n) { i -> sin(2.0 * PI * 440.0 * i / sr) }
        val imag = DoubleArray(n)
        Radix2Fft.transformInPlace(real, imag)
        val bands = BeatVisualizerAudioProcessor.computeLogBands(real, imag, sr, 32)
        val maxBand = bands.indices.maxByOrNull { bands[it] } ?: -1
        assertTrue("Expected 440 Hz tone in low-mid band (8..18), got $maxBand", maxBand in 8..18)
    }

    @Test
    fun bpmAutocorrelationDetects100BpmWithoutShortLagBias() {
        // 20 Hz onset rate => 100 BPM = 12 frames per beat
        val onsets = FloatArray(160) { i -> if (i % 12 == 0) 1.0f else 0.0f }
        val bpm = TrackEnvelopeAndBeatPlanner.estimateBpmFromOnsets(onsets, frameRateHz = 20f)
        assertTrue("Expected ~100 BPM, got $bpm", bpm in 95f..105f)
    }

    @Test
    fun compactReverbAllpassTailWorksAt192kHz() {
        val rev = KaraokeAndSpatialDsp.CompactReverb(sampleRateHz = 192_000, rt60Sec = 1.2f)
        val buf = FloatArray(16_000)
        buf[0] = 0.8f; buf[1] = 0.8f
        rev.processStereoInPlace(buf, 8_000, wetMix = 0.5f)
        assertTrue("Expected reverberant tail energy", buf.drop(2000).any { abs(it) > 1e-4f })
    }

    @Test
    fun compactReverbRt60DecaysFasterForShorterDurationWithoutNan() {
        val sr = 48_000
        val frames = sr / 2
        val shortRev = KaraokeAndSpatialDsp.CompactReverb(sampleRateHz = sr, rt60Sec = 0.5f)
        val longRev = KaraokeAndSpatialDsp.CompactReverb(sampleRateHz = sr, rt60Sec = 2.0f)
        val shortBuf = FloatArray(frames * 2).apply { this[0] = 0.9f; this[1] = 0.9f }
        val longBuf = FloatArray(frames * 2).apply { this[0] = 0.9f; this[1] = 0.9f }
        shortRev.processStereoInPlace(shortBuf, frames, wetMix = 0.6f)
        longRev.processStereoInPlace(longBuf, frames, wetMix = 0.6f)
        assertTrue(shortBuf.all { it.isFinite() && abs(it) <= 1.0f })
        assertTrue(longBuf.all { it.isFinite() && abs(it) <= 1.0f })
        val tailStart = (frames / 2) * 2
        val shortEnergy = shortBuf.copyOfRange(tailStart, shortBuf.size).sumOf { (it * it).toDouble() }
        val longEnergy = longBuf.copyOfRange(tailStart, longBuf.size).sumOf { (it * it).toDouble() }
        assertTrue("Expected shorter RT60 tail ($shortEnergy) < longer RT60 tail ($longEnergy)", shortEnergy < longEnergy)
        val nanRev = KaraokeAndSpatialDsp.CompactReverb(sampleRateHz = sr, rt60Sec = Float.NaN)
        val refRev = KaraokeAndSpatialDsp.CompactReverb(sampleRateHz = sr, rt60Sec = 1.2f)
        val nanBuf = FloatArray(16_000).apply { this[0] = 0.8f; this[1] = 0.8f }
        val refBuf = FloatArray(16_000).apply { this[0] = 0.8f; this[1] = 0.8f }
        nanRev.processStereoInPlace(nanBuf, 8_000, wetMix = 0.5f)
        refRev.processStereoInPlace(refBuf, 8_000, wetMix = 0.5f)
        assertTrue(nanBuf.all { it.isFinite() })
        assertTrue("Expected NaN RT60 to emit reverberant tail energy", nanBuf.drop(2000).any { abs(it) > 1e-4f })
        for (i in nanBuf.indices) {
            assertEquals("Mismatch at $i", refBuf[i], nanBuf[i], 1e-5f)
        }
    }

    @Test
    fun exoPlayerDiagnosticsFormatsSnapshotRows() {
        val collector = ExoPlayerDiagnosticsCollector()
        collector.updateBufferAndOrigin(bufferAheadMs = 12_500L, origin = "Local Cache", verdict = LosslessIntegrityVerdict.LOSSLESS_VERIFIED)
        val rows = collector.snapshot.value.toDisplayRows().toMap()
        assertEquals("12.5 s", rows["Buffer Health"])
        assertEquals("Local Cache", rows["Source Origin"])
        assertTrue(rows["Integrity"].orEmpty().contains(LosslessIntegrityVerdict.LOSSLESS_VERIFIED.label))
    }
}
