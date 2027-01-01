// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationDigestFocusPreservationTest {
    @Test
    fun passiveMirrorMessengerNeverCancelledDuringFocusByDefault() {
        assertFalse(
            NotificationDigestCoordinator.shouldCancelFromShade(
                category = NotificationDigestCategory.MESSAGING,
                mode = AppShadeMode.PASSIVE_MIRROR,
                heldByFocus = true,
                cancelShadeDuringFocus = false,
            ),
        )
        assertFalse(
            NotificationDigestCoordinator.shouldCancelFromShade(
                category = NotificationDigestCategory.SOCIAL_NOISE,
                mode = AppShadeMode.PASSIVE_MIRROR,
                heldByFocus = true,
                cancelShadeDuringFocus = false,
            ),
        )
    }

    @Test
    fun explicitCancelShadeDuringFocusOptInRespectsSetting() {
        assertTrue(
            NotificationDigestCoordinator.shouldCancelFromShade(
                category = NotificationDigestCategory.MESSAGING,
                mode = AppShadeMode.PASSIVE_MIRROR,
                heldByFocus = true,
                cancelShadeDuringFocus = true,
            ),
        )
        assertFalse(
            NotificationDigestCoordinator.shouldCancelFromShade(
                category = NotificationDigestCategory.PRIORITY_VIP,
                mode = AppShadeMode.PASSIVE_MIRROR,
                heldByFocus = true,
                cancelShadeDuringFocus = true,
            ),
        )
    }

    @Test
    fun replaceWithDigestStillCancelsNonVipOnly() {
        assertTrue(
            NotificationDigestCoordinator.shouldCancelFromShade(
                category = NotificationDigestCategory.SOCIAL_NOISE,
                mode = AppShadeMode.REPLACE_WITH_DIGEST,
                heldByFocus = false,
                cancelShadeDuringFocus = false,
            ),
        )
        assertFalse(
            NotificationDigestCoordinator.shouldCancelFromShade(
                category = NotificationDigestCategory.PRIORITY_VIP,
                mode = AppShadeMode.REPLACE_WITH_DIGEST,
                heldByFocus = true,
                cancelShadeDuringFocus = true,
            ),
        )
    }

    @Test
    fun storePreservesDetailLinesActiveStateAndSingleItemRemoval() {
        val nowMs = 20_000_000L
        val backend = EncryptedNotificationDigestStore.AesGcmInMemoryStorage()
        val store = EncryptedNotificationDigestStore(backend, clockMs = { nowMs })

        val msg1 = CapturedNotificationItem(
            id = "tg_1",
            key = "org.telegram:1",
            packageName = "org.telegram.messenger",
            appLabel = "Telegram",
            sender = "Hermes",
            title = "Hermes",
            text = "Release published",
            timestampMs = nowMs,
            category = NotificationDigestCategory.MESSAGING,
            subText = "Bot Channel",
            conversationTitle = "Hermes Releases",
            detailLines = listOf("Hermes: Build #42 green"),
            activeInShade = true,
            heldByFocus = true,
            isSilenced = false,
        )
        store.record(msg1)
        store.record(
            msg1.copy(
                id = "tg_1_upd",
                timestampMs = nowMs + 5_000L,
                text = "Tag pushed",
                detailLines = listOf("Hermes: Tag pushed"),
            ),
        )

        val stored = store.items.value.single()
        assertEquals("tg_1", stored.id)
        assertEquals("Bot Channel", stored.subText)
        assertEquals("Hermes Releases", stored.conversationTitle)
        assertEquals(listOf("Hermes: Build #42 green", "Hermes: Tag pushed"), stored.detailLines)
        assertTrue(stored.activeInShade)
        assertTrue(stored.heldByFocus)
        assertEquals(1, store.pendingForSummary(nowMs + 10_000L).size)

        store.markRemovedByKey("org.telegram:1")
        assertFalse(store.items.value.single().activeInShade)

        val removed = store.removeItemById("tg_1")
        assertNotNull(removed)
        assertTrue(store.items.value.isEmpty())
    }

    @Test
    fun narrativeGrammarUsesCorrectSingularAndPluralEnAndDe() = runTest {
        val oneMsgOneApp = listOf(
            DigestClusterSummary(
                clusterKey = "tg:msg",
                packageName = "org.telegram.messenger",
                appLabel = "Telegram",
                category = NotificationDigestCategory.MESSAGING,
                headline = "Telegram",
                summaryText = "Hello",
                senderBreakdown = mapOf("Hermes" to 1),
                itemCount = 1,
                latestTimestampMs = 100L,
            ),
            DigestClusterSummary(
                clusterKey = "reddit:soc",
                packageName = "com.reddit.frontpage",
                appLabel = "Reddit",
                category = NotificationDigestCategory.SOCIAL_NOISE,
                headline = "Reddit",
                summaryText = "New post",
                itemCount = 1,
                latestTimestampMs = 90L,
            ),
        )
        val en = DigestNarrativeSummary.fallbackFrom(oneMsgOneApp, isDe = false).narrativeText
        assertTrue("Expected singular EN message text, got: $en", en.contains("1 new message (Hermes)."))
        assertTrue("Expected singular EN update/app text, got: $en", en.contains("Plus 1 quiet update across 1 app."))

        val de = DigestNarrativeSummary.fallbackFrom(oneMsgOneApp, isDe = true).narrativeText
        assertTrue("Expected singular DE message text, got: $de", de.contains("1 neue Nachricht (Hermes)."))
        assertTrue("Expected singular DE update/app text, got: $de", de.contains("Plus 1 ruhiger Hinweis aus 1 App."))
    }
}
