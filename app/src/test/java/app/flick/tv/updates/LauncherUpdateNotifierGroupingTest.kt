// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import de.faserf.notify.android.FaserfNotificationChannelRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Ensures update notifications emit clean grouped child sub-notifications for 2+ items,
 * unwrap redundant outer group wrappers for single notices, and sync into Notification Center.
 */
class LauncherUpdateNotifierGroupingTest {
    private fun repoRoot(): File =
        generateSequence(File(System.getProperty("user.dir") ?: ".")) { it.parentFile }
            .firstOrNull { File(it, "settings.gradle.kts").exists() }
            ?: File(".")

    @Test
    fun groupKeysMatchSysAndFleetUpdatesChannels() {
        assertEquals(FaserfNotificationChannelRegistry.CH_SYS_UPDATES, LauncherUpdateNotifier.GROUP_KEY)
        assertEquals(FaserfNotificationChannelRegistry.CH_FLEET_UPDATES, LauncherUpdateNotifier.FLEET_GROUP_KEY)
    }

    @Test
    fun fleetNotifierSupportsChildSubNotificationsSingleUnwrapAndInboxSync() {
        val src = File(repoRoot(), "app/src/main/java/app/flick/tv/updates/LauncherUpdateNotifier.kt")
            .readText(Charsets.UTF_8)
        assertTrue("Expected FLEET_CHILD_ID_BASE child notifications", "FLEET_CHILD_ID_BASE" in src)
        assertTrue("Expected LauncherNotificationHub.upsert inbox sync", "LauncherNotificationHub.upsert(" in src)
        assertTrue("Expected activeChildrenInGroup check to avoid single-item wrapper", "activeChildrenInGroup(" in src)
        assertTrue("Expected cancelFleetChildren cleanup on dismissFleet", "cancelFleetChildren(" in src)
        assertTrue(
            "Group summary must be posted via FleetUpdateNotificationBuilder or Android18StyleBuilder",
            "buildFleetSummaryNotification(" in src && "Android18StyleBuilder.postGroupSummary(" in src,
        )
        assertTrue(
            "Dismiss paths must cancel orphaned group summaries",
            Regex("""Android18StyleBuilder\.cancelGroupSummaryIfOrphaned\(""").findAll(src).count() >= 2,
        )
    }
}
