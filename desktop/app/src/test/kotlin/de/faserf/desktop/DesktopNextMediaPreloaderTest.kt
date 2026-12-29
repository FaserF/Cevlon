// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.state.DesktopNextMediaPreloader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopNextMediaPreloaderTest {
    @Test
    fun triggersPreloadWithin45Seconds() {
        val st = DesktopNextMediaPreloader.compute(positionSec = 55.0, durationSec = 95.0, hasNext = true)
        assertTrue(st.shouldPreload)
        assertFalse(st.shouldShowUpNext)
        assertEquals(40.0, st.remainingSec, 0.01)
    }

    @Test
    fun showsUpNextAndCountdownAtCredits() {
        val st = DesktopNextMediaPreloader.compute(positionSec = 75.0, durationSec = 95.0, hasNext = true, creditsStartSec = 72.0)
        assertTrue(st.shouldPreload)
        assertTrue(st.shouldShowUpNext)
        assertEquals(7, st.countdownSec)
        assertEquals(0.3f, st.countdownProgress, 0.02f)
    }

    @Test
    fun hidesOverlayWhenCreditsWatched() {
        val st = DesktopNextMediaPreloader.compute(positionSec = 78.0, durationSec = 95.0, hasNext = true, creditsStartSec = 72.0, dismissed = true)
        assertTrue(st.shouldPreload)
        assertFalse(st.shouldShowUpNext)
    }
}
