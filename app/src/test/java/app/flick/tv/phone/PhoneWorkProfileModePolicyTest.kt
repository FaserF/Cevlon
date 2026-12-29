// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import de.faserf.common.LauncherPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class PhoneWorkProfileModePolicyTest {
    private fun app(
        pkg: String,
        name: String,
        isWork: Boolean = false,
        isPrivate: Boolean = false,
        serial: Long = if (isWork) 10L else 0L,
    ) = AppEntry(
        packageName = pkg,
        name = name,
        isWorkProfile = isWork,
        isPrivateSpace = isPrivate,
        userSerial = serial,
    )

    @Test
    fun defaultWorkProfileModeForPresetMapsFaserfToDuplicateAndOthersToBusiness() {
        assertEquals(PhoneWorkProfileMode.BUSINESS, defaultWorkProfileModeForPreset(LauncherPreset.DEFAULT.id))
        assertEquals(PhoneWorkProfileMode.BUSINESS, defaultWorkProfileModeForPreset(LauncherPreset.MINIMAL_STANDALONE.id))
        assertEquals(PhoneWorkProfileMode.DUPLICATE, defaultWorkProfileModeForPreset(LauncherPreset.FASERF_DEFAULT.id))
    }

    @Test
    fun partitionDrawerAppsSeparatesWorkTabInBusinessMode() {
        val personal = app("com.example.chat", "Chat", isWork = false)
        val clone = app("com.example.chat", "Chat", isWork = true, serial = 11L)
        val priv = app("com.example.vault", "Vault", isPrivate = true, serial = 20L)

        val parts = partitionDrawerApps(
            apps = listOf(clone, priv, personal),
            hasWorkProfile = true,
            mode = PhoneWorkProfileMode.BUSINESS,
        )

        assertTrue(parts.hasWorkTab)
        assertEquals(listOf(personal), parts.primaryApps)
        assertEquals(listOf(clone), parts.workApps)
        assertEquals(listOf(priv), parts.privateApps)
    }

    @Test
    fun partitionDrawerAppsMergesPersonalAndWorkInDuplicateMode() {
        val personal = app("com.example.chat", "Chat", isWork = false, serial = 0L)
        val clone = app("com.example.chat", "Chat", isWork = true, serial = 11L)
        val other = app("com.example.alpha", "Alpha", isWork = false, serial = 0L)
        val priv = app("com.example.vault", "Vault", isPrivate = true, serial = 20L)

        val parts = partitionDrawerApps(
            apps = listOf(clone, other, priv, personal),
            hasWorkProfile = true,
            mode = PhoneWorkProfileMode.DUPLICATE,
        )

        assertFalse(parts.hasWorkTab)
        assertTrue(parts.workApps.isEmpty())
        assertEquals(listOf(other, personal, clone), parts.primaryApps)
        assertEquals(listOf(priv), parts.privateApps)
    }

    @Test
    fun sortCatalogueAlphaPlacesPrimaryBeforeWorkTwinWithIdenticalNameAndPackage() {
        val personal = app("com.whatsapp", "WhatsApp", isWork = false, serial = 0L)
        val workTwin1 = app("com.whatsapp", "WhatsApp", isWork = true, serial = 10L)
        val workTwin2 = app("com.whatsapp", "WhatsApp", isWork = true, serial = 12L)

        val sorted = VirtualAppCatalogueBuilder.sortCatalogueAlpha(
            listOf(workTwin2, workTwin1, personal),
            Locale.ENGLISH,
        )

        assertEquals(listOf(personal, workTwin1, workTwin2), sorted)
    }

    @Test
    fun workAppSubtitleReturnsLocalizedLabelForEachMode() {
        assertEquals("Work", workAppSubtitle(PhoneWorkProfileMode.BUSINESS, german = false))
        assertEquals("Arbeit", workAppSubtitle(PhoneWorkProfileMode.BUSINESS, german = true))
        assertEquals("Clone", workAppSubtitle(PhoneWorkProfileMode.DUPLICATE, german = false))
        assertEquals("Duplikat", workAppSubtitle(PhoneWorkProfileMode.DUPLICATE, german = true))
    }
}
