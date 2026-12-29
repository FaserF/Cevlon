// SPDX-License-Identifier: MIT
package app.flick.tv.style

import app.flick.tv.phone.PhoneRecentAppsTracker
import app.flick.tv.wallpaper.BuiltInWallpapers
import app.flick.tv.wallpaper.WallpaperSettings
import app.flick.tv.wallpaper.mergeWallpaperChanges
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WallpaperStyleIntegrationTest {

    @Test
    fun builtInWallpapersContainCevlonSet() {
        val androidIds = BuiltInWallpapers.items.map { it.id }.toSet()
        assertEquals(setOf("cevlon-tv", "cevlon-phone-home", "cevlon-phone-lock"), androidIds)
    }

    @Test
    fun mergeWallpaperChangesPreservesBlurAmount() {
        val base = WallpaperSettings(dimAmount = 0.2f, blurAmount = 0.1f)
        val req = base.copy(blurAmount = 0.65f)
        val merged = mergeWallpaperChanges(current = base.copy(dimAmount = 0.4f), before = base, requested = req)
        assertEquals(0.4f, merged.dimAmount, 0.001f)
        assertEquals(0.65f, merged.blurAmount, 0.001f)
    }

    @Test
    fun recentAppsTrackerMaintainsLruOrder() {
        PhoneRecentAppsTracker.recordLaunch("com.example.one")
        PhoneRecentAppsTracker.recordLaunch("com.example.two")
        PhoneRecentAppsTracker.recordLaunch("com.example.three")
        PhoneRecentAppsTracker.recordLaunch("com.example.one")
        val list = PhoneRecentAppsTracker.recentList()
        assertEquals("com.example.one", list.first())
        assertEquals("com.example.three", PhoneRecentAppsTracker.previousApp("com.example.one"))
        assertTrue(list.distinct().size == list.size)
    }
}
