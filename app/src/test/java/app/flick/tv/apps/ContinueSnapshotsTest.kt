// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ContinueSnapshotsTest {
    @get:Rule
    val temp = TemporaryFolder()

    @Test
    fun continueItemsRoundTripPreservesFields() = runTest {
        val items = listOf(
            ContinueItem(
                id = 101L,
                packageName = "org.jellyfin.androidtv",
                title = "Andor",
                artwork = "https://example.invalid/art.jpg",
                intentUri = "faserf-app://cinema/item/101",
                progress = 0.42f,
                subtitle = "S1 · E4",
                remainingMinutes = 27,
                fallbackArtwork = "https://example.invalid/fb.jpg",
                posterArtwork = "https://example.invalid/poster.jpg",
                libraryName = "Series",
                sourceKind = "cinema",
                continuityMilestone = "MID",
                continuityBadge = "42%",
                continuityHint = "Resume",
            ),
        )
        val store = ContinueSnapshots.continueStore(temp.root)
        store.write(items)
        val restored = store.read(allowStale = true)?.value
        assertNotNull(restored)
        assertEquals(items, restored)
    }

    @Test
    fun previewChannelsRoundTripAndDropBlankEntries() = runTest {
        val channels = listOf(
            PreviewChannel(
                id = 7L,
                packageName = "com.netflix.ninja",
                displayName = "Trending Now",
                internalProviderId = "prov-7",
                items = listOf(
                    ContinueItem(
                        id = 1L,
                        packageName = "com.netflix.ninja",
                        title = "Dark",
                        artwork = null,
                        intentUri = "nflx://watch/1",
                    ),
                ),
            ),
        )
        val store = ContinueSnapshots.channelsStore(temp.root)
        store.write(channels)
        val restored = store.read(allowStale = true)?.value
        assertEquals(channels, restored)
        assertNull(ContinueSnapshots.decodeContinueList("{invalid"))
        assertNull(ContinueSnapshots.decodeChannelsList("{invalid"))
    }
}
