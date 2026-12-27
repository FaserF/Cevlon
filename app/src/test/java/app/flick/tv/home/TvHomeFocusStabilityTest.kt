// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import de.faserf.cinema.state.UnifiedContinueEntry
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.videohub.VideoHubItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvHomeFocusStabilityTest {

    private fun cinemaEntry(id: String, title: String, serverId: String = "srv1") = UnifiedContinueEntry(
        id = id,
        serverId = serverId,
        title = title,
        subtitle = "S1E1",
        mediaType = "episode",
        positionMs = 60_000L,
        durationMs = 120_000L,
        imageUrl = "https://img.example/$id.jpg",
        progress = 0.5f,
    )

    @Test
    fun `stableContinueItemId preserves item identity when new items are prepended`() {
        val itemA = cinemaEntry("a", "Movie Alpha")
        val itemB = cinemaEntry("b", "Movie Beta")
        val firstPass = UnifiedContinueMerger.mergeForTv(
            cinemaEntries = listOf(itemA),
            videoHistory = emptyList(),
            recentTracks = emptyList(),
            tvWatchNext = emptyList(),
            ownPackage = "app.flick.tv",
        )
        val secondPass = UnifiedContinueMerger.mergeForTv(
            cinemaEntries = listOf(itemB, itemA),
            videoHistory = emptyList(),
            recentTracks = emptyList(),
            tvWatchNext = emptyList(),
            ownPackage = "app.flick.tv",
        )
        val alphaId1 = firstPass.first { it.title == "Movie Alpha" }.id
        val alphaId2 = secondPass.first { it.title == "Movie Alpha" }.id
        assertEquals("Prepending Movie Beta must not shift Movie Alpha focus key", alphaId1, alphaId2)
    }

    @Test
    fun `stableContinueItemId keeps video and music ids stable across reorders`() {
        val vid1 = VideoHubItem(id = "v1", videoId = "yt123", title = "Video One")
        val vid2 = VideoHubItem(id = "v2", videoId = "yt456", title = "Video Two")
        val track = PlaybackTrack(id = "t1", title = "Track One", artist = "Artist", source = "jellyfin")
        val merged1 = UnifiedContinueMerger.mergeForTv(emptyList(), listOf(vid1), listOf(track), emptyList(), "app.flick.tv")
        val merged2 = UnifiedContinueMerger.mergeForTv(emptyList(), listOf(vid2, vid1), listOf(track), emptyList(), "app.flick.tv")
        assertEquals(merged1.first { it.sourceKind == "video" }.id, merged2.first { it.title == "Video One" }.id)
        assertEquals(merged1.first { it.sourceKind == "music" }.id, merged2.first { it.sourceKind == "music" }.id)
    }

    @Test
    fun `TvHomeFocusState serializes activeRowKey transitions and ignores invisible rows`() {
        val state = TvHomeFocusState("your_apps")
        val visible = listOf("hero_carousel", "your_apps", "continue_watching")

        assertTrue(state.commitActiveRow("continue_watching", visible))
        assertEquals("continue_watching", state.activeRowKey)

        // Invisible or blank row candidates must not bounce focus back to row 0.
        assertFalse(state.commitActiveRow("hidden_row", visible))
        assertEquals("continue_watching", state.activeRowKey)
        assertFalse(state.commitActiveRow("", visible))
        assertEquals("continue_watching", state.activeRowKey)
    }

    @Test
    fun `TvHomeFocusState records userHasNavigated after initial focus`() {
        val state = TvHomeFocusState("your_apps")
        state.onItemFocused("your_apps", "app:one", 0, recordReturn = true)
        assertFalse(state.userHasNavigated)
        state.onItemFocused("continue_watching", "show:42", 0, recordReturn = true)
        assertTrue(state.userHasNavigated)
        assertEquals("continue_watching", state.activeRowKey)
        assertTrue(state.transitionCount() >= 2L)
    }

    @Test
    fun `shouldRunInitialAutoFocus blocks steals once active focus or user navigation exists`() {
        assertTrue(shouldRunInitialAutoFocus(initialHomeFocusPending = true, hasActiveHomeFocus = false, userHasNavigated = false, isLoading = false, hasAnyItems = true))
        assertFalse(shouldRunInitialAutoFocus(initialHomeFocusPending = false, hasActiveHomeFocus = false, userHasNavigated = false, isLoading = false, hasAnyItems = true))
        assertFalse(shouldRunInitialAutoFocus(initialHomeFocusPending = true, hasActiveHomeFocus = true, userHasNavigated = false, isLoading = false, hasAnyItems = true))
        assertFalse(shouldRunInitialAutoFocus(initialHomeFocusPending = true, hasActiveHomeFocus = false, userHasNavigated = true, isLoading = false, hasAnyItems = true))
        assertFalse(shouldRunInitialAutoFocus(initialHomeFocusPending = true, hasActiveHomeFocus = false, userHasNavigated = false, isLoading = true, hasAnyItems = false))
    }
}
