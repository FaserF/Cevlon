// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TvPlayerHudDpadTest {

    @Test
    fun `hardware media keys always map regardless of osd visibility`() {
        for (visible in listOf(false, true)) {
            assertEquals(TvPlayerKeyAction.TOGGLE_PLAY_PAUSE, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, visible))
            assertEquals(TvPlayerKeyAction.PLAY, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_PLAY, visible))
            assertEquals(TvPlayerKeyAction.PAUSE, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_PAUSE, visible))
            assertEquals(TvPlayerKeyAction.STOP, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_STOP, visible))
            assertEquals(TvPlayerKeyAction.SEEK_BACKWARD, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_REWIND, visible))
            assertEquals(TvPlayerKeyAction.SEEK_FORWARD, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, visible))
            assertEquals(TvPlayerKeyAction.PREVIOUS_ITEM, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_PREVIOUS, visible))
            assertEquals(TvPlayerKeyAction.NEXT_ITEM, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MEDIA_NEXT, visible))
            assertEquals(TvPlayerKeyAction.TOGGLE_SIDE_DRAWER, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_MENU, visible))
            assertEquals(TvPlayerKeyAction.BACK, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_BACK, visible))
        }
    }

    @Test
    fun `dpad keys reveal osd or seek when hidden and defer to focus navigation when visible`() {
        assertEquals(TvPlayerKeyAction.SHOW_OSD, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_CENTER, osdVisible = false))
        assertEquals(TvPlayerKeyAction.SHOW_OSD, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_UP, osdVisible = false))
        assertEquals(TvPlayerKeyAction.SHOW_OSD, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_DOWN, osdVisible = false))
        assertEquals(TvPlayerKeyAction.SEEK_BACKWARD, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT, osdVisible = false))
        assertEquals(TvPlayerKeyAction.SEEK_FORWARD, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT, osdVisible = false))

        assertEquals(TvPlayerKeyAction.NONE, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_CENTER, osdVisible = true))
        assertEquals(TvPlayerKeyAction.NONE, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_UP, osdVisible = true))
        assertEquals(TvPlayerKeyAction.NONE, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_DOWN, osdVisible = true))
        assertEquals(TvPlayerKeyAction.NONE, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_LEFT, osdVisible = true))
        assertEquals(TvPlayerKeyAction.NONE, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_DPAD_RIGHT, osdVisible = true))
    }

    @Test
    fun `channel keys switch live channels or skip items in vod mode`() {
        assertEquals(TvPlayerKeyAction.CHANNEL_UP, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_CHANNEL_UP, false, isLive = true))
        assertEquals(TvPlayerKeyAction.CHANNEL_DOWN, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_CHANNEL_DOWN, false, isLive = true))
        assertEquals(TvPlayerKeyAction.NEXT_ITEM, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_CHANNEL_UP, false, isLive = false))
        assertEquals(TvPlayerKeyAction.PREVIOUS_ITEM, mapTvPlayerKeyEvent(KeyEvent.KEYCODE_CHANNEL_DOWN, false, isLive = false))
    }

    @Test
    fun `10-foot tv hud tokens satisfy legibility and focus target invariants`() {
        assertTrue(TvPlayerHudTokens.TITLE_SP in 32f..36f)
        assertTrue(TvPlayerHudTokens.ARTIST_SP in 18f..20f)
        assertTrue(TvPlayerHudTokens.LYRICS_MIN_SP >= 16f)
        assertTrue(TvPlayerHudTokens.CONTROL_LABEL_MIN_SP >= 14f)
        assertTrue(TvPlayerHudTokens.FOCUS_TARGET_MIN_DP >= 48)
        assertTrue(TvPlayerHudTokens.FOCUS_SCALE >= 1.05f)
        assertTrue(TvPlayerHudTokens.FOCUS_BORDER_DP >= 2f)
    }
}
