// SPDX-License-Identifier: MIT
package app.flick.tv.apps

import android.content.pm.ApplicationInfo
import app.flick.tv.phone.CapabilitySnapshot
import app.flick.tv.phone.PhoneAppAiCategorizer
import app.flick.tv.phone.PhoneAppCategorizer
import app.flick.tv.phone.PhoneAppCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VirtualAppCatalogueSortingAndFilterTest {
    private fun app(pkg: String, name: String, category: Int = ApplicationInfo.CATEGORY_UNDEFINED): AppEntry =
        AppEntry(name = name, packageName = pkg, system = false, category = category)

    @Test
    fun virtualPackageDetectionSupportsBothPrefixes() {
        assertTrue(VirtualAppCatalogueBuilder.isVirtualPackage("virtual.faserf.media"))
        assertTrue(VirtualAppCatalogueBuilder.isVirtualPackage("de.faserf.virtual.hermes"))
        assertFalse(VirtualAppCatalogueBuilder.isVirtualPackage("com.example.virtualapp"))
        assertFalse(VirtualAppCatalogueBuilder.isVirtualPackage("com.google.android.youtube"))
    }

    @Test
    fun virtualAppsMapIntoLeanSixFunctionalGroups() {
        val apps = listOf(
            app("com.example.game", "Chess", ApplicationInfo.CATEGORY_GAME),
            app("virtual.faserf.media", "Media Hub"),
            app("de.faserf.virtual.hermes", "Hermes"),
            app("com.example.other", "Notes"),
        )
        val resolved = PhoneAppCategorizer.resolveAll(apps, CapabilitySnapshot())
        assertEquals(PhoneAppCategory.MEDIA, resolved["virtual.faserf.media"])
        assertEquals(PhoneAppCategory.TOOLS, resolved["de.faserf.virtual.hermes"])
        assertEquals(PhoneAppCategory.GAMES, resolved["com.example.game"])
        assertEquals(PhoneAppCategory.OTHER, resolved["com.example.other"])

        val categories = PhoneAppCategorizer.availableCategories(apps, resolved)
        assertTrue(categories.first() == PhoneAppCategory.ALL)
        assertTrue(categories.last() == PhoneAppCategory.OTHER)
        assertEquals(5, categories.size)
    }

    @Test
    fun aiCategorizerMigratesLegacyIntegratedCategoryToTools() {
        val raw = """{"com.example.a":"INTEGRATED","com.example.b":"MEDIA"}"""
        val parsed = PhoneAppAiCategorizer.parseAiCategoryResponse(raw, setOf("com.example.a", "com.example.b"))
        assertEquals(
            mapOf(
                "com.example.a" to PhoneAppCategory.TOOLS,
                "com.example.b" to PhoneAppCategory.MEDIA,
            ),
            parsed,
        )
    }
}
