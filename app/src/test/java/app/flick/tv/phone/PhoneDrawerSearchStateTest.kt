// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import app.flick.tv.apps.AppEntry
import app.flick.tv.homeassistant.HaControl
import de.faserf.plugin.PluginSearchHit
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneDrawerSearchStateTest {
    @Test
    fun hideKeyboardTriggersOnlyOnRealUserScrollAboveThreshold() {
        assertTrue(shouldHideKeyboardOnScroll(NestedScrollSource.UserInput, 5f))
        assertTrue(shouldHideKeyboardOnScroll(NestedScrollSource.UserInput, -12.5f))
        assertFalse(shouldHideKeyboardOnScroll(NestedScrollSource.UserInput, 4f))
        assertFalse(shouldHideKeyboardOnScroll(NestedScrollSource.UserInput, -2f))
        assertFalse(shouldHideKeyboardOnScroll(NestedScrollSource.SideEffect, 20f))
        assertFalse(shouldHideKeyboardOnScroll(NestedScrollSource.SideEffect, -50f))
    }

    @Test
    fun nestedScrollConnectionOnlyHidesKeyboardOnUserInput() {
        var hideCount = 0
        val conn = createHideKeyboardOnUserScroll { hideCount++ }

        conn.onPreScroll(Offset(0f, 18f), NestedScrollSource.SideEffect)
        conn.onPreScroll(Offset(0f, 3f), NestedScrollSource.UserInput)
        assertTrue(hideCount == 0)

        conn.onPreScroll(Offset(0f, -10f), NestedScrollSource.UserInput)
        assertTrue(hideCount == 1)
    }

    @Test
    fun focusAndCloseGuardsRespectDrawerFractionBounds() {
        assertFalse(shouldRequestSearchFocus(0f))
        assertFalse(shouldRequestSearchFocus(0.5f))
        assertTrue(shouldRequestSearchFocus(0.51f))
        assertTrue(shouldRequestSearchFocus(1f))

        assertTrue(shouldClearSearchFocusOnClose(0f))
        assertTrue(shouldClearSearchFocusOnClose(0.002f))
        assertFalse(shouldClearSearchFocusOnClose(0.01f))
        assertFalse(shouldClearSearchFocusOnClose(1f))
    }

    @Test
    fun autoOpenKeyboardRespectsOptOutAndTransition() {
        assertTrue(shouldAutoOpenDrawerKeyboard(autoKeyboardEnabled = true, isSettledOpen = true, isDragging = false))
        assertFalse(shouldAutoOpenDrawerKeyboard(autoKeyboardEnabled = false, isSettledOpen = true, isDragging = false))
        assertFalse(shouldAutoOpenDrawerKeyboard(autoKeyboardEnabled = true, isSettledOpen = false, isDragging = false))
        assertFalse(shouldAutoOpenDrawerKeyboard(autoKeyboardEnabled = true, isSettledOpen = true, isDragging = true))

        assertTrue(shouldStartAutoKeyboardOnDrawerTransition(wasOpen = false, isNowOpen = true, autoKeyboardEnabled = true))
        assertFalse(shouldStartAutoKeyboardOnDrawerTransition(wasOpen = true, isNowOpen = true, autoKeyboardEnabled = true))
        assertFalse(shouldStartAutoKeyboardOnDrawerTransition(wasOpen = true, isNowOpen = false, autoKeyboardEnabled = true))
        assertFalse(shouldStartAutoKeyboardOnDrawerTransition(wasOpen = false, isNowOpen = true, autoKeyboardEnabled = false))
    }

    @Test
    fun emptyStateDetectionChecksAllSearchSources() {
        assertTrue(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(),
                contactCount = 0,
                shortcutMatches = emptyList(),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(
                    apps = listOf(AppEntry(name = "Settings", packageName = "com.android.settings")),
                ),
                contactCount = 0,
                shortcutMatches = emptyList(),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(mathResult = "4"),
                contactCount = 0,
                shortcutMatches = emptyList(),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(
                    haControls = listOf(HaControl(id = "light.desk", name = "Desk", kind = "light", state = "on")),
                ),
                contactCount = 0,
                shortcutMatches = emptyList(),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(),
                contactCount = 1,
                shortcutMatches = emptyList(),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(),
                contactCount = 0,
                shortcutMatches = listOf(PhoneShortcutMatch("com.pkg", "s1", "Open", "")),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(),
                contactCount = 0,
                shortcutMatches = emptyList(),
                pluginHits = listOf(PluginSearchHit(pluginSlug = "p1", id = "h1", title = "Hit")),
                liveBundle = LiveSearchBundle(),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(),
                contactCount = 0,
                shortcutMatches = emptyList(),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(googleSuggestions = listOf("weather")),
                showStoreChip = false,
            ),
        )

        assertFalse(
            isSearchResultEmpty(
                searchResults = PhoneSearchResults(),
                contactCount = 0,
                shortcutMatches = emptyList(),
                pluginHits = emptyList(),
                liveBundle = LiveSearchBundle(),
                showStoreChip = true,
            ),
        )
    }

    @Test
    fun resetLazyGridToTopTriggersOnlyWhenScrolled() {
        assertFalse(shouldResetLazyGridToTop(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 0))
        assertTrue(shouldResetLazyGridToTop(firstVisibleItemIndex = 1, firstVisibleItemScrollOffset = 0))
        assertTrue(shouldResetLazyGridToTop(firstVisibleItemIndex = 0, firstVisibleItemScrollOffset = 12))
    }

    @Test
    fun drawerSwipeDownDismissesKeyboardOrSearchBeforeClosingDrawer() {
        assertTrue(
            app.flick.tv.phone.search.resolveDrawerSwipeDownAction(imeVisible = true, searchQuery = "", hasScopeFilter = false) ==
                app.flick.tv.phone.search.DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH,
        )
        assertTrue(
            app.flick.tv.phone.search.resolveDrawerSwipeDownAction(imeVisible = false, searchQuery = "spot", hasScopeFilter = false) ==
                app.flick.tv.phone.search.DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH,
        )
        assertTrue(
            app.flick.tv.phone.search.resolveDrawerSwipeDownAction(imeVisible = false, searchQuery = "", hasScopeFilter = true) ==
                app.flick.tv.phone.search.DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH,
        )
        assertTrue(
            app.flick.tv.phone.search.resolveDrawerSwipeDownAction(imeVisible = false, searchQuery = "  ", hasScopeFilter = false) ==
                app.flick.tv.phone.search.DrawerSwipeDownAction.CLOSE_DRAWER,
        )
    }
}
