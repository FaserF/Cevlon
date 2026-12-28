// SPDX-License-Identifier: MIT
package app.flick.tv.updates

import de.faserf.updater.ManagedUpdateItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class LauncherUpdateNotifierFingerprintTest {
    @Test
    fun fleetFingerprintIsOrderIndependentAndDetectsVersionOrShaChanges() {
        val a = ManagedUpdateItem(
            id = "morphe_youtube",
            deviceId = "pixel",
            deviceName = "Pixel",
            title = "YouTube (Morphe)",
            latestVersion = "20.14.43",
            sha256 = "abcdef1234567890",
            hasUpdate = true,
        )
        val b = ManagedUpdateItem(
            id = "antigravity",
            deviceId = "pixel",
            deviceName = "Pixel",
            title = "Google Antigravity",
            latestVersion = "2026.12.18.1048586977",
            hasUpdate = true,
        )
        assertEquals(
            LauncherUpdateNotifier.buildFleetFingerprint(listOf(a, b)),
            LauncherUpdateNotifier.buildFleetFingerprint(listOf(b, a)),
        )
        assertNotEquals(
            LauncherUpdateNotifier.buildFleetFingerprint(listOf(a, b)),
            LauncherUpdateNotifier.buildFleetFingerprint(listOf(a.copy(sha256 = "9999999999999999"), b)),
        )
        assertNotEquals(
            LauncherUpdateNotifier.buildFleetFingerprint(listOf(a, b)),
            LauncherUpdateNotifier.buildFleetFingerprint(listOf(a, b.copy(latestVersion = "2026.12.25.1050000000"))),
        )
    }

    @Test
    fun fleetLinesDeduplicateSourcesCompactTitlesAndReserveExtraCountRow() {
        val items = listOf(
            ManagedUpdateItem(id = "1", deviceId = "p", deviceName = "P", title = "Shizuku", latestVersion = "v13.6.0", sourceLabel = "GitHub", hasUpdate = true),
            ManagedUpdateItem(id = "2", deviceId = "p", deviceName = "P", title = "Home Assistant Companion", latestVersion = "2026.12.5", sourceLabel = "GitHub", hasUpdate = true),
            ManagedUpdateItem(id = "3", deviceId = "p", deviceName = "P", title = "Google Play Store", latestVersion = "55.1.15", sourceLabel = "Play Store", hasUpdate = true),
            ManagedUpdateItem(id = "4", deviceId = "p", deviceName = "P", title = "Intro Skipper", latestVersion = "12.0.8.0", sourceLabel = "Intro Skipper", hasUpdate = true),
            ManagedUpdateItem(id = "5", deviceId = "p", deviceName = "P", title = "Jellyfin Enhanced", latestVersion = "12.20.0.0", sourceLabel = "Jellyfin Enhanced Repo", hasUpdate = true),
            ManagedUpdateItem(id = "6", deviceId = "p", deviceName = "P", title = "Ratings", latestVersion = "1.0.405.0", sourceLabel = "jellyfin-plugin-ratings", hasUpdate = true),
            ManagedUpdateItem(id = "7", deviceId = "p", deviceName = "P", title = "Extra", latestVersion = "1.0.0", sourceLabel = "GitHub", hasUpdate = true),
        )
        val (lines, extra) = LauncherUpdateNotifier.buildFleetDisplayLines(items)
        assertEquals(5, lines.size)
        assertEquals(2, extra)
        assertEquals("• Shizuku → 13.6.0 (GitHub)", lines[0])
        assertEquals("• HA Companion → 2026.12.5 (GitHub)", lines[1])
        assertEquals("• Play Store → 55.1.15", lines[2])
        assertEquals("• Intro Skipper → 12.0.8.0", lines[3])
        assertEquals("• Jellyfin Enhanced → 12.20.0.0", lines[4])
        assertEquals(
            "• Ratings → 1.0.405.0 (Jellyfin)",
            LauncherUpdateNotifier.formatFleetUpdateLine(items[5]),
        )
    }
}
