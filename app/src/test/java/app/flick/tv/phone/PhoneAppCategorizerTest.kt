// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.content.pm.ApplicationInfo
import app.flick.tv.apps.AppEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneAppCategorizerTest {
    private fun app(pkg: String, name: String, category: Int = ApplicationInfo.CATEGORY_UNDEFINED): AppEntry =
        AppEntry(name = name, packageName = pkg, system = false, category = category)

    @Test
    fun androidSystemCategoriesMapToLeanSixGroups() {
        assertEquals(PhoneAppCategory.GAMES, PhoneAppCategorizer.classify(app("x.a", "Alpha", ApplicationInfo.CATEGORY_GAME)))
        assertEquals(PhoneAppCategory.MEDIA, PhoneAppCategorizer.classify(app("x.b", "Beta", ApplicationInfo.CATEGORY_AUDIO)))
        assertEquals(PhoneAppCategory.MEDIA, PhoneAppCategorizer.classify(app("x.c", "Gamma", ApplicationInfo.CATEGORY_VIDEO)))
        assertEquals(PhoneAppCategory.MEDIA, PhoneAppCategorizer.classify(app("x.d", "Delta", ApplicationInfo.CATEGORY_IMAGE)))
        assertEquals(PhoneAppCategory.COMMUNICATION, PhoneAppCategorizer.classify(app("x.e", "Epsilon", ApplicationInfo.CATEGORY_SOCIAL)))
        assertEquals(PhoneAppCategory.PRODUCTIVITY, PhoneAppCategorizer.classify(app("x.f", "Zeta", ApplicationInfo.CATEGORY_NEWS)))
        assertEquals(PhoneAppCategory.SMART_HOME_TRAVEL, PhoneAppCategorizer.classify(app("x.g", "Eta", ApplicationInfo.CATEGORY_MAPS)))
        assertEquals(PhoneAppCategory.PRODUCTIVITY, PhoneAppCategorizer.classify(app("x.h", "Theta", ApplicationInfo.CATEGORY_PRODUCTIVITY)))
        assertEquals(PhoneAppCategory.TOOLS, PhoneAppCategorizer.classify(app("x.i", "Iota", ApplicationInfo.CATEGORY_ACCESSIBILITY)))
        assertEquals(PhoneAppCategory.OTHER, PhoneAppCategorizer.classify(app("x.j", "Unknown")))
    }

    @Test
    fun multiGroupMembershipCapsAtTwoAndFiltersBothGroups() {
        val hybrid = app("com.hybrid.app", "Hybrid", ApplicationInfo.CATEGORY_VIDEO)
        val caps = CapabilitySnapshot(communication = setOf("com.hybrid.app"), systemTools = setOf("com.hybrid.app"))
        val multi = PhoneAppCategorizer.classifyAll(hybrid, caps)
        assertEquals(2, multi.size)
        assertTrue(PhoneAppCategory.MEDIA in multi)
        assertTrue(PhoneAppCategory.COMMUNICATION in multi)

        val resolvedMulti = mapOf("com.hybrid.app" to multi)
        assertEquals(1, PhoneSearchEngine.filterByCategory(listOf(hybrid), PhoneAppCategory.MEDIA, emptySet(), resolvedMulti = resolvedMulti).size)
        assertEquals(1, PhoneSearchEngine.filterByCategory(listOf(hybrid), PhoneAppCategory.COMMUNICATION, emptySet(), resolvedMulti = resolvedMulti).size)
        assertEquals(0, PhoneSearchEngine.filterByCategory(listOf(hybrid), PhoneAppCategory.GAMES, emptySet(), resolvedMulti = resolvedMulti).size)
    }

    @Test
    fun playStoreGenreParserAndLegacyCacheMigrationWork() {
        val html = """<script type="application/ld+json">{"applicationCategory":"MAPS_AND_NAVIGATION"}</script>"""
        assertEquals("MAPS_AND_NAVIGATION", PhoneAppStoreCategoryCache.parsePlayStoreGenre(html))
        assertEquals(listOf(PhoneAppCategory.SMART_HOME_TRAVEL), PhoneAppCategorizer.mapPlayGenreToCategories("MAPS_AND_NAVIGATION"))
        assertEquals(PhoneAppCategory.MEDIA, PhoneAppCategory.fromWireOrLegacy("PHOTO_VIDEO"))
        assertEquals(PhoneAppCategory.SMART_HOME_TRAVEL, PhoneAppCategory.fromWireOrLegacy("NAVIGATION"))
        assertEquals(PhoneAppCategory.PRODUCTIVITY, PhoneAppCategory.fromWireOrLegacy("BROWSERS_WEB"))
        assertEquals(PhoneAppCategory.TOOLS, PhoneAppCategory.fromWireOrLegacy("SYSTEM_TOOLS"))
    }

    @Test
    fun drawerFilterResetsWhenClosing() {
        assertTrue(shouldResetDrawerFilterOnTransition(wasOpen = true, nowOpen = false))
        assertFalse(shouldResetDrawerFilterOnTransition(wasOpen = false, nowOpen = true))
        assertFalse(shouldResetDrawerFilterOnTransition(wasOpen = true, nowOpen = true))
    }

    @Test
    fun aiCacheRoundTripsAndFiltersStaleVersions() {
        val input = mapOf(
            "com.keep" to CachedAppCategory(PhoneAppCategory.SMART_HOME_TRAVEL, versionCode = 10L),
            "com.stale" to CachedAppCategory(PhoneAppCategory.GAMES, versionCode = 10L),
        )
        val decoded = PhoneAppAiCategorizer.readCacheJson(PhoneAppAiCategorizer.encodeCacheJson(input))
        val valid = PhoneAppAiCategorizer.filterValidOverrides(decoded, mapOf("com.keep" to 10L, "com.stale" to 11L))
        assertEquals(mapOf("com.keep" to PhoneAppCategory.SMART_HOME_TRAVEL), valid)
    }
}
