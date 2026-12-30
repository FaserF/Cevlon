// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.ui.DpadSelectHoldState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class CinemaTrackAndSyncHelperTest {
    @Test
    fun formatsTwoLineRichTrackLabelWithFlags() {
        val track = TrackInfo(
            id = 2L,
            type = "sub",
            language = "deu",
            title = "German SDH Forced",
            codec = "ass",
            isDefault = true,
            isForced = true,
            isExternal = false,
            selected = false,
        )
        val lbl = CinemaTrackAndSyncHelper.formatTrackLabel(track, Locale.ENGLISH)
        assertTrue(lbl.primary.contains("German", ignoreCase = true))
        assertTrue(lbl.secondary!!.contains("ASS"))
        assertTrue(lbl.secondary!!.contains("Forced"))
        assertTrue(lbl.secondary!!.contains("SDH"))
    }

    @Test
    fun clampsSyncOffsetAndComputesEndsAtTime() {
        assertEquals(10_000, CinemaTrackAndSyncHelper.clampOffsetMs(25_000))
        assertEquals(-10_000, CinemaTrackAndSyncHelper.clampOffsetMs(-99_000))
        assertEquals("+120ms", CinemaTrackAndSyncHelper.formatOffsetMs(120))
        assertEquals("-50ms", CinemaTrackAndSyncHelper.formatOffsetMs(-50))
        val endStr = CinemaTrackAndSyncHelper.formatEndsAtTime(nowEpochMs = 1_700_000_000_000L, positionMs = 0L, durationMs = 3_600_000L, speed = 1.0)
        assertTrue(endStr != null && endStr.matches(Regex("""\d{2}:\d{2}""")))
    }

    @Test
    fun dpadHoldStateSuppressesTrailingKeyUpAfterLongPress() {
        val hold = DpadSelectHoldState()
        assertTrue(hold.onKeyDown(true))
        assertTrue(hold.onHoldTimeout())
        assertFalse(hold.onKeyUp(true)) // suppressed so short-click never fires after hold

        assertTrue(hold.onKeyDown(true))
        assertTrue(hold.onKeyUp(true)) // normal short press
    }

    @Test
    fun formatTrackLabelDeduplicatesSdhAndLanguageCode() {
        val track = TrackInfo(
            id = 4L,
            type = "sub",
            language = "de-DE",
            title = "SDH · de-DE (SDH)",
            codec = "subrip",
            isDefault = false,
            isForced = false,
            isExternal = false,
            selected = false,
        )
        val formatted = CinemaTrackAndSyncHelper.formatTrackLabel(track, Locale.ENGLISH)
        assertEquals("German", formatted.primary)
        assertEquals("SUBRIP · SDH", formatted.secondary)
    }

    @Test
    fun formatTrackLabelDeduplicatesForcedSignsTag() {
        val track = TrackInfo(
            id = 5L,
            type = "sub",
            language = "de-DE",
            title = "Signs · de-DE (Forced)",
            codec = "ass",
            isDefault = false,
            isForced = true,
            isExternal = false,
            selected = false,
        )
        val formatted = CinemaTrackAndSyncHelper.formatTrackLabel(track, Locale.ENGLISH)
        assertEquals("German · Signs", formatted.primary)
        assertEquals("ASS · Forced", formatted.secondary)
    }

    @Test
    fun formatTrackLabelHandlesPlainLanguageWithoutRedundancy() {
        val track = TrackInfo(
            id = 1L,
            type = "audio",
            language = "de",
            title = "German",
            codec = "aac",
            isDefault = true,
            isForced = false,
            isExternal = false,
            selected = false,
        )
        val formatted = CinemaTrackAndSyncHelper.formatTrackLabel(track, Locale.ENGLISH)
        assertEquals("German", formatted.primary)
        assertEquals("AAC · Default", formatted.secondary)
    }
}
