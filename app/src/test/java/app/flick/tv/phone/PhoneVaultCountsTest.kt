// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.phone

import app.flick.tv.apps.AppEntry
import app.flick.tv.settings.resolveHiddenSettingsPackages
import org.junit.Assert.assertEquals
import org.junit.Test

class PhoneVaultCountsTest {

    private fun app(pkg: String, name: String, userSerial: Long = 0L, isWork: Boolean = false) =
        AppEntry(
            packageName = pkg,
            name = name,
            artwork = null,
            userSerial = userSerial,
            isWorkProfile = isWork,
        )

    @Test
    fun vaultCountsIgnorePhantomAndUninstalledPackages() {
        val installed = listOf(
            app("com.example.microg", "MicroG RE"),
            app("com.example.news", "News"),
            app("com.example.locked", "Banking"),
        )
        val hiddenPkgs = setOf(
            "de.faserf.virtual.updates",
            "virtual.faserf.updates",
            "com.example.microg",
            "com.example.uninstalled",
        )
        val lockedPkgs = setOf(
            "com.example.locked",
            "com.example.gone",
        )

        val hiddenEntries = resolveVaultEntries(installed, hiddenPkgs)
        val lockedEntries = resolveVaultEntries(installed, lockedPkgs)
        val (hiddenCount, lockedCount) = computeVaultCounts(installed, hiddenPkgs, lockedPkgs)

        assertEquals(listOf("com.example.microg"), hiddenEntries.map { it.packageName })
        assertEquals(1, hiddenCount)
        assertEquals(hiddenEntries.size, hiddenCount)

        assertEquals(listOf("com.example.locked"), lockedEntries.map { it.packageName })
        assertEquals(1, lockedCount)
        assertEquals(lockedEntries.size, lockedCount)
    }

    @Test
    fun vaultCountsMatchEntriesAcrossWorkProfileDuplicates() {
        val installed = listOf(
            app("com.reddit.frontpage", "Reddit", userSerial = 0L, isWork = false),
            app("com.reddit.frontpage", "Reddit", userSerial = 10L, isWork = true),
        )
        val hiddenPkgs = setOf("com.reddit.frontpage", "de.faserf.virtual.updates")

        val entries = resolveVaultEntries(installed, hiddenPkgs)
        val (hiddenCount, lockedCount) = computeVaultCounts(installed, hiddenPkgs, emptySet())

        assertEquals(2, entries.size)
        assertEquals(entries.size, hiddenCount)
        assertEquals(0, lockedCount)
    }

    @Test
    fun settingsHiddenPackagesSeparatesActiveLabelsAndUnavailable() {
        val hiddenPkgs = setOf(
            "de.faserf.virtual.updates",
            "virtual.faserf.updates",
            "com.example.microg",
        )
        val labels = mapOf("com.example.microg" to "MicroG RE")

        val (active, unavailable) = resolveHiddenSettingsPackages(hiddenPkgs) { labels[it] }

        assertEquals(listOf("com.example.microg" to "MicroG RE"), active)
        assertEquals(listOf("de.faserf.virtual.updates", "virtual.faserf.updates"), unavailable)
    }
}
