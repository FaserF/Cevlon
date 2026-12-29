// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import de.faserf.common.JellyfinRecItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class JellyfinFilterAndFocusTest {
    private val rows = listOf("your_apps", "continue_watching", "jellyfin_recs", "seerr_trending")

    @Test
    fun `dpad up and down navigate cleanly through jellyfin filter chips`() {
        val last = mutableMapOf<String, String>()
        val downFromContinue = resolveDownwardRowFocusTarget("continue_watching", rows, last) { "start:$it" }
        assertEquals(JELLYFIN_CHIPS_ROW_KEY, downFromContinue?.rowKey)
        assertEquals(JELLYFIN_FIRST_CHIP_KEY, downFromContinue?.focusKey)

        val downFromChips = resolveDownwardRowFocusTarget(JELLYFIN_CHIPS_ROW_KEY, rows, last) { "jfrec:first" }
        assertEquals("jellyfin_recs", downFromChips?.rowKey)
        assertEquals("jfrec:first", downFromChips?.focusKey)

        val upFromRecs = resolveUpwardRowFocusTarget("jellyfin_recs", rows, last) { "start:$it" }
        assertEquals(JELLYFIN_CHIPS_ROW_KEY, upFromRecs?.rowKey)
        assertEquals(JELLYFIN_FIRST_CHIP_KEY, upFromRecs?.focusKey)

        last[JELLYFIN_CHIPS_ROW_KEY] = "jfchip:quick_anime"
        val upFromRecsRemembersChip = resolveUpwardRowFocusTarget("jellyfin_recs", rows, last) { "start:$it" }
        assertEquals("jfchip:quick_anime", upFromRecsRemembersChip?.focusKey)

        val upFromChips = resolveUpwardRowFocusTarget(JELLYFIN_CHIPS_ROW_KEY, rows, last) { "start:$it" }
        assertEquals("continue_watching", upFromChips?.rowKey)
        assertEquals("start:continue_watching", upFromChips?.focusKey)

        assertEquals(rowLazyColumnIndex("jellyfin_recs", rows, 1), rowLazyColumnIndex(JELLYFIN_CHIPS_ROW_KEY, rows, 1))
        assertNull(resolveUpwardRowFocusTarget(JELLYFIN_CHIPS_ROW_KEY, listOf("jellyfin_recs"), emptyMap()) { null })
    }

    @Test
    fun `anime filter matches all anime including movies and long episodes without 20m cap`() {
        val sample = listOf(
            JellyfinRecItem("1", "Your Name", "Drama", mediaType = "Movie", genres = listOf("Anime", "Drama"), imdb = "8.4", episodeRuntimeMin = 106),
            JellyfinRecItem("2", "Attack on Titan", "Action", mediaType = "Series", isAnime = true, imdb = "9.0", episodeRuntimeMin = 24),
            JellyfinRecItem("3", "Long Anime OVA", "Sci-Fi", mediaType = "Series", isAnime = true, imdb = "7.8", episodeRuntimeMin = 50),
            JellyfinRecItem("4", "Dune", "Sci-Fi", mediaType = "Movie", genres = listOf("Sci-Fi"), imdb = "8.0"),
        )
        val anime = EveningQuickPresets.filterItems(sample, "quick_anime").map { it.id }
        assertEquals(listOf("1", "2", "3"), anime)
        assertEquals(anime, EveningQuickPresets.filterItems(sample, "anime").map { it.id })

        val movies = EveningQuickPresets.filterItems(sample, "movie_night").map { it.id }
        assertEquals(listOf("1", "4"), movies)

        val series = EveningQuickPresets.filterItems(sample, "binge_series").map { it.id }
        assertEquals(listOf("2", "3"), series)
    }

    @Test
    fun `visibleOptions hides empty categories while preserving All and active chip`() {
        val moviesOnly = listOf(
            JellyfinRecItem("1", "Dune", "Sci-Fi", mediaType = "Movie", imdb = "8.0"),
        )
        val ids = EveningQuickPresets.visibleOptions(moviesOnly, "all").map { it.id }
        assertTrue("all" in ids)
        assertTrue("movie_night" in ids)
        assertTrue("hidden_gems" in ids)
        assertTrue("anime" !in ids)
        assertTrue("quick_anime" !in ids)
        assertTrue("binge_series" !in ids)
        assertTrue("surprise" !in ids)

        val withSelectedEmpty = EveningQuickPresets.visibleOptions(moviesOnly, "quick_anime").map { it.id }
        assertTrue("anime" in withSelectedEmpty)
    }
}
