// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import de.faserf.cinemaproto.api.TrickplayManifest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CinemaWave9FParityTest {
    @Test
    fun `shortcut map resolves defaults, detects conflicts on rebind, and round-trips`() {
        val def = CinemaShortcutMap()
        assertEquals(CinemaShortcutAction.PLAY_PAUSE, def.actionForKeyCode(CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(CinemaShortcutAction.TOGGLE_STATS, def.actionForKeyCode(CinemaShortcutMap.KEYCODE_INFO))

        val (rebound, conflict) = def.rebind(CinemaShortcutAction.TOGGLE_STATS, CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE)
        assertEquals(CinemaShortcutAction.PLAY_PAUSE, conflict)
        assertNull(rebound.keyCodeFor(CinemaShortcutAction.PLAY_PAUSE))
        assertEquals(CinemaShortcutAction.TOGGLE_STATS, rebound.actionForKeyCode(CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE))

        val raw = rebound.serialize()
        val restored = CinemaShortcutMap.deserialize(raw)
        assertEquals(CinemaShortcutAction.TOGGLE_STATS, restored.actionForKeyCode(CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE))

        val reset = restored.resetDefaults()
        assertEquals(CinemaShortcutAction.PLAY_PAUSE, reset.actionForKeyCode(CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE))
        assertEquals(def.bindings, CinemaShortcutMap.deserialize("INVALID").bindings)
    }

    @Test
    fun `chapter thumbnails return null when manifest missing and crops when present`() {
        assertEquals(emptyList<TrickplayTileCrop?>(), CinemaChapterThumbnails.computeChapterCrops(emptyList(), "https://ex", null))
        assertEquals(listOf(null, null), CinemaChapterThumbnails.computeChapterCrops(listOf(0L, 60_000L), "https://ex", null))

        val manifest = TrickplayManifest(
            itemId = "item1",
            mediaSourceId = "src-1",
            width = 320,
            height = 180,
            tileWidth = 10,
            tileHeight = 10,
            thumbnailCount = 200,
            intervalMs = 10_000,
            bandwidth = null,
        )
        val crops = CinemaChapterThumbnails.computeChapterCrops(listOf(0L, 60_000L), "https://ex.local", manifest)
        assertEquals(2, crops.size)
        assertNotNull(crops[0])
        assertNotNull(crops[1])
        assertEquals(0, crops[0]!!.col)
        assertEquals(6, crops[1]!!.col)
        assertNull(CinemaChapterThumbnails.computeChapterCrops(listOf(0L), "", manifest)[0])
    }
}
