// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import com.edde746.mpv.GpuVoPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvWave1GuardsTest {

    @Test
    fun passthroughExcludedWhenNormalizationOrStereoActive() {
        assertTrue(MpvTrackAndAudioOps.isPassthroughAllowed(requested = true, normalization = false, channels = AudioChannels.AUTO))
        assertFalse(MpvTrackAndAudioOps.isPassthroughAllowed(requested = true, normalization = true, channels = AudioChannels.AUTO))
        assertFalse(MpvTrackAndAudioOps.isPassthroughAllowed(requested = true, normalization = false, channels = AudioChannels.STEREO))
        assertFalse(MpvTrackAndAudioOps.isPassthroughAllowed(requested = false, normalization = false, channels = AudioChannels.AUTO))
    }

    @Test
    fun decodeStallFallsBackToSoftwareThenFails() {
        var now = 0.0
        val monitor = MpvDecodeStallMonitor(nowSeconds = { now })
        val hwState = EngineState(loadId = 1L, loaded = true, paused = false, buffering = false, eof = false, positionSeconds = 12.0, hwdec = "mediacodec")
        assertEquals(GpuVoPolicy.DecodeStall.NONE, monitor.evaluate(hwState, videoCacheSeconds = 5.0))
        now = 9.5
        assertEquals(GpuVoPolicy.DecodeStall.NONE, monitor.evaluate(hwState, videoCacheSeconds = 5.0))
        now = 10.5
        assertEquals(GpuVoPolicy.DecodeStall.SOFTWARE, monitor.evaluate(hwState, videoCacheSeconds = 5.0))
        monitor.markSoftwareFallbackUsed()
        now = 15.0
        assertEquals(GpuVoPolicy.DecodeStall.NONE, monitor.evaluate(hwState.copy(hwdec = "no"), videoCacheSeconds = 5.0))
        now = 21.0
        assertEquals(GpuVoPolicy.DecodeStall.FAIL, monitor.evaluate(hwState.copy(hwdec = "no"), videoCacheSeconds = 5.0))
    }

    @Test
    fun decodeStallResetsWhenPositionAdvancesOrCacheEmpty() {
        var now = 0.0
        val monitor = MpvDecodeStallMonitor(nowSeconds = { now })
        val base = EngineState(loadId = 2L, loaded = true, positionSeconds = 5.0, hwdec = "mediacodec")
        assertEquals(GpuVoPolicy.DecodeStall.NONE, monitor.evaluate(base, videoCacheSeconds = 4.0))
        now = 8.0
        assertEquals(GpuVoPolicy.DecodeStall.NONE, monitor.evaluate(base.copy(positionSeconds = 6.0), videoCacheSeconds = 4.0))
        now = 15.0
        assertEquals(GpuVoPolicy.DecodeStall.NONE, monitor.evaluate(base.copy(positionSeconds = 6.0), videoCacheSeconds = 4.0))
        now = 25.0
        assertEquals(GpuVoPolicy.DecodeStall.NONE, monitor.evaluate(base.copy(positionSeconds = 6.0), videoCacheSeconds = 0.2))
    }

    @Test
    fun androidEngineOptionsDefaultsAndBuilderPassthrough() {
        val opts = AndroidEngineOptions {
            audioPassthrough = true
            audioNormalization = false
            audioChannels = AudioChannels.AUTO
        }
        assertTrue(opts.audioPassthrough)
        assertFalse(opts.audioNormalization)
    }

    @Test
    fun buildAudioFilterGraphCombinesCenterBoostAndNormalization() {
        assertEquals("", MpvTrackAndAudioOps.buildAudioFilterGraph(normalization = false, centerChannelBoostDb = 0.0))
        val normOnly = MpvTrackAndAudioOps.buildAudioFilterGraph(normalization = true, centerChannelBoostDb = 0.0)
        assertTrue(normOnly.contains("dynaudnorm=f=150:g=15"))
        val boosted = MpvTrackAndAudioOps.buildAudioFilterGraph(normalization = true, centerChannelBoostDb = 6.0)
        assertTrue(boosted.contains("pan=stereo"))
        assertTrue(boosted.contains("dynaudnorm=f=150:g=15"))
    }
}
