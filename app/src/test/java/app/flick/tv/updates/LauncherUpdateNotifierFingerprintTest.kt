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
}
