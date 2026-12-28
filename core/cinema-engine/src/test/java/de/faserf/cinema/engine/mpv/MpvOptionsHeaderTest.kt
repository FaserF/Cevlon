// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MpvOptionsHeaderTest {
    @Test
    fun formatHeadersFramesCommaBearingAuthorizationHeader() {
        val auth = """MediaBrowser Client="SmartHome Cinema", Device="TV", DeviceId="d1", Version="1.0", Token="abc""""
        val formatted = MpvOptions.formatHeaders(linkedMapOf("Authorization" to auth, "X-Emby-Token" to "abc"))
        val expectedRaw = "Authorization: $auth"
        val expectedLen = expectedRaw.toByteArray(Charsets.UTF_8).size
        assertTrue(formatted.startsWith("%$expectedLen%$expectedRaw"))
        assertTrue(formatted.endsWith(",X-Emby-Token: abc"))
    }

    @Test
    fun headerEntriesReturnsUnmergedLinesForChangeListAppend() {
        val auth = """MediaBrowser Client="Cevlon", DeviceId="tv1", Token="xyz""""
        val entries = MpvOptions.headerEntries(linkedMapOf("Authorization" to auth, "X-Emby-Token" to "xyz", " " to "skip"))
        assertEquals(2, entries.size)
        assertEquals("Authorization: $auth", entries[0])
        assertEquals("X-Emby-Token: xyz", entries[1])
    }
}
