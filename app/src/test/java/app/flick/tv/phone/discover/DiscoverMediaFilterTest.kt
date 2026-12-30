// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import de.faserf.common.JellyfinRecItem
import de.faserf.videohub.VideoHubItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DiscoverMediaFilterTest {
    private val sampleVideos = listOf(
        VideoHubItem(id = "v1", videoId = "v1", title = "Tech Review", channelName = "Channel A"),
        VideoHubItem(id = "v2", videoId = "v2", title = "Podcast", channelName = "Channel B"),
    )

    private val sampleRecs = listOf(
        JellyfinRecItem(
            id = "jf_anime",
            title = "Angel Next Door",
            subtitle = "Anime",
            mediaType = "Series",
            genres = listOf("Anime"),
            isAnime = true,
            imdb = "7.8",
            hasNewEpisodesWithin30d = true,
            newRegularEpisodeCount = 2,
        ),
        JellyfinRecItem(
            id = "jf_movie",
            title = "Wildwood",
            subtitle = "Movie",
            mediaType = "Movie",
            genres = listOf("Animation"),
            imdb = "8.2",
        ),
        JellyfinRecItem(
            id = "jf_series",
            title = "Dark Matter",
            subtitle = "Series",
            mediaType = "Series",
            genres = listOf("Sci-Fi"),
            imdb = "7.6",
        ),
    )

    @Test
    fun nonAllPresetsHideVideoItems() {
        val (animeVids, animeRecs) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "anime")
        assertTrue(animeVids.isEmpty())
        assertEquals(listOf("jf_anime"), animeRecs.map { it.id })

        val (movieVids, movieRecs) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "movie_night")
        assertTrue(movieVids.isEmpty())
        assertEquals(listOf("jf_movie"), movieRecs.map { it.id })

        val (seriesVids, seriesRecs) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "binge_series")
        assertTrue(seriesVids.isEmpty())
        assertEquals(setOf("jf_anime", "jf_series"), seriesRecs.map { it.id }.toSet())

        val (newVids, newRecs) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "catch_up_new")
        assertTrue(newVids.isEmpty())
        assertEquals(listOf("jf_anime"), newRecs.map { it.id })
    }

    @Test
    fun legacyQuickAnimeAliasIsNormalizedAndHidesVideos() {
        val (vids, recs) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "quick_anime")
        assertTrue(vids.isEmpty())
        assertEquals(listOf("jf_anime"), recs.map { it.id })
    }

    @Test
    fun videosPresetReturnsOnlyVideoItems() {
        val (vids, recs) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, WATCH_FILTER_VIDEOS)
        assertEquals(listOf("v1", "v2"), vids.map { it.id })
        assertTrue(recs.isEmpty())
    }

    @Test
    fun allPresetCombinesVideosAndRecs() {
        val (vids, recs) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "all")
        assertEquals(listOf("v1", "v2"), vids.map { it.id })
        assertEquals(3, recs.size)
    }

    @Test
    fun surprisePresetHidesVideosAndRotatesWithSeed() {
        val (vids0, recs0) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "surprise", surpriseSeed = 0)
        val (vids1, recs1) = resolveWatchAndContinueItems(sampleVideos, sampleRecs, "surprise", surpriseSeed = 1)
        assertTrue(vids0.isEmpty() && vids1.isEmpty())
        assertEquals(1, recs0.size)
        assertEquals(1, recs1.size)
        assertNotEquals(recs0.single().id, recs1.single().id)
    }
}
