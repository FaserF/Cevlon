// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub

import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.DiagnosticDigest
import de.faserf.mediahub.controller.HtmlText
import de.faserf.mediahub.controller.LibraryOrderEntry
import de.faserf.mediahub.controller.LibraryOrderStore
import de.faserf.mediahub.controller.LibrarySort
import de.faserf.mediahub.controller.LocalFolderExclusions
import de.faserf.mediahub.controller.MatcherCandidate
import de.faserf.mediahub.controller.PlayerClientRangePolicy
import de.faserf.mediahub.controller.PlaylistMerge
import de.faserf.mediahub.controller.PlaylistPortability
import de.faserf.mediahub.controller.TrackChanges
import de.faserf.mediahub.controller.WordBoundaryTrackMatcher
import de.faserf.mediahub.phone.computeEdgeAutoScrollDelta
import de.faserf.mediahub.phone.matchesFindInList
import de.faserf.mediahub.service.OfflineStoragePolicy
import de.faserf.mediahub.service.PodcastStreamValidation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MusicParityEnhancementsTest {
    @Test
    fun htmlTextDecodesEntitiesAndStripsTags() {
        assertEquals("Rock & Roll\nNext", HtmlText.stripHtml("<p>Rock &amp; Roll<br/>Next</p>"))
        assertEquals("café — &unknown;", HtmlText.decodeHtmlEntities("caf&#233; &mdash; &unknown;"))
    }

    @Test
    fun trackChangesChainStopsRunawaySkips() {
        val chain = TrackChanges.Chain(limit = 3, windowMs = 30_000L, shortMs = 10_000L)
        assertFalse(chain.record(1_000L, TrackChanges.Cause.OWN, 2_000L))
        assertFalse(chain.record(5_000L, TrackChanges.Cause.OWN, 3_000L))
        assertTrue(chain.record(9_000L, TrackChanges.Cause.OWN, 1_500L))
        assertFalse(chain.record(10_000L, TrackChanges.Cause.COMMAND, 1_000L))
        assertEquals("1:05:03", TrackChanges.formatClock(3_903_000L))
    }

    @Test
    fun diagnosticDigestRedactsAndDedupes() {
        val masked = DiagnosticDigest.mask("Authorization: Bearer abc.def.ghi email=a@b.org ip=192.0.2.10 ?token=secret123")
        assertFalse(masked.contains("abc.def.ghi"))
        assertFalse(masked.contains("a@b.org"))
        assertFalse(masked.contains("192.0.2.10"))
        assertFalse(masked.contains("secret123"))

        val digest = DiagnosticDigest.digestEntries("net", listOf("err A", "err A", "fontconfig cache", "err B"))
        assertTrue(digest.contains("err A (×2)"))
        assertFalse(digest.contains("fontconfig"))
    }

    @Test
    fun playlistPortabilityAndMergeWork() {
        val tracks = listOf(
            PlaybackTrack(id = "t1", uri = "https://ex/1.mp3", title = "One, \"Two\"", artist = "Alice, Bob", album = "Alb", durationMs = 123_000L),
        )
        val csv = PlaylistPortability.exportCsv(tracks)
        assertTrue(csv.startsWith("\uFEFF"))
        val parsed = PlaylistPortability.parseExportifyCsv(csv)
        assertEquals(1, parsed.size)
        assertEquals("One, \"Two\"", parsed[0].title)
        assertEquals(listOf("Alice", "Bob"), parsed[0].artists)

        val plan = PlaylistMerge.plan(listOf("a", "b"), listOf("b", "c", "d"))
        assertEquals(listOf("c", "d"), plan.fresh)
        assertEquals(1, plan.duplicateCount)
        assertTrue(plan.someDuplicate)
    }

    @Test
    fun wordBoundaryMatcherAndRangePolicy() {
        listOf("Alive", "Oliver", "Believe", "Discover", "Recover").forEach { word ->
            assertTrue(WordBoundaryTrackMatcher.detectVersionTags(word).isEmpty())
            val pick = WordBoundaryTrackMatcher.selectBest(
                word,
                "Artist",
                180.0,
                listOf(MatcherCandidate("1", word, "Artist", durationSec = 181.0)),
            )
            assertNotNull(pick)
        }
        assertEquals(PlayerClientRangePolicy.CHUNK_VR_BYTES, PlayerClientRangePolicy.maxChunkBytes("https://x?c=ANDROID_VR"))
        assertEquals(PlayerClientRangePolicy.CHUNK_DEFAULT_BYTES, PlayerClientRangePolicy.maxChunkBytes("https://x?c=WEB"))
        assertTrue(PlayerClientRangePolicy.shouldReResolveOnce(403, alreadyRetried = false))
        assertFalse(PlayerClientRangePolicy.shouldReResolveOnce(403, alreadyRetried = true))
    }

    @Test
    fun libraryOrderFindInListAndStoragePolicy() {
        val items = listOf(
            LibraryOrderEntry("1", "Zebra", "B"),
            LibraryOrderEntry("2", "África", "A"),
            LibraryOrderEntry("3", "Beta", "C"),
        )
        val ordered = LibraryOrderStore.arrange(
            items,
            idOf = { it.id },
            titleOf = { it.title },
            creatorOf = { it.creator },
            sort = LibrarySort.ALPHABETICAL,
            pinnedIds = setOf("1"),
        )
        assertEquals(listOf("1", "2", "3"), ordered.map { it.id })
        assertTrue(matchesFindInList("africa b", "África", "Band"))
        assertEquals(0L, OfflineStoragePolicy.clampBudgetBytes(0L))
        assertTrue(OfflineStoragePolicy.BUDGET_PRESETS_MB.contains(5120))
        assertTrue(LocalFolderExclusions.isDefaultHidden("WhatsApp Audio"))
        assertTrue(computeEdgeAutoScrollDelta(10f, 1000f) < 0f)
        assertTrue(computeEdgeAutoScrollDelta(990f, 1000f) > 0f)
    }

    @Test
    fun podcastValidationChecksMagicAndDrm() {
        assertTrue(PodcastStreamValidation.isClearAudioContentType("audio/mpeg"))
        assertFalse(PodcastStreamValidation.isClearAudioContentType("text/html"))
        assertTrue(PodcastStreamValidation.matchesAudioMagic("ID3\u0004\u0000\u0000".toByteArray()))
        assertTrue(PodcastStreamValidation.matchesAudioMagic("OggS\u0000\u0000".toByteArray()))
        assertTrue(PodcastStreamValidation.isDrmUrlOrType("https://cdn.example/widevine.mpd"))
    }
}
