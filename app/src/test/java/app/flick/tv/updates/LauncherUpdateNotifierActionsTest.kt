// SPDX-License-Identifier: MIT
package app.flick.tv.updates

import de.faserf.updater.ManagedUpdateItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LauncherUpdateNotifierActionsTest {
    @Test
    fun hasInstallableUpdatesMatchesDownloadUrlOrRemoteTrigger() {
        val manualOnly = ManagedUpdateItem(
            id = "manual",
            deviceId = "pixel",
            deviceName = "Pixel",
            title = "Manual App",
            latestVersion = "2.0.0",
            hasUpdate = true,
            downloadUrl = "",
            supportsRemoteTrigger = false,
        )
        val withDownload = manualOnly.copy(id = "dl", downloadUrl = "https://example.org/app.apk")
        val withRemote = manualOnly.copy(id = "rem", supportsRemoteTrigger = true)

        assertFalse(LauncherUpdateNotifier.hasInstallableUpdates(emptyList()))
        assertFalse(LauncherUpdateNotifier.hasInstallableUpdates(listOf(manualOnly)))
        assertTrue(LauncherUpdateNotifier.hasInstallableUpdates(listOf(manualOnly, withDownload)))
        assertTrue(LauncherUpdateNotifier.hasInstallableUpdates(listOf(manualOnly, withRemote)))
    }

    @Test
    fun formatFleetUpdateLineAndBuildDisplayLinesFormatBulletsCleanly() {
        val itemWithSrc = ManagedUpdateItem(
            id = "1",
            deviceId = "p",
            deviceName = "P",
            title = "Shizuku",
            latestVersion = "v13.6.0",
            sourceLabel = "GitHub",
            hasUpdate = true,
        )
        val itemNoSrc = ManagedUpdateItem(
            id = "2",
            deviceId = "p",
            deviceName = "P",
            title = "CustomTool",
            latestVersion = "1.2.3",
            sourceLabel = "custom-tool-repo",
            hasUpdate = true,
        )
        assertEquals("• Shizuku 13.6.0 · GitHub", LauncherUpdateNotifier.formatFleetUpdateLine(itemWithSrc))
        assertEquals("• CustomTool 1.2.3", LauncherUpdateNotifier.formatFleetUpdateLine(itemNoSrc))

        val (lines, extra) = LauncherUpdateNotifier.buildFleetDisplayLines(listOf(itemWithSrc, itemNoSrc))
        assertEquals(2, lines.size)
        assertEquals(0, extra)
    }
}
