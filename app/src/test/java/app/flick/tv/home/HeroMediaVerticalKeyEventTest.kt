// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.view.KeyEvent as AndroidKeyEvent
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.LayoutDirection
import app.flick.tv.ui.components.RemotePress
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class HeroMediaVerticalKeyEventTest {

    private fun downKeyEvent(keyCode: Int): KeyEvent =
        KeyEvent(AndroidKeyEvent(AndroidKeyEvent.ACTION_DOWN, keyCode))

    @Test
    fun `suppressVerticalUp allows intra-card UP while still intercepting DOWN`() {
        var upCalls = 0
        var downCalls = 0

        val upConsumed = handleFlickHomeKeyEvent(
            event = downKeyEvent(AndroidKeyEvent.KEYCODE_DPAD_UP),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "hero_carousel",
            visibleRowKeys = listOf("hero_carousel", "your_apps"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalls++; true },
            onFocusDown = { downCalls++; true },
            onMoveToHeader = {},
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalUp = true,
            suppressVerticalDown = false,
        )
        val downConsumed = handleFlickHomeKeyEvent(
            event = downKeyEvent(AndroidKeyEvent.KEYCODE_DPAD_DOWN),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "hero_carousel",
            visibleRowKeys = listOf("hero_carousel", "your_apps"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalls++; true },
            onFocusDown = { downCalls++; true },
            onMoveToHeader = {},
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalUp = true,
            suppressVerticalDown = false,
        )

        assertFalse(upConsumed)
        assertEquals(0, upCalls)
        assertTrue(downConsumed)
        assertEquals(1, downCalls)
    }

    @Test
    fun `suppressVerticalDown allows intra-card DOWN while still intercepting UP`() {
        var upCalls = 0
        var downCalls = 0

        val downConsumed = handleFlickHomeKeyEvent(
            event = downKeyEvent(AndroidKeyEvent.KEYCODE_DPAD_DOWN),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "hero_carousel",
            visibleRowKeys = listOf("hero_carousel", "your_apps"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalls++; true },
            onFocusDown = { downCalls++; true },
            onMoveToHeader = {},
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalUp = false,
            suppressVerticalDown = true,
        )
        val upConsumed = handleFlickHomeKeyEvent(
            event = downKeyEvent(AndroidKeyEvent.KEYCODE_DPAD_UP),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "hero_carousel",
            visibleRowKeys = listOf("hero_carousel", "your_apps"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalls++; true },
            onFocusDown = { downCalls++; true },
            onMoveToHeader = {},
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalUp = false,
            suppressVerticalDown = true,
        )

        assertFalse(downConsumed)
        assertEquals(0, downCalls)
        assertTrue(upConsumed)
        assertEquals(1, upCalls)
    }
}
