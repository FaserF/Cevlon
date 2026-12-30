// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.updates

import de.faserf.notify.android.FaserfNotificationChannelRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Prevents Android from synthesizing empty id=0 autogroup summary notifications on
 * [FaserfNotificationChannelRegistry.CH_SYS_UPDATES] when multiple update notices are posted.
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
    fun allUpdateNotificationsJoinGroupedChannelWithExplicitSummaryAndCleanup() {
        val src = File(repoRoot(), "app/src/main/java/app/flick/tv/updates/LauncherUpdateNotifier.kt")
            .readText(Charsets.UTF_8)
        val notifyCount = Regex("""\bnm\.notify\(""").findAll(src).count()
        val setGroupCount = Regex("""\.setGroup\((GROUP_KEY|FLEET_GROUP_KEY)\)""").findAll(src).count()
        val summaryPostCount =
            (Regex("""\bpostUpdatesGroupSummary\(""").findAll(src).count() - 1) +
                (Regex("""\bpostFleetGroupSummary\(""").findAll(src).count() - 1)

        assertEquals("Expected 3 nm.notify calls in LauncherUpdateNotifier", 3, notifyCount)
        assertEquals("Every update notification must join GROUP_KEY or FLEET_GROUP_KEY", notifyCount, setGroupCount)
        assertEquals("Every notify call must post the non-empty group summary", notifyCount, summaryPostCount)
        assertTrue(
            "Group summary must be posted via Android18StyleBuilder.postGroupSummary",
            "Android18StyleBuilder.postGroupSummary(" in src,
        )
        assertTrue(
            "Dismiss paths must cancel orphaned group summaries",
            Regex("""Android18StyleBuilder\.cancelGroupSummaryIfOrphaned\(""").findAll(src).count() >= 3,
        )
    }
}
