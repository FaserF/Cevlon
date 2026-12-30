// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoWave8ParityTest {
    @Test
    fun finishEtaAndDelayClampingBehaveCorrectly() {
        val eta1x = VideoPlayerP2Helpers.formatFinishEta(0L, 60 * 60_000L, 1.0f)
        val eta2x = VideoPlayerP2Helpers.formatFinishEta(0L, 60 * 60_000L, 2.0f)
        assertTrue(eta1x.matches(Regex("\\d{2}:\\d{2}")))
        assertTrue(eta2x.matches(Regex("\\d{2}:\\d{2}")))
        assertEquals(0.75f, VideoPlayerP2Helpers.clampOledDimAlpha(1.2f), 0.001f)
        assertEquals(0f, VideoPlayerP2Helpers.clampOledDimAlpha(-0.1f), 0.001f)
        assertEquals(500L, VideoPlayerP2Helpers.clampAudioDelayMs(900L))
        assertEquals(-500L, VideoPlayerP2Helpers.clampAudioDelayMs(-900L))
        assertEquals(5_000L, VideoPlayerP2Helpers.clampAfrPauseDelayMs(9_000L))
        assertEquals(0L, VideoPlayerP2Helpers.clampAfrPauseDelayMs(-10L))
    }
}
