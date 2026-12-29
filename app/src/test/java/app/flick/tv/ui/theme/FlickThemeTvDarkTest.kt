// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui.theme

import de.faserf.wallpaperstyle.MaterialYouThemeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlickThemeTvDarkTest {
    @Test
    fun tvAlwaysResolvesDarkThemeRegardlessOfSystemFlag() {
        assertTrue(resolveFlickDarkTheme(MaterialYouThemeMode.SYSTEM, systemDark = false, isTv = true))
        assertTrue(resolveFlickDarkTheme(MaterialYouThemeMode.LIGHT, systemDark = false, isTv = true))
        assertTrue(resolveFlickDarkTheme(MaterialYouThemeMode.DARK, systemDark = false, isTv = true))
        assertTrue(resolveFlickDarkTheme(MaterialYouThemeMode.SYSTEM, systemDark = true, isTv = true))
    }

    @Test
    fun nonTvRespectsThemeModeAndSystemFlag() {
        assertFalse(resolveFlickDarkTheme(MaterialYouThemeMode.SYSTEM, systemDark = false, isTv = false))
        assertTrue(resolveFlickDarkTheme(MaterialYouThemeMode.SYSTEM, systemDark = true, isTv = false))
        assertTrue(resolveFlickDarkTheme(MaterialYouThemeMode.DARK, systemDark = false, isTv = false))
        assertFalse(resolveFlickDarkTheme(MaterialYouThemeMode.LIGHT, systemDark = true, isTv = false))
    }
}
