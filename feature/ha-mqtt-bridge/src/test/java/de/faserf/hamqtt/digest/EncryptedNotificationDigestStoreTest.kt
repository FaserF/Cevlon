// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EncryptedNotificationDigestStoreTest {
    @Test
    fun persistsEncryptedAndPrunesAfter24Hours() {
        var nowMs = 100_000_000L
        val backend = EncryptedNotificationDigestStore.AesGcmInMemoryStorage()
        val store = EncryptedNotificationDigestStore(backend, clockMs = { nowMs })

        val oldItem = CapturedNotificationItem(
            id = "old", key = "k_old", packageName = "com.snapchat.android", appLabel = "Snapchat",
            sender = "Max", title = "Max", text = "Snap", timestampMs = nowMs - 25L * 3_600_000L,
            category = NotificationDigestCategory.MESSAGING, snapchatType = SnapchatEventType.SNAP,
        )
        val freshItem = oldItem.copy(id = "fresh", key = "k_fresh", timestampMs = nowMs - 60_000L)

        store.record(oldItem)
        store.record(freshItem)

        val snapshot = store.items.value
        assertEquals(1, snapshot.size)
        assertEquals("fresh", snapshot.first().id)

        // Advance time beyond 24h TTL and verify prune.
        nowMs += 25L * 3_600_000L
        assertTrue(store.pruneExpiredNow().isEmpty())
    }

    @Test
    fun deduplicatesRepeatedIdenticalAlertsAndPersistsModes() {
        val nowMs = 10_000_000L
        val backend = EncryptedNotificationDigestStore.AesGcmInMemoryStorage()
        val store = EncryptedNotificationDigestStore(backend, clockMs = { nowMs })

        val item = CapturedNotificationItem(
            id = "a", key = "k1", packageName = "com.snapchat.android", appLabel = "Snapchat",
            sender = "Anna", title = "Anna", text = "Hat dir einen Snap gesendet",
            timestampMs = nowMs, category = NotificationDigestCategory.MESSAGING, snapchatType = SnapchatEventType.SNAP,
        )
        store.record(item)
        store.record(item.copy(id = "b", key = "k2", timestampMs = nowMs + 5_000L))

        assertEquals(1, store.items.value.size)
        assertEquals(2, store.items.value.first().count)

        assertEquals(AppShadeMode.REPLACE_WITH_DIGEST, store.config.value.modeFor("com.snapchat.android"))
        store.setAppShadeMode("com.instagram.android", AppShadeMode.SILENT_HUB_ONLY)
        assertEquals(AppShadeMode.SILENT_HUB_ONLY, store.config.value.modeFor("com.instagram.android"))
    }

    @Test
    fun collapsesLiveUpdatesByKeyAndFiltersPendingSummary() {
        val nowMs = 50_000_000L
        val backend = EncryptedNotificationDigestStore.AesGcmInMemoryStorage()
        val store = EncryptedNotificationDigestStore(backend, clockMs = { nowMs })

        // Ticking alarm sharing the same sbn.key must stay count 1.
        val alarm = CapturedNotificationItem(
            id = "al1", key = "clock_alarm_1", packageName = "com.google.android.deskclock", appLabel = "Clock",
            sender = "Clock", title = "Upcoming alarm", text = "In 10 min",
            timestampMs = nowMs, category = NotificationDigestCategory.PRIORITY_VIP, isSilenced = false,
        )
        store.record(alarm)
        store.record(alarm.copy(id = "al2", text = "In 9 min", timestampMs = nowMs + 60_000L))
        assertEquals(1, store.items.value.count { it.packageName == "com.google.android.deskclock" })
        assertEquals(1, store.items.value.first { it.key == "clock_alarm_1" }.count)

        // Silenced messaging alert IS included in pendingForSummary; VIP & passive mirror are excluded.
        val heldMsg = CapturedNotificationItem(
            id = "tg1", key = "tg_chat_1", packageName = "org.telegram.messenger", appLabel = "Telegram",
            sender = "Max", title = "Max", text = "Hello",
            timestampMs = nowMs + 10_000L, category = NotificationDigestCategory.MESSAGING, isSilenced = true,
        )
        val passiveMsg = heldMsg.copy(id = "p1", key = "passive_1", isSilenced = false)
        store.record(heldMsg)
        store.record(passiveMsg)

        val pending = store.pendingForSummary(nowMs + 70_000L)
        assertEquals(1, pending.size)
        assertEquals("tg1", pending.single().id)

        // After flush watermark, already-summarized items are never re-included.
        store.markSummaryFlushed(pending.map { it.id }.toSet(), flushedAtMs = nowMs + 80_000L)
        assertTrue(store.pendingForSummary(nowMs + 90_000L).isEmpty())
    }
}
