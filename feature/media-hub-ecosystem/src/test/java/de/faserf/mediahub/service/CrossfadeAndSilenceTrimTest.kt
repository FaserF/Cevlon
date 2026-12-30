// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CrossfadeAndSilenceTrimTest {
    @Test
    fun equalPowerPreservesConstantPowerAtMidpoint() {
        val (outG, inG) = CrossfadeCurve.EQUAL_POWER.gains(0.5f)
        val power = outG * outG + inG * inG
        assertEquals(1.0f, power, 0.001f)
        val (sOut, sIn) = CrossfadeCurve.S_CURVE.gains(0.5f)
        assertEquals(0.5f, sOut, 0.001f)
        assertEquals(0.5f, sIn, 0.001f)
        assertEquals(1f to 0f, CrossfadeCurve.LINEAR.gains(0f))
        assertEquals(0.5f, CrossfadeCurve.LINEAR.gains(0.5f).first, 0.001f)
        assertEquals(0.5f, CrossfadeCurve.LINEAR.gains(0.5f).second, 0.001f)
        assertEquals(0f to 1f, CrossfadeCurve.EXPONENTIAL_DIP.gains(1f))
        assertEquals(0.25f, CrossfadeCurve.EXPONENTIAL_DIP.gains(0.5f).first, 0.001f)
        assertEquals(0.25f, CrossfadeCurve.EXPONENTIAL_DIP.gains(0.5f).second, 0.001f)
    }

    @Test
    fun podcastSilenceDetectorTriggersOnlyAfterMinDuration() {
        val det = PodcastSilenceDetector(thresholdDbfs = -42f, minSilenceMs = 600L)
        assertFalse(det.feedFrame(-50f, 300L))
        assertTrue(det.feedFrame(-48f, 350L))
        // Loud speech resets accumulator
        assertFalse(det.feedFrame(-20f, 100L))
        assertFalse(det.feedFrame(-55f, 300L))
    }
}
