// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.unit.LayoutDirection
import app.flick.tv.ui.components.RemotePress
import app.flick.tv.phone.PhoneGridItem
import app.flick.tv.phone.PhoneWorkspaceState
import app.flick.tv.phone.PhoneWorkspaceWidgetOps
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Verifies TV left-channel-gutter D-Pad focus safety, silent hero carousel auto-advance,
 * and non-destructive phone widget span compaction.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class TvChannelGutterFocusTest {
    private fun keyDownEvent(androidKeyCode: Int): KeyEvent =
        KeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, androidKeyCode))

    @Test
    fun gutterFocusOrReorderPreventsRowJumpInterception() {
        var upCalled = false
        var downCalled = false

        val upConsumed = handleFlickHomeKeyEvent(
            event = keyDownEvent(android.view.KeyEvent.KEYCODE_DPAD_UP),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "continue_watching",
            visibleRowKeys = listOf("your_apps", "continue_watching", "jellyfin_recs"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalled = true; true },
            onFocusDown = { downCalled = true; true },
            onMoveToHeader = null,
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalRowJump = true,
        )
        val downConsumed = handleFlickHomeKeyEvent(
            event = keyDownEvent(android.view.KeyEvent.KEYCODE_DPAD_DOWN),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "continue_watching",
            visibleRowKeys = listOf("your_apps", "continue_watching", "jellyfin_recs"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalled = true; true },
            onFocusDown = { downCalled = true; true },
            onMoveToHeader = null,
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalRowJump = true,
        )

        assertFalse("DPAD_UP must pass through when gutterFocused or reordering", upConsumed)
        assertFalse("DPAD_DOWN must pass through when gutterFocused or reordering", downConsumed)
        assertFalse(upCalled)
        assertFalse(downCalled)
    }

    @Test
    fun normalHomeRowStillStepsUpAndDownWhenGutterNotFocused() {
        var upCalled = false
        var downCalled = false

        val upConsumed = handleFlickHomeKeyEvent(
            event = keyDownEvent(android.view.KeyEvent.KEYCODE_DPAD_UP),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "continue_watching",
            visibleRowKeys = listOf("your_apps", "continue_watching", "jellyfin_recs"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalled = true; true },
            onFocusDown = { downCalled = true; true },
            onMoveToHeader = null,
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalRowJump = false,
        )
        val downConsumed = handleFlickHomeKeyEvent(
            event = keyDownEvent(android.view.KeyEvent.KEYCODE_DPAD_DOWN),
            panel = null,
            moving = null,
            moveOrder = emptyList(),
            byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr,
            child = false,
            backgroundEnabled = true,
            activeRowKey = "continue_watching",
            visibleRowKeys = listOf("your_apps", "continue_watching", "jellyfin_recs"),
            movePress = RemotePress(),
            onUserActivity = {},
            onOpenSettings = {},
            onFocusUp = { upCalled = true; true },
            onFocusDown = { downCalled = true; true },
            onMoveToHeader = null,
            onMoveOrderChange = {},
            onCommitMove = {},
            suppressVerticalRowJump = false,
        )

        assertTrue(upConsumed)
        assertTrue(downConsumed)
        assertTrue(upCalled)
        assertTrue(downCalled)
    }

    @Test
    fun heroAutoAdvanceIsSilentWhileManualStepSetsCooldown() {
        val state = HeroWallpaperBrowseState()
        assertEquals(0, state.index)
        assertEquals(0L, state.lastStepAtMs)
        assertEquals(0L, state.manualBrowseUntilMs)

        state.autoAdvance(itemCount = 4)
        assertEquals(1, state.index)
        assertEquals(0L, state.lastStepAtMs)
        assertEquals(0L, state.manualBrowseUntilMs)

        state.step(delta = 1, itemCount = 4, pauseSec = 20)
        assertEquals(2, state.index)
        assertTrue(state.lastStepAtMs > 0L)
        assertTrue(state.remainingPauseMs() >= 18_000L)
    }

    @Test
    fun categorizedDrawerFocusTargetFindsFocusedAppInLowerSection() {
        val sections = listOf(
            TvAppCategorySection(
                id = "favorites",
                title = "Favorites",
                apps = listOf(app.flick.tv.apps.AppEntry("com.fav.one", "Fav One", null)),
            ),
            TvAppCategorySection(
                id = "games",
                title = "Games",
                apps = listOf(
                    app.flick.tv.apps.AppEntry("com.game.a", "Game A", null),
                    app.flick.tv.apps.AppEntry("com.game.b", "Game B", null),
                ),
            ),
        )
        assertEquals(1 to "com.game.b", categorizedDrawerFocusTarget(sections, "com.game.b"))
        assertEquals(0 to "com.fav.one", categorizedDrawerFocusTarget(sections, "com.missing.app"))
        assertEquals("com.fav.one", categorizedDrawerInitialFocusTarget(sections, "com.game.b"))
    }

    @Test
    fun optimizeCompactWidgetSpansShrinksAmbientWidgetsOnly() {
        val state = PhoneWorkspaceState(
            pageCount = 1,
            defaultHomePage = 0,
            items = listOf(
                PhoneGridItem.SmartWidgetTile("w1", "LIVE_UPDATES", "", "{}", 0, 0, 0, 4, 2),
                PhoneGridItem.SmartWidgetTile("w2", "CALENDAR", "", "{}", 0, 0, 2, 4, 2),
                PhoneGridItem.SmartWidgetTile("w3", "HOME_CONTROLS", "", "{}", 0, 0, 4, 4, 2),
            ),
            dock = emptyList(),
        )
        val optimized = PhoneWorkspaceWidgetOps.optimizeCompactWidgetSpans(state)
        val byId = optimized.items.filterIsInstance<PhoneGridItem.SmartWidgetTile>().associateBy { it.id }
        assertEquals(1, byId["w1"]?.spanY)
        assertEquals(1, byId["w2"]?.spanY)
        assertEquals(2, byId["w3"]?.spanY)
    }

    @Test
    fun verticalDpadPacerEnforcesTapDebounceAndControlledRepeat() {
        var now = 1_000L
        val pacer = TvVerticalDpadPacer(tapCooldownMs = 115L, repeatIntervalMs = 160L, nowMs = { now })

        assertEquals(de.faserf.designsystem.dpad.DpadKeyDecision.ALLOW, pacer.evaluate(Key.DirectionDown, true, repeatCount = 0))
        now = 1_080L
        assertEquals(de.faserf.designsystem.dpad.DpadKeyDecision.CONSUME_SUPPRESSED, pacer.evaluate(Key.DirectionDown, true, repeatCount = 0))
        now = 1_120L
        assertEquals(de.faserf.designsystem.dpad.DpadKeyDecision.ALLOW, pacer.evaluate(Key.DirectionDown, true, repeatCount = 0))
        now = 1_240L
        assertEquals(de.faserf.designsystem.dpad.DpadKeyDecision.CONSUME_SUPPRESSED, pacer.evaluate(Key.DirectionDown, true, repeatCount = 1))
        now = 1_285L
        assertEquals(de.faserf.designsystem.dpad.DpadKeyDecision.ALLOW, pacer.evaluate(Key.DirectionDown, true, repeatCount = 2))
    }

    @Test
    fun verticalBoundaryAlwaysConsumedWithout2dEscape() {
        val bottomConsumed = handleFlickHomeKeyEvent(
            event = keyDownEvent(android.view.KeyEvent.KEYCODE_DPAD_DOWN),
            panel = null, moving = null, moveOrder = emptyList(), byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr, child = false, backgroundEnabled = true,
            activeRowKey = "your_apps", visibleRowKeys = listOf("your_apps"),
            movePress = RemotePress(), onUserActivity = {}, onOpenSettings = {},
            onFocusUp = { false }, onFocusDown = { false }, onMoveToHeader = null,
            onMoveOrderChange = {}, onCommitMove = {},
        )
        val topConsumed = handleFlickHomeKeyEvent(
            event = keyDownEvent(android.view.KeyEvent.KEYCODE_DPAD_UP),
            panel = null, moving = null, moveOrder = emptyList(), byPackageKeys = emptySet(),
            layoutDirection = LayoutDirection.Ltr, child = false, backgroundEnabled = true,
            activeRowKey = "your_apps", visibleRowKeys = listOf("your_apps"),
            movePress = RemotePress(), onUserActivity = {}, onOpenSettings = {},
            onFocusUp = { false }, onFocusDown = { false }, onMoveToHeader = null,
            onMoveOrderChange = {}, onCommitMove = {},
        )
        assertTrue(bottomConsumed)
        assertTrue(topConsumed)
    }

    @Test
    fun gutterVerticalNavigationMovesBetweenReorderEditAndHideWithoutEscaping() {
        assertEquals(ChannelGutterAction.REORDER, resolveGutterVerticalMove(ChannelGutterAction.EDIT, -1, canHide = true))
        assertEquals(ChannelGutterAction.HIDE, resolveGutterVerticalMove(ChannelGutterAction.EDIT, 1, canHide = true))
        assertEquals(ChannelGutterAction.EDIT, resolveGutterVerticalMove(ChannelGutterAction.REORDER, 1, canHide = true))
        assertEquals(null, resolveGutterVerticalMove(ChannelGutterAction.REORDER, -1, canHide = true))
        assertEquals(ChannelGutterAction.EDIT, resolveGutterVerticalMove(ChannelGutterAction.HIDE, -1, canHide = true))
        assertEquals(null, resolveGutterVerticalMove(ChannelGutterAction.HIDE, 1, canHide = true))

        assertEquals(ChannelGutterAction.REORDER, resolveGutterVerticalMove(ChannelGutterAction.EDIT, -1, canHide = false))
        assertEquals(null, resolveGutterVerticalMove(ChannelGutterAction.EDIT, 1, canHide = false))
        assertEquals(ChannelGutterAction.EDIT, resolveGutterVerticalMove(ChannelGutterAction.REORDER, 1, canHide = false))
        assertEquals(null, resolveGutterVerticalMove(ChannelGutterAction.REORDER, -1, canHide = false))
    }
}
