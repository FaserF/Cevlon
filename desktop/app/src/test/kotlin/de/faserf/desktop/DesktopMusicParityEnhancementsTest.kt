// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.state.DesktopLibrarySort
import de.faserf.desktop.state.DesktopMiniBarTrack
import de.faserf.desktop.state.DesktopMusicParityEnhancements
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopMusicParityEnhancementsTest {
    @Test
    fun csvJsonM3uAndMergeRoundTrip() {
        val tracks = listOf(
            DesktopMiniBarTrack(id = "1", title = "One, \"Two\"", artist = "Alice, Bob", album = "Alb", streamUrl = "https://ex/1.mp3", durationSec = 120.0),
        )
        val csv = DesktopMusicParityEnhancements.exportCsv(tracks)
        assertTrue(csv.startsWith("\uFEFF"))
        val parsed = DesktopMusicParityEnhancements.parseCsv(csv)
        assertEquals(1, parsed.size)
        assertEquals("One, \"Two\"", parsed[0].title)
        assertEquals(listOf("Alice", "Bob"), parsed[0].artists)

        assertTrue(DesktopMusicParityEnhancements.exportM3u(tracks).contains("#EXTINF:120,Alice, Bob - One, \"Two\""))
        val (name, jsonTracks) = DesktopMusicParityEnhancements.parseJson(DesktopMusicParityEnhancements.exportJson("Mix", tracks))
        assertEquals("Mix", name)
        assertEquals("One, \"Two\"", jsonTracks[0].title)

        val plan = DesktopMusicParityEnhancements.planMerge(listOf("a", "b"), listOf("b", "c"))
        assertEquals(listOf("c"), plan.fresh)
        assertEquals(1, plan.duplicateCount)
        assertTrue(plan.someDuplicate)
    }

    @Test
    fun findInListPinSortDiagnosticsAndSkipGuard() {
        assertTrue(DesktopMusicParityEnhancements.matchesFindInList("cafe rock", "Café", "Hard Rock"))
        assertFalse(DesktopMusicParityEnhancements.matchesFindInList("cafe jazz", "Café", "Rock"))

        val ordered = DesktopMusicParityEnhancements.arrange(
            listOf(
                DesktopMiniBarTrack(id = "1", title = "Zebra", artist = "B"),
                DesktopMiniBarTrack(id = "2", title = "África", artist = "A"),
            ),
            sort = DesktopLibrarySort.ALPHABETICAL,
            pinnedIds = setOf("1"),
        )
        assertEquals(listOf("1", "2"), ordered.map { it.id })

        val masked = DesktopMusicParityEnhancements.maskDiagnostics("Bearer abc.xyz test@example.org 192.0.2.9 ?token=1234")
        assertFalse(masked.contains("abc.xyz"))
        assertFalse(masked.contains("test@example.org"))
        assertFalse(masked.contains("192.0.2.9"))
        assertFalse(masked.contains("1234"))

        val guard = DesktopMusicParityEnhancements.RunawaySkipGuard()
        assertFalse(guard.record(1000, false, true, 1000))
        assertFalse(guard.record(2000, false, true, 1000))
        assertTrue(guard.record(3000, false, true, 1000))
        assertFalse(guard.record(4000, true, false, 1000))
        assertEquals("Unlimited", DesktopMusicParityEnhancements.formatBytesLabel(0))
        assertEquals("5 GB", DesktopMusicParityEnhancements.formatBytesLabel(5120))
    }
}
