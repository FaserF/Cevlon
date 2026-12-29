// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.audio.DesktopAudioLabConfig
import de.faserf.desktop.audio.MpvAudioLabBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopRhythmAudioParityTest {
    @Test
    fun buildsReplayGainDrcSurroundAndSampleRateCapProps() {
        val cfg = DesktopAudioLabConfig(
            replayGainMode = "album",
            adaptiveDrcEnabled = true,
            surroundDownmix = true,
            sampleRateCapHz = 48_000,
        )
        val props = MpvAudioLabBuilder.buildMpvProperties(cfg)
        assertEquals("album", props["replaygain"])
        assertEquals("48000", props["audio-samplerate"])
        val af = props["af"].orEmpty()
        assertTrue(af.contains("acompressor"))
        assertTrue(af.contains("pan=stereo|c0=0.707*c0"))
    }
}
