// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.digest

import de.faserf.common.FaserfLogger
import kotlinx.coroutines.withTimeoutOrNull

/** Contract for 100% on-device notification cluster summarization. */
interface OnDeviceSummarizer {
    suspend fun summarize(clusterKey: String, items: List<CapturedNotificationItem>): DigestClusterSummary
}

/** Optional AI backend abstraction (Gemini Nano via ML Kit GenAI / AICore on Pixel 10). */
interface OnDeviceAiTextSummarizer {
    val engineId: String
    suspend fun isAvailable(): Boolean
    suspend fun summarizeBullets(promptText: String): String?
}

/**
 * Deterministic, zero-latency Kotlin summarizer used everywhere (unit tests, non-Pixel devices,
 * small clusters, or whenever AICore/Gemini Nano is unavailable).
 */
class HeuristicDigestSummarizer(
    private val isGermanProvider: () -> Boolean = { java.util.Locale.getDefault().language.equals("de", ignoreCase = true) },
) : OnDeviceSummarizer {
    override suspend fun summarize(
        clusterKey: String,
        items: List<CapturedNotificationItem>,
    ): DigestClusterSummary {
        require(items.isNotEmpty()) { "items must not be empty" }
        val isDe = isGermanProvider()
        val sorted = items.sortedByDescending { it.timestampMs }
        val latest = sorted.first()
        val totalCount = sorted.sumOf { it.count.coerceAtLeast(1) }
        val isSnapchat = SnapchatNotificationClassifier.isSnapchat(latest.packageName)
        val senderCounts = LinkedHashMap<String, Int>()
        for (it in sorted) {
            val sender = it.sender.ifBlank { it.title.ifBlank { it.appLabel } }
            senderCounts[sender] = (senderCounts[sender] ?: 0) + it.count.coerceAtLeast(1)
        }

        val noiseCount = sorted.filter { it.snapchatType?.isLowValueNoise == true }.sumOf { it.count.coerceAtLeast(1) }
        val headline = buildHeadline(latest, clusterKey, totalCount, senderCounts.size, isSnapchat, isDe)
        val summaryText = buildSummaryText(sorted, totalCount, senderCounts, isSnapchat, clusterKey, isDe)
        val previewBody = buildPreviewBody(sorted, senderCounts, isSnapchat, clusterKey, isDe)
        val previewLines = buildPreviewLines(sorted, isSnapchat, isDe)

        return DigestClusterSummary(
            clusterKey = clusterKey,
            packageName = latest.packageName,
            appLabel = if (isSnapchat) "Snapchat" else latest.appLabel,
            category = latest.category,
            headline = headline,
            summaryText = summaryText,
            previewBody = previewBody,
            itemCount = totalCount,
            noiseCount = noiseCount,
            senderBreakdown = senderCounts,
            previewLines = previewLines,
            latestTimestampMs = latest.timestampMs,
            latestKey = latest.key,
            isSilenced = sorted.any { it.isSilenced },
            usedAiEngine = DigestClusterSummary.ENGINE_HEURISTIC,
        )
    }

    private fun buildHeadline(
        latest: CapturedNotificationItem,
        clusterKey: String,
        totalCount: Int,
        senderCount: Int,
        isSnapchat: Boolean,
        isDe: Boolean,
    ): String = when {
        clusterKey == "snapchat:noise" -> if (isDe) {
            "Snapchat · $totalCount ${if (totalCount == 1) "Hinweis" else "Hinweise"}"
        } else {
            "Snapchat · $totalCount ${if (totalCount == 1) "update" else "updates"}"
        }
        clusterKey == "snapchat:direct" -> when {
            totalCount == 1 -> if (isDe) "Snapchat · 1 Nachricht" else "Snapchat · 1 message"
            senderCount == 1 -> if (isDe) "Snapchat · $totalCount Nachrichten" else "Snapchat · $totalCount messages"
            else -> if (isDe) {
                "Snapchat · $totalCount von $senderCount Kontakten"
            } else {
                "Snapchat · $totalCount from $senderCount contacts"
            }
        }
        isSnapchat -> if (totalCount > 1) "Snapchat · $totalCount" else "Snapchat"
        totalCount > 1 -> "${latest.appLabel} · $totalCount"
        else -> latest.appLabel
    }

    private fun buildSummaryText(
        sorted: List<CapturedNotificationItem>,
        totalCount: Int,
        senderCounts: Map<String, Int>,
        isSnapchat: Boolean,
        clusterKey: String,
        isDe: Boolean,
    ): String {
        if (clusterKey == "snapchat:noise") {
            val typeCounts = sorted.groupingBy { it.snapchatType ?: SnapchatEventType.OTHER }
                .fold(0) { acc, item -> acc + item.count.coerceAtLeast(1) }
            return typeCounts.entries.joinToString(" · ") { (type, c) -> snapLabel(type, c, isDe) }
        }
        if (isSnapchat) {
            val bySender = sorted.groupBy { it.sender.ifBlank { "Snapchat" } }
            val parts = bySender.entries.take(3).map { (sender, list) ->
                val snaps = list.filter { it.snapchatType == SnapchatEventType.SNAP }.sumOf { it.count.coerceAtLeast(1) }
                val chats = list.filter { it.snapchatType == SnapchatEventType.CHAT }.sumOf { it.count.coerceAtLeast(1) }
                val detail = buildList {
                    if (snaps > 0) add("$snaps ${if (snaps == 1) "Snap" else "Snaps"}")
                    if (chats > 0) add("$chats ${if (chats == 1) "Chat" else "Chats"}")
                }.joinToString(", ").ifBlank {
                    val count = list.sumOf { it.count.coerceAtLeast(1) }
                    if (isDe) "$count neu" else "$count new"
                }
                "$sender ($detail)"
            }
            val extra = if (bySender.size > 3) {
                if (isDe) " +${bySender.size - 3} weitere" else " +${bySender.size - 3} more"
            } else {
                ""
            }
            return parts.joinToString(", ") + extra
        }
        if (senderCounts.size > 1) {
            val top = senderCounts.entries.take(3).joinToString(", ") { (k, v) ->
                if (v > 1) "$k ($v)" else k
            }
            val extra = if (senderCounts.size > 3) " +${senderCounts.size - 3}" else ""
            return "$top$extra"
        }
        val latest = sorted.first()
        val preview = latest.text.ifBlank { latest.title }.trim()
        return preview.ifBlank { latest.appLabel }
    }

    /** Clean, count-free preview snippet designed to pair with a bold app header + single badge count. */
    private fun buildPreviewBody(
        sorted: List<CapturedNotificationItem>,
        senderCounts: Map<String, Int>,
        isSnapchat: Boolean,
        clusterKey: String,
        isDe: Boolean,
    ): String {
        if (clusterKey == "snapchat:noise") {
            val typeCounts = sorted.groupingBy { it.snapchatType ?: SnapchatEventType.OTHER }
                .fold(0) { acc, item -> acc + item.count.coerceAtLeast(1) }
            return typeCounts.entries.joinToString(" · ") { (type, c) -> snapLabel(type, c, isDe) }
        }
        if (isSnapchat) {
            val senders = sorted.map { it.sender.ifBlank { "Snapchat" } }.distinct()
            val top = senders.take(2).joinToString(", ")
            val extra = if (senders.size > 2) " +${senders.size - 2}" else ""
            return "$top$extra"
        }
        val latest = sorted.first()
        if (senderCounts.size > 1) {
            val top = senderCounts.keys.take(2).joinToString(", ")
            val extra = if (senderCounts.size > 2) " +${senderCounts.size - 2}" else ""
            return "$top$extra"
        }
        val rawTitle = latest.title.trim()
        val rawText = latest.text.trim()
        return when {
            rawText.isNotBlank() && !rawText.equals(latest.appLabel, ignoreCase = true) -> rawText.take(90)
            rawTitle.isNotBlank() && !rawTitle.equals(latest.appLabel, ignoreCase = true) -> rawTitle.take(90)
            else -> latest.appLabel
        }
    }

    private fun buildPreviewLines(
        sorted: List<CapturedNotificationItem>,
        isSnapchat: Boolean,
        isDe: Boolean,
    ): List<String> = buildList {
        for (item in sorted) {
            if (size >= MAX_PREVIEW_LINES) break
            val prefix = if (isSnapchat && item.snapchatType != null) {
                "${item.sender.ifBlank { "Snapchat" }} (${snapShortType(item.snapchatType, isDe)})"
            } else {
                item.conversationTitle.ifBlank { item.sender.ifBlank { item.title.ifBlank { item.appLabel } } }
            }
            val suffix = if (item.count > 1) " ×${item.count}" else ""
            if (item.detailLines.isNotEmpty()) {
                item.detailLines.takeLast(3).forEach { detail ->
                    if (size < MAX_PREVIEW_LINES) {
                        val clean = detail.trim().take(MAX_PREVIEW_LINE_CHARS)
                        add(if (clean.startsWith(prefix, ignoreCase = true) || clean.contains(": ")) "$clean$suffix" else "$prefix: $clean$suffix")
                    }
                }
            } else {
                val body = item.text.trim()
                if (body.isNotBlank() && !body.equals(prefix, ignoreCase = true)) {
                    add("$prefix: ${body.take(MAX_PREVIEW_LINE_CHARS)}$suffix")
                } else {
                    add("$prefix$suffix")
                }
            }
        }
    }

    private fun snapLabel(type: SnapchatEventType, count: Int, isDe: Boolean): String = when (type) {
        SnapchatEventType.STORY -> "$count ${if (count == 1) "Story" else "Stories"}"
        SnapchatEventType.MEMORY -> if (isDe) {
            "$count ${if (count == 1) "Erinnerung" else "Erinnerungen"}"
        } else {
            "$count ${if (count == 1) "memory" else "memories"}"
        }
        SnapchatEventType.STREAK -> "$count ${if (count == 1) "Streak" else "Streaks"}"
        SnapchatEventType.FRIEND_SUGGESTION -> if (isDe) {
            "$count ${if (count == 1) "Vorschlag" else "Vorschläge"}"
        } else {
            "$count ${if (count == 1) "suggestion" else "suggestions"}"
        }
        SnapchatEventType.PROMO -> if (isDe) {
            "$count ${if (count == 1) "Promo" else "Promos"}"
        } else {
            "$count ${if (count == 1) "promo" else "promos"}"
        }
        SnapchatEventType.SNAP -> "$count ${if (count == 1) "Snap" else "Snaps"}"
        SnapchatEventType.CHAT -> "$count ${if (count == 1) "Chat" else "Chats"}"
        else -> if (isDe) {
            "$count ${if (count == 1) "Hinweis" else "Hinweise"}"
        } else {
            "$count ${if (count == 1) "update" else "updates"}"
        }
    }

    private fun snapShortType(type: SnapchatEventType, isDe: Boolean): String = when (type) {
        SnapchatEventType.SNAP -> "Snap"
        SnapchatEventType.CHAT -> "Chat"
        SnapchatEventType.STORY -> "Story"
        SnapchatEventType.MEMORY -> if (isDe) "Erinnerung" else "Memory"
        SnapchatEventType.STREAK -> "Streak"
        SnapchatEventType.FRIEND_SUGGESTION -> if (isDe) "Vorschlag" else "Suggestion"
        SnapchatEventType.PROMO -> "Promo"
        SnapchatEventType.TYPING -> if (isDe) "Tippt" else "Typing"
        SnapchatEventType.OTHER -> "Info"
    }

    companion object {
        const val MAX_PREVIEW_LINES = 8
        const val MAX_PREVIEW_LINE_CHARS = 220
    }
}

/**
 * Reflection-safe adapter for Google ML Kit GenAI Summarization / AICore (Gemini Nano) on Pixel 10.
 *
 * Compiles and runs cleanly on every Android device & JVM test host without making AICore a hard
 * build dependency. Returns `null` whenever Gemini Nano is absent or unavailable.
 */
class MlKitGenAiSummarizerAdapter : OnDeviceAiTextSummarizer {
    override val engineId: String = DigestClusterSummary.ENGINE_GEMINI_NANO

    private val summarizationClass: Class<*>? by lazy {
        runCatching { Class.forName("com.google.mlkit.genai.summarization.Summarization") }.getOrNull()
    }

    override suspend fun isAvailable(): Boolean = summarizationClass != null

    override suspend fun summarizeBullets(promptText: String): String? {
        val clazz = summarizationClass ?: return null
        return runCatching {
            // Dynamically check feature status and invoke summarization when the optional ML Kit
            // GenAI artifact is bundled on supported Pixel 10 / AICore devices.
            val optionsBuilderClass = Class.forName("com.google.mlkit.genai.summarization.SummarizerOptions\$Builder")
            val optionsBuilder = optionsBuilderClass.getDeclaredConstructor().newInstance()
            val options = optionsBuilderClass.getMethod("build").invoke(optionsBuilder)
            val getClient = clazz.getMethod(
                "getClient",
                Class.forName("com.google.mlkit.genai.summarization.SummarizerOptions"),
            )
            val client = getClient.invoke(null, options) ?: return null
            val requestClass = Class.forName("com.google.mlkit.genai.summarization.SummarizationRequest")
            val reqBuilder = requestClass.getMethod("builder", String::class.java).invoke(null, promptText)
            val req = reqBuilder.javaClass.getMethod("build").invoke(reqBuilder)
            val future = client.javaClass.getMethod("runInference", requestClass).invoke(client, req)
            val result = future?.javaClass?.getMethod("get")?.invoke(future)
            result?.javaClass?.getMethod("getSummary")?.invoke(result)?.toString()?.trim()?.takeIf { it.isNotBlank() }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "ML Kit GenAI unavailable, falling back to heuristic: ${err.message}")
        }.getOrNull()
    }

    companion object {
        private const val TAG = "MlKitGenAiAdapter"
    }
}

/**
 * Staged 100% on-device summarizer: uses [OnDeviceAiTextSummarizer] (Gemini Nano / AICore) when
 * enabled, available, and the cluster has enough text to benefit, else falls back immediately to
 * [HeuristicDigestSummarizer].
 */
class TieredOnDeviceSummarizer(
    private val aiSummarizer: OnDeviceAiTextSummarizer = MlKitGenAiSummarizerAdapter(),
    private val heuristic: HeuristicDigestSummarizer = HeuristicDigestSummarizer(),
    private val aiEnabledProvider: () -> Boolean = { true },
    private val aiTimeoutMs: Long = DEFAULT_AI_TIMEOUT_MS,
) : OnDeviceSummarizer {
    override suspend fun summarize(
        clusterKey: String,
        items: List<CapturedNotificationItem>,
    ): DigestClusterSummary {
        val base = heuristic.summarize(clusterKey, items)
        if (!aiEnabledProvider()) return base
        val totalTextChars = items.sumOf { it.title.length + it.text.length }
        if (items.size < MIN_ITEMS_FOR_AI || totalTextChars < MIN_CHARS_FOR_AI) return base
        if (!aiSummarizer.isAvailable()) return base

        val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
        val prompt = buildString {
            appendLine(
                if (isDe) {
                    "Fasse diese Benachrichtigungen kurz auf Deutsch in 1-2 prägnanten Sätzen zusammen:"
                } else {
                    "Summarize these notifications concisely in 1-2 short English sentences:"
                },
            )
            items.sortedByDescending { it.timestampMs }.take(MAX_AI_INPUT_ITEMS).forEach { it ->
                append("- ").append(it.sender.ifBlank { it.appLabel }).append(": ").append(it.text.ifBlank { it.title }).appendLine()
            }
        }
        val aiSummary = withTimeoutOrNull(aiTimeoutMs) {
            runCatching { aiSummarizer.summarizeBullets(prompt) }.getOrNull()
        }?.trim()?.takeIf { it.isNotBlank() } ?: return base

        return base.copy(
            summaryText = aiSummary,
            previewBody = aiSummary,
            usedAiEngine = aiSummarizer.engineId,
        )
    }

    /** Generates a 2–3 sentence overall Focus Summary recap, prioritizing VIP & direct messages. */
    suspend fun summarizeOverallDigest(
        clusters: List<DigestClusterSummary>,
        isDe: Boolean,
    ): DigestNarrativeSummary {
        val ranked = clusters.sortedWith(
            compareBy<DigestClusterSummary> { it.category.sortOrder }
                .thenByDescending { it.itemCount }
                .thenByDescending { it.latestTimestampMs },
        )
        val fallback = DigestNarrativeSummary.fallbackFrom(ranked, isDe)
        if (!aiEnabledProvider() || ranked.isEmpty() || !aiSummarizer.isAvailable()) return fallback

        val prompt = buildString {
            appendLine(
                if (isDe) {
                    "Fasse diese zurückgehaltenen Benachrichtigungen in 2-3 sehr kurzen, hilfreichen Sätzen auf Deutsch zusammen. Nenne zuerst wichtige Personen/VIPs, ignoriere Hintergrundrauschen:"
                } else {
                    "Summarize these held notifications in 2-3 very short, helpful English sentences. Highlight important people/VIPs first and ignore background noise:"
                },
            )
            ranked.take(8).forEach { c ->
                append("- ").append(c.appLabel).append(" (").append(c.itemCount).append("): ")
                    .append(c.previewBody.ifBlank { c.summaryText }.take(140)).appendLine()
            }
        }
        val aiText = withTimeoutOrNull(aiTimeoutMs) {
            runCatching { aiSummarizer.summarizeBullets(prompt) }.getOrNull()
        }?.trim()?.takeIf { it.isNotBlank() } ?: return fallback

        return DigestNarrativeSummary(
            headline = fallback.headline,
            narrativeText = aiText,
            engineId = aiSummarizer.engineId,
            topClusters = ranked.take(4),
        )
    }

    companion object {
        const val MIN_ITEMS_FOR_AI = 3
        const val MIN_CHARS_FOR_AI = 120
        const val MAX_AI_INPUT_ITEMS = 12
        const val DEFAULT_AI_TIMEOUT_MS = 1_500L
    }
}

/** Structured overall Focus Summary narrative with priority-ranked cluster highlights. */
data class DigestNarrativeSummary(
    val headline: String,
    val narrativeText: String,
    val engineId: String,
    val topClusters: List<DigestClusterSummary>,
) {
    companion object {
        fun fallbackFrom(clusters: List<DigestClusterSummary>, isDe: Boolean): DigestNarrativeSummary {
            val ranked = clusters.sortedWith(
                compareBy<DigestClusterSummary> { it.category.sortOrder }
                    .thenByDescending { it.itemCount }
                    .thenByDescending { it.latestTimestampMs },
            )
            val total = ranked.sumOf { it.itemCount.coerceAtLeast(1) }
            val vip = ranked.filter { it.category == NotificationDigestCategory.PRIORITY_VIP }
            val msgs = ranked.filter { it.category == NotificationDigestCategory.MESSAGING }
            val others = ranked.filter {
                it.category != NotificationDigestCategory.PRIORITY_VIP &&
                    it.category != NotificationDigestCategory.MESSAGING
            }
            val sentences = buildList {
                if (vip.isNotEmpty()) {
                    val names = vip.take(2).joinToString(", ") { it.appLabel }
                    add(if (isDe) "Wichtig: $names." else "Priority: $names.")
                }
                if (msgs.isNotEmpty()) {
                    val topSenders = msgs.flatMap { c ->
                        c.senderBreakdown.keys.ifEmpty { listOf(c.appLabel) }
                    }.distinct().take(3)
                    val msgTotal = msgs.sumOf { it.itemCount.coerceAtLeast(1) }
                    val msgNoun = if (isDe) {
                        if (msgTotal == 1) "1 neue Nachricht" else "$msgTotal neue Nachrichten"
                    } else {
                        if (msgTotal == 1) "1 new message" else "$msgTotal new messages"
                    }
                    add("$msgNoun (${topSenders.joinToString(", ")}).")
                }
                if (others.isNotEmpty()) {
                    val otherTotal = others.sumOf { it.itemCount.coerceAtLeast(1) }
                    val appCount = others.size
                    add(
                        if (isDe) {
                            val updNoun = if (otherTotal == 1) "1 ruhiger Hinweis" else "$otherTotal ruhige Hinweise"
                            val appNoun = if (appCount == 1) "1 App" else "$appCount Apps"
                            "Plus $updNoun aus $appNoun."
                        } else {
                            val updNoun = if (otherTotal == 1) "1 quiet update" else "$otherTotal quiet updates"
                            val appNoun = if (appCount == 1) "1 app" else "$appCount apps"
                            "Plus $updNoun across $appNoun."
                        },
                    )
                }
            }
            val headline = if (isDe) "$total Hinweise zusammengefasst" else "$total held updates"
            val text = sentences.joinToString(" ").ifBlank { headline }
            return DigestNarrativeSummary(
                headline = headline,
                narrativeText = text,
                engineId = DigestClusterSummary.ENGINE_HEURISTIC,
                topClusters = ranked.take(4),
            )
        }
    }
}
