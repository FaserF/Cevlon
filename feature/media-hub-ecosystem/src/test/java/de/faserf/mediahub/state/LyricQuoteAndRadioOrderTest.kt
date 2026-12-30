// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.state

import org.junit.Assert.assertEquals
import org.junit.Test

class LyricQuoteAndRadioOrderTest {
    @Test
    fun quoteSelectionCapsAt4LinesAndFormatsAttribution() {
        val lines = listOf("L1", "L2", "L3", "L4", "L5", "L6")
        val picked = LyricQuoteAndRadioOrder.selectQuoteRange(lines, 1, 5)
        assertEquals(listOf("L2", "L3", "L4", "L5"), picked)
        assertEquals(
            "\"L2\nL3\"\n\n— Song — Artist",
            LyricQuoteAndRadioOrder.formatShareQuote(listOf("L2", "L3"), "Song", "Artist"),
        )
    }

    @Test
    fun moveFavoriteReordersSafelyAndIgnoresInvalidIndices() {
        val favs = listOf("r1", "r2", "r3", "r4")
        assertEquals(listOf("r2", "r3", "r1", "r4"), LyricQuoteAndRadioOrder.moveFavorite(favs, 0, 2))
        assertEquals(favs, LyricQuoteAndRadioOrder.moveFavorite(favs, -1, 2))
        assertEquals(favs, LyricQuoteAndRadioOrder.moveFavorite(favs, 1, 9))
    }
}
