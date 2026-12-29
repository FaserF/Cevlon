// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaEpisodePreloaderTest {
    @Test
    fun `triggers preload at 45s remaining without showing overlay`() {
        val state = CinemaEpisodePreloader.compute(
            positionMs = 60_000L,
            durationMs = 100_000L,
            hasNext = true,
        )
        assertTrue(state.shouldPreload)
        assertFalse(state.shouldShowUpNext)
        assertEquals(40_000L, state.remainingMs)
    }

    @Test
    fun `shows up next overlay during credits with countdown`() {
        val state = CinemaEpisodePreloader.compute(
            positionMs = 75_000L,
            durationMs = 95_000L,
            hasNext = true,
            creditsStartMs = 72_000L,
            countdownWindowMs = 10_000L,
        )
        assertTrue(state.shouldPreload)
        assertTrue(state.shouldShowUpNext)
        assertEquals(7, state.countdownSec)
        assertEquals(0.3f, state.countdownProgress, 0.02f)
    }

    @Test
    fun `dismissing up next keeps preload active and hides overlay`() {
        val state = CinemaEpisodePreloader.compute(
            positionMs = 80_000L,
            durationMs = 95_000L,
            hasNext = true,
            creditsStartMs = 72_000L,
            dismissed = true,
        )
        assertTrue(state.shouldPreload)
        assertFalse(state.shouldShowUpNext)
    }
}
