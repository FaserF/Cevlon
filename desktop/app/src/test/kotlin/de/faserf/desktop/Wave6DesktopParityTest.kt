// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.audio.DesktopAudioLabConfig
import de.faserf.desktop.audio.MpvAudioLabBuilder
import de.faserf.desktop.linux.PipeWirePassthrough
import de.faserf.desktop.ui.ClickArbiter
import de.faserf.desktop.ui.VideoTransformState
import de.faserf.desktop.ui.mapSponsorSegmentsToBar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave6DesktopParityTest {

    @Test
    fun clickArbiterSeparatesSingleAndDoubleClicksWithoutFlicker() {
        val arbiter = ClickArbiter(doubleClickWindowMs = 260L)
        assertFalse(arbiter.registerClick(1_000L))
        assertTrue(arbiter.isStillPending(1_000L))
        // Second click within 260ms confirms double click and cancels pending single click
        assertTrue(arbiter.registerClick(1_180L))
        assertFalse(arbiter.consumePending(1_000L))

        // Isolated click remains consumable after window
        assertFalse(arbiter.registerClick(2_000L))
        assertTrue(arbiter.consumePending(2_000L))
        assertFalse(arbiter.consumePending(2_000L))
    }

    @Test
    fun videoTransformCyclesZoomRotationAndFlip() {
        val t0 = VideoTransformState()
        val t1 = t0.nextZoom().rotateNext().toggleFlip()
        assertEquals(1.25f, t1.zoom, 0.001f)
        assertEquals(90, t1.rotationDeg)
        assertTrue(t1.flipHorizontal)
        val props = t1.toMpvProperties()
        assertEquals("90", props["video-rotate"])
        assertNull(props["vf"])
        assertEquals(listOf("vf", "add", "@cevlon_hflip:hflip"), t1.hflipCommand())

        val wrapped = VideoTransformState(zoom = 2.0f, rotationDeg = 270, flipHorizontal = true)
            .nextZoom().rotateNext().toggleFlip()
        assertEquals(1.0f, wrapped.zoom, 0.001f)
        assertEquals(0, wrapped.rotationDeg)
        assertFalse(wrapped.flipHorizontal)
    }

    @Test
    fun sponsorSegmentBarMappingClampsAndFiltersInvalidRanges() {
        val mapped = mapSponsorSegmentsToBar(
            listOf(
                Triple(10.0, 20.0, "sponsor"),
                Triple(50.0, 40.0, "invalid"),
                Triple(90.0, 120.0, "outro"),
            ),
            durationSec = 100.0,
        )
        assertEquals(2, mapped.size)
        assertEquals(0.1f, mapped[0].startRatio, 0.001f)
        assertEquals(0.2f, mapped[0].endRatio, 0.001f)
        assertEquals(0.9f, mapped[1].startRatio, 0.001f)
        assertEquals(1.0f, mapped[1].endRatio, 0.001f)
    }

    @Test
    fun pipeWireCodecProbeParsesKnownAudioCodecs() {
        val sample = """
            [
              {
                "info": {
                  "props": { "media.class": "Audio/Sink" },
                  "params": {
                    "Props": [
                      { "iec958Codecs": ["ac3", "eac3", "dtshd"] }
                    ]
                  }
                }
              }
            ]
        """.trimIndent()
        val codecs = PipeWirePassthrough.parseCodecsFromPwDump(sample)
        assertEquals(listOf("ac3", "eac3", "dts-hd"), codecs)

        // Ensure iec958Codecs on a subsequent non-sink object does NOT bleed into an earlier Audio/Sink.
        val multiObject = """
            [
              { "info": { "props": { "media.class": "Audio/Sink" }, "params": { "Props": [ { "iec958Codecs": ["ac3"] } ] } } },
              { "info": { "props": { "media.class": "Stream/Output/Audio" }, "params": { "Props": [ { "iec958Codecs": ["truehd", "dts"] } ] } } }
            ]
        """.trimIndent()
        assertEquals(listOf("ac3"), PipeWirePassthrough.parseCodecsFromPwDump(multiObject))
    }

    @Test
    fun mpvAudioLabBuilderEmitsBassPreservingKaraokeAndReverb() {
        val cfg = DesktopAudioLabConfig(vocalSuppress = true, reverbWet = 1.0f)
        val filter = MpvAudioLabBuilder.buildLavfiFilter(cfg)
        assertTrue("Expected 180 Hz crossover or karaoke split in $filter", filter.contains("asplit") && filter.contains("180"))
        val match = Regex("""aecho=[\d.]+:([\d.]+):[^:]+:([\d.]+)\|([\d.]+)\|([\d.]+)""").find(filter)
        assertTrue("Expected normalized aecho reverb in $filter", match != null)
        val outGain = match!!.groupValues[1].toFloat()
        val decaySum = match.groupValues[2].toFloat() + match.groupValues[3].toFloat() + match.groupValues[4].toFloat()
        assertTrue("Expected outGain*(1+decaySum) <= 1.05, got ${outGain * (1f + decaySum)}", outGain * (1f + decaySum) <= 1.05f)
    }
}
