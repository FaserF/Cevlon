// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.app.Notification
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationIntegrityFilterTest {
    @Test
    fun ignoresAndroidRankerAutoGroupSummary() {
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 0,
                tag = "ranker_group",
                groupKey = "ranker_group",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
    }

    @Test
    fun ignoresOemAutoGroupSummaryWithSystemIds() {
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 0,
                tag = null,
                groupKey = null,
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 1,
                tag = null,
                groupKey = "routines:summary",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = Int.MAX_VALUE,
                tag = null,
                groupKey = "routines:summary",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 0,
                tag = "10234",
                groupKey = "wellbeing",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 1,
                tag = null,
                groupKey = "auto_silent",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = Int.MAX_VALUE,
                tag = "auto_silent",
                groupKey = null,
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
    }

    @Test
    fun ignoresAndroidAutoGroupSummaryFlag() {
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 42,
                tag = null,
                groupKey = "auto_silent",
                flags = Notification.FLAG_GROUP_SUMMARY or LauncherNotificationListenerService.FLAG_AUTOGROUP_SUMMARY,
            ),
        )
        assertFalse(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 42,
                tag = null,
                groupKey = "auto_silent",
                flags = LauncherNotificationListenerService.FLAG_AUTOGROUP_SUMMARY,
            ),
        )
    }

    @Test
    fun ignoresAndroidRankerBundleAutoGroupSummary() {
        assertTrue(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 1,
                tag = "ranker_bundle",
                groupKey = "ranker_bundle",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
    }

    @Test
    fun doesNotIgnoreAppOwnedGroupSummary() {
        assertFalse(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = "wellbeing".hashCode(),
                tag = "group:wellbeing",
                groupKey = "wellbeing",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
        assertFalse(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 0,
                tag = "group:wellbeing",
                groupKey = "wellbeing",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
        assertFalse(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 1,
                tag = "group:auto_silent",
                groupKey = "auto_silent",
                flags = Notification.FLAG_GROUP_SUMMARY,
            ),
        )
    }

    @Test
    fun doesNotIgnoreNonSummaryNotification() {
        assertFalse(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 0,
                tag = null,
                groupKey = null,
                flags = 0,
            ),
        )
        assertFalse(
            LauncherNotificationListenerService.isSystemAutoGroupSummary(
                notificationId = 0,
                tag = "ranker_group",
                groupKey = "ranker_group",
                flags = 0,
            ),
        )
    }
}
