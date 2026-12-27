// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub

import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.RecapStoryAggregator
import de.faserf.mediahub.controller.RecapStoryKind
import de.faserf.mediahub.service.FaserfCarBrowseModel
import de.faserf.mediahub.service.OfflineDownloadPolicy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Wave6BDeferredFeaturesTest {
    @Test
    fun carBrowseModelPrioritizesNowPlayingDeduplicatesAndCapsRows() {
        val current = PlaybackTrack(id = "t1", title = "Nightcall", artist = "Kavinsky")
        val queue = (1..5).map { PlaybackTrack(id = "t$it", title = "Track $it", artist = "Artist $it") }
        val lib = (4..9).map { PlaybackTrack(id = "t$it", title = "Lib $it", artist = "LibArtist $it") }

        val rows = FaserfCarBrowseModel.buildRows(
            currentTrack = current,
            isPlaying = true,
            queue = queue,
            libraryTracks = lib,
        )

        assertEquals(FaserfCarBrowseModel.MAX_ROWS, rows.size)
        assertTrue(rows.first().isNowPlaying)
        assertEquals("now:t1", rows.first().id)
        assertTrue(rows.first().subtitle.startsWith("Playing"))
        assertEquals(rows.size, rows.map { it.title }.distinct().size)
    }

    @Test
    fun carBrowseModelHandlesEmptyState() {
        val rows = FaserfCarBrowseModel.buildRows(
            currentTrack = null,
            isPlaying = false,
            queue = emptyList(),
            libraryTracks = emptyList(),
        )
        assertTrue(rows.isEmpty())
    }

    @Test
    fun offlineDownloadPolicySanitizesIdsAndValidatesUrls() {
        assertEquals("spotify_track_123", OfflineDownloadPolicy.sanitizeDownloadId("spotify:track/123"))
        assertEquals("track_unknown", OfflineDownloadPolicy.sanitizeDownloadId("   ///  "))
        assertTrue(OfflineDownloadPolicy.isSupportedStreamUrl("https://example.org/song.mp3"))
        assertTrue(OfflineDownloadPolicy.isSupportedStreamUrl("http://localhost:8090/stream/1"))
        assertFalse(OfflineDownloadPolicy.isSupportedStreamUrl("file:///etc/passwd"))
        assertFalse(OfflineDownloadPolicy.isSupportedStreamUrl("ftp://example.org/a.mp3"))

        assertNull(OfflineDownloadPolicy.buildSpec("t1", "javascript:alert(1)", "Bad"))
        val spec = OfflineDownloadPolicy.buildSpec("trk:1", "https://example.org/1.flac", "  ", "Artist")
        assertNotNull(spec)
        assertEquals("trk_1", spec!!.downloadId)
        assertEquals("Unknown Track", spec.title)
        assertEquals("Artist", spec.artist)
    }

    @Test
    fun recapStoryAggregatorBuildsAllCardsAndHandlesEmptyQueue() {
        val emptyState = NativePlayerUiState()
        val emptyStories = RecapStoryAggregator.buildStories(emptyState)
        assertEquals(4, emptyStories.size)
        assertFalse(emptyStories.any { it.kind == RecapStoryKind.QUEUE })

        val populated = NativePlayerUiState(
            track = PlaybackTrack(id = "t1", title = "Intro", artist = "Daft Punk"),
            replaySummary = "42 hours played this month.",
            likedTrackIds = setOf("t1", "t2", "t3"),
            queue = listOf(
                PlaybackTrack(id = "t1", title = "Intro", artist = "Daft Punk"),
                PlaybackTrack(id = "t2", title = "One More Time", artist = "Daft Punk"),
                PlaybackTrack(id = "t3", title = "Sunset", artist = "The Midnight"),
            ),
            libraryTracks = listOf(PlaybackTrack(id = "t1", title = "Intro")),
            queueHistoryCount = 5,
            codecBadge = "FLAC 24-bit",
        )
        val stories = RecapStoryAggregator.buildStories(populated)
        assertEquals(5, stories.size)
        val summary = stories.first { it.kind == RecapStoryKind.SUMMARY }
        assertEquals("42 hours played this month.", summary.body)
        assertEquals("5", summary.metricValue)
        val queueCard = stories.first { it.kind == RecapStoryKind.QUEUE }
        assertTrue(queueCard.body.contains("Daft Punk"))
        val audioCard = stories.first { it.kind == RecapStoryKind.AUDIO_LAB }
        assertEquals("FLAC 24-bit", audioCard.metricValue)
    }
}
