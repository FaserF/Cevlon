// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaResumePolicyTest {
    @Test
    fun `skips prompt below 10s or near completion`() {
        assertFalse(CinemaResumePolicy.shouldPrompt(0L, 6_000_000L))
        assertFalse(CinemaResumePolicy.shouldPrompt(9_999L, 6_000_000L))
        assertTrue(CinemaResumePolicy.shouldPrompt(10_000L, 6_000_000L))
        assertTrue(CinemaResumePolicy.shouldPrompt(120_000L, 0L))
        assertFalse(CinemaResumePolicy.shouldPrompt(5_700_000L, 6_000_000L))
        assertFalse(CinemaResumePolicy.shouldPrompt(5_900_000L, 6_000_000L))
    }

    @Test
    fun `formats resume label cleanly`() {
        assertEquals("01:05", CinemaResumePolicy.formatResumeLabel(65_000L))
        assertEquals("00:00", CinemaResumePolicy.formatResumeLabel(-500L))
        assertEquals("1:02:03", CinemaResumePolicy.formatResumeLabel(3_723_000L))
    }
}
