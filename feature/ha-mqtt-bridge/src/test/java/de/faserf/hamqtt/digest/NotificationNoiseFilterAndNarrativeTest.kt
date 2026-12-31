// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationNoiseFilterAndNarrativeTest {
    @Test
    fun filtersBackgroundSyncAndCheckingNoiseEnAndDe() {
        assertTrue(
            NotificationNoiseFilter.isBackgroundNoise(
                packageName = "org.thoughtcrime.securesms",
                appLabel = "Signal",
                title = "Signal",
                text = "Checking for messages...",
                channelId = "messages_checking",
                isOngoing = true,
            ),
        )
        assertTrue(
            NotificationNoiseFilter.isBackgroundNoise(
                packageName = "com.whatsapp",
                appLabel = "WhatsApp",
                title = "WhatsApp",
                text = "Nachrichten werden abgerufen…",
                isOngoing = true,
            ),
        )
        assertTrue(
            NotificationNoiseFilter.isBackgroundNoise(
                packageName = "org.telegram.messenger",
                appLabel = "Telegram",
                title = "Telegram",
                text = "Waiting for network",
                isOngoing = false,
            ),
        )
    }

    @Test
    fun keepsRealMessagesAndAlerts() {
        assertFalse(
            NotificationNoiseFilter.isBackgroundNoise(
                packageName = "org.thoughtcrime.securesms",
                appLabel = "Signal",
                title = "Alex",
                text = "Are we still meeting at 19:00?",
                channelId = "messages_direct",
                isOngoing = false,
            ),
        )
        assertFalse(
            NotificationNoiseFilter.isBackgroundNoise(
                packageName = "io.homeassistant.companion.android",
                appLabel = "Home Assistant",
                title = "Front Door",
                text = "Motion detected at driveway",
                channelId = "alerts",
                isOngoing = false,
            ),
        )
    }

    @Test
    fun narrativeSummaryPrioritizesVipAndMessagesWithFallback() = runTest {
        val fakeAi = object : OnDeviceAiTextSummarizer {
            override val engineId: String = DigestClusterSummary.ENGINE_GEMINI_NANO
            override suspend fun isAvailable(): Boolean = false
            override suspend fun summarizeBullets(promptText: String): String? = null
        }
        val summarizer = TieredOnDeviceSummarizer(aiSummarizer = fakeAi, aiEnabledProvider = { true })
        val clusters = listOf(
            DigestClusterSummary(
                clusterKey = "promo:1",
                packageName = "de.mydealz",
                appLabel = "MyDealz",
                category = NotificationDigestCategory.PROMO_SHOPPING_NEWS,
                headline = "MyDealz · 5",
                summaryText = "Flash sale",
                itemCount = 5,
                latestTimestampMs = 100L,
            ),
            DigestClusterSummary(
                clusterKey = "ha:vip",
                packageName = "io.homeassistant.companion.android",
                appLabel = "Home Assistant",
                category = NotificationDigestCategory.PRIORITY_VIP,
                headline = "Doorbell",
                summaryText = "Front door",
                itemCount = 1,
                latestTimestampMs = 200L,
            ),
            DigestClusterSummary(
                clusterKey = "tg:msg",
                packageName = "org.telegram.messenger",
                appLabel = "Telegram",
                category = NotificationDigestCategory.MESSAGING,
                headline = "Telegram · 3",
                summaryText = "Hermes",
                senderBreakdown = mapOf("Alex" to 2, "Hermes" to 1),
                itemCount = 3,
                latestTimestampMs = 300L,
            ),
        )
        val result = summarizer.summarizeOverallDigest(clusters, isDe = false)
        assertEquals(DigestClusterSummary.ENGINE_HEURISTIC, result.engineId)
        assertTrue(result.narrativeText.contains("Priority: Home Assistant"))
        assertTrue(result.narrativeText.contains("3 new messages"))
        assertEquals("ha:vip", result.topClusters.first().clusterKey)
    }
}
