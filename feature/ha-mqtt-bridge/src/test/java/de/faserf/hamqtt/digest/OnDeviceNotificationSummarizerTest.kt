// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OnDeviceNotificationSummarizerTest {
    @Test
    fun summarizesSnapchatContactBurstDeterministically() = runTest {
        val items = listOf(
            CapturedNotificationItem(
                id = "1", key = "k1", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "Anna", title = "Anna", text = "Hat dir einen Snap gesendet",
                timestampMs = 3_000L, category = NotificationDigestCategory.MESSAGING,
                snapchatType = SnapchatEventType.SNAP, count = 3, isSilenced = true,
            ),
            CapturedNotificationItem(
                id = "2", key = "k2", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "Anna", title = "Anna", text = "Hat dir eine Nachricht gesendet",
                timestampMs = 2_000L, category = NotificationDigestCategory.MESSAGING,
                snapchatType = SnapchatEventType.CHAT, count = 1, isSilenced = true,
            ),
            CapturedNotificationItem(
                id = "3", key = "k3", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "Max", title = "Max", text = "New Snap",
                timestampMs = 1_000L, category = NotificationDigestCategory.MESSAGING,
                snapchatType = SnapchatEventType.SNAP, count = 2, isSilenced = true,
            ),
        )
        val summaryDe = HeuristicDigestSummarizer(isGermanProvider = { true }).summarize("snapchat:direct", items)
        assertEquals(6, summaryDe.itemCount)
        assertEquals("Snapchat · 6 von 2 Kontakten", summaryDe.headline)
        assertTrue(summaryDe.summaryText.contains("Anna (3 Snaps, 1 Chat)"))
        assertTrue(summaryDe.summaryText.contains("Max (2 Snaps)"))
        assertEquals(DigestClusterSummary.ENGINE_HEURISTIC, summaryDe.usedAiEngine)

        val summaryEn = HeuristicDigestSummarizer(isGermanProvider = { false }).summarize("snapchat:direct", items)
        assertEquals("Snapchat · 6 from 2 contacts", summaryEn.headline)
        assertTrue(summaryEn.summaryText.contains("Anna (3 Snaps, 1 Chat)"))
    }

    @Test
    fun formatsSingleDirectAndNoiseWithCorrectGrammarAndLocale() = runTest {
        val singleDirect = listOf(
            CapturedNotificationItem(
                id = "d1", key = "kd1", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "CEOs", title = "CEOs", text = "",
                timestampMs = 1_000L, category = NotificationDigestCategory.MESSAGING,
                snapchatType = SnapchatEventType.OTHER, count = 1, isSilenced = true,
            ),
        )
        val directEn = HeuristicDigestSummarizer(isGermanProvider = { false }).summarize("snapchat:direct", singleDirect)
        assertEquals("Snapchat · 1 message", directEn.headline)
        assertEquals("CEOs (1 new)", directEn.summaryText)

        val directDe = HeuristicDigestSummarizer(isGermanProvider = { true }).summarize("snapchat:direct", singleDirect)
        assertEquals("Snapchat · 1 Nachricht", directDe.headline)
        assertEquals("CEOs (1 neu)", directDe.summaryText)

        val singleNoise = listOf(
            CapturedNotificationItem(
                id = "n1", key = "kn1", packageName = "com.snapchat.android", appLabel = "Snapchat",
                sender = "Snapchat", title = "Memories", text = "On this day",
                timestampMs = 1_000L, category = NotificationDigestCategory.SOCIAL_NOISE,
                snapchatType = SnapchatEventType.MEMORY, count = 1, isSilenced = true,
            ),
        )
        val noiseEn = HeuristicDigestSummarizer(isGermanProvider = { false }).summarize("snapchat:noise", singleNoise)
        assertEquals("Snapchat · 1 update", noiseEn.headline)
        assertEquals("1 memory", noiseEn.summaryText)

        val noiseDe = HeuristicDigestSummarizer(isGermanProvider = { true }).summarize("snapchat:noise", singleNoise)
        assertEquals("Snapchat · 1 Hinweis", noiseDe.headline)
        assertEquals("1 Erinnerung", noiseDe.summaryText)
    }

    @Test
    fun usesAiBackendWhenAvailableAndFallsBackWhenUnavailable() = runTest {
        val items = (1..3).map { i ->
            CapturedNotificationItem(
                id = "$i", key = "k$i", packageName = "com.whatsapp", appLabel = "WhatsApp",
                sender = "Team", title = "Team",
                text = "Dies ist eine etwas längere Nachricht Nummer $i für den On-Device Zusammenfassungstest.",
                timestampMs = i * 1_000L, category = NotificationDigestCategory.MESSAGING,
            )
        }
        val fakeAi = object : OnDeviceAiTextSummarizer {
            override val engineId = DigestClusterSummary.ENGINE_GEMINI_NANO
            override suspend fun isAvailable() = true
            override suspend fun summarizeBullets(promptText: String) = "Team hat 3 Status-Updates geteilt."
        }
        val aiSummary = TieredOnDeviceSummarizer(aiSummarizer = fakeAi).summarize("com.whatsapp:messaging", items)
        assertEquals(DigestClusterSummary.ENGINE_GEMINI_NANO, aiSummary.usedAiEngine)
        assertEquals("Team hat 3 Status-Updates geteilt.", aiSummary.summaryText)

        val unavailableAi = object : OnDeviceAiTextSummarizer {
            override val engineId = DigestClusterSummary.ENGINE_GEMINI_NANO
            override suspend fun isAvailable() = false
            override suspend fun summarizeBullets(promptText: String): String? = null
        }
        val fallbackSummary = TieredOnDeviceSummarizer(aiSummarizer = unavailableAi).summarize("com.whatsapp:messaging", items)
        assertEquals(DigestClusterSummary.ENGINE_HEURISTIC, fallbackSummary.usedAiEngine)
    }
}
