// SPDX-License-Identifier: MIT
package app.flick.tv.phone.ai

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.OfflineBolt
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.news.ArticleSummaryEngine
import de.faserf.common.news.ArticleSummaryResult
import de.faserf.common.news.SummarySource
import de.faserf.pixelai.AiExecutionTier
import de.faserf.pixelai.AiSummaryRequest
import de.faserf.pixelai.AiSummaryResult
import de.faserf.pixelai.GenAiDownloadState
import de.faserf.pixelai.GenAiModelStatus
import de.faserf.pixelai.GenAiTaskKind
import de.faserf.pixelai.HttpOmniRouteFallback
import de.faserf.pixelai.LocalAiEngine
import de.faserf.pixelai.OnDeviceNanoAdapter
import de.faserf.pixelai.OnDeviceSummaryCache
import de.faserf.pixelai.PixelAiCapabilityReport
import de.faserf.pixelai.PixelAiCoreRuntime
import de.faserf.pixelai.TensorG5HardwareProfile
import de.faserf.pixelai.TierReportingOnDeviceAdapter
import kotlinx.coroutines.flow.Flow
import java.util.Calendar
import java.util.concurrent.atomic.AtomicBoolean

internal enum class ProvenanceKind(val label: String) {
    NANO("Nano"),
    OFFLINE("Offline"),
    CLOUD("Cloud"),
}

internal fun provenanceForTier(tier: AiExecutionTier): ProvenanceKind = when (tier) {
    AiExecutionTier.ON_DEVICE_NPU_MANAGER,
    AiExecutionTier.ON_DEVICE_AICORE_NANO,
    -> ProvenanceKind.NANO
    AiExecutionTier.ON_DEVICE_HEURISTIC -> ProvenanceKind.OFFLINE
    AiExecutionTier.OMNIROUTE_FALLBACK -> ProvenanceKind.CLOUD
}

internal fun provenanceForSource(source: SummarySource): ProvenanceKind = when (source) {
    SummarySource.ON_DEVICE_NANO -> ProvenanceKind.NANO
    SummarySource.EXTRACTIVE_LOCAL,
    SummarySource.FAILED,
    -> ProvenanceKind.OFFLINE
    SummarySource.OMNIROUTE_AI,
    SummarySource.HERMES_AI,
    -> ProvenanceKind.CLOUD
}

internal fun tierToSummarySource(tier: AiExecutionTier): SummarySource = when (tier) {
    AiExecutionTier.ON_DEVICE_NPU_MANAGER,
    AiExecutionTier.ON_DEVICE_AICORE_NANO,
    -> SummarySource.ON_DEVICE_NANO
    AiExecutionTier.OMNIROUTE_FALLBACK -> SummarySource.OMNIROUTE_AI
    AiExecutionTier.ON_DEVICE_HEURISTIC -> SummarySource.EXTRACTIVE_LOCAL
}

internal fun summarySourceToTier(source: SummarySource): AiExecutionTier = when (source) {
    SummarySource.ON_DEVICE_NANO -> AiExecutionTier.ON_DEVICE_AICORE_NANO
    SummarySource.OMNIROUTE_AI,
    SummarySource.HERMES_AI,
    -> AiExecutionTier.OMNIROUTE_FALLBACK
    SummarySource.EXTRACTIVE_LOCAL,
    SummarySource.FAILED,
    -> AiExecutionTier.ON_DEVICE_HEURISTIC
}

/**
 * Process-scoped coordinator unifying on-device Gemini Nano (ML Kit GenAI / AICore),
 * 24h SHA-256 caching, thermal budgeting, and strictly opt-in OmniRoute fallback
 * across all launcher surfaces.
 */
class OnDeviceAiSummaryCoordinator private constructor(
    context: Context,
) {
    private val appContext = context.applicationContext
    val runtime: PixelAiCoreRuntime = PixelAiCoreRuntime(appContext)
    val cache: OnDeviceSummaryCache = OnDeviceSummaryCache.fromContext(appContext)
    private val wifiPrepareAttempted = AtomicBoolean(false)

    private val nanoAdapter: OnDeviceNanoAdapter = object : TierReportingOnDeviceAdapter {
        override fun lastExecutionTier(): AiExecutionTier = runtime.lastTier()
        override fun isAvailable(): Boolean = runtime.hasOnDeviceAccelerator()
        override suspend fun generate(request: AiSummaryRequest): Result<String> =
            runtime.generateOnDevice(request, GenAiTaskKind.SUMMARIZATION).map { it.first }
    }

    fun probeCapabilities(): PixelAiCapabilityReport = runtime.probeCapabilities()

    fun hardwareSummary(): String {
        val hw = runCatching { TensorG5HardwareProfile.probe(appContext) }.getOrNull()
        val cap = runtime.probeCapabilities()
        return buildString {
            append(cap.liteRtDelegate.name)
            append(" · ")
            append(cap.inferenceBudget.name)
            if (hw != null) {
                append(" · ").append(hw.soc.name)
                if (!hw.thermalHeadroom.isNaN()) {
                    append(" (thermal ").append("%.2f".format(hw.thermalHeadroom)).append(')')
                }
            }
        }
    }

    suspend fun probeModelStatus(): GenAiModelStatus = runtime.probeModelStatus()

    fun downloadModel(): Flow<GenAiDownloadState> = runtime.downloadModel()

    /** Triggers background Gemini Nano download at most once per process when on unmetered Wi-Fi. */
    suspend fun maybePrepareOnWifi(): Boolean {
        if (!wifiPrepareAttempted.compareAndSet(false, true)) return false
        return runtime.prepareOnWifiIfDownloadable()
    }

    /** Builds a [LocalAiEngine] honoring `pixelAiPreferLocal` and strictly opt-in `omniRouteFallbackEnabled`. */
    fun createLocalEngine(ecoConfig: FaserfRuntimeConfig?): LocalAiEngine {
        val cloudFallback = if (ecoConfig != null && ecoConfig.omniRouteFallbackEnabled) {
            HttpOmniRouteFallback(
                baseUrlProvider = { ecoConfig.omniRouteUrl },
                apiKeyProvider = { ecoConfig.omniRouteApiKey },
                modelProvider = { ecoConfig.omniRouteModel },
            )
        } else {
            null
        }
        return LocalAiEngine(
            nanoAdapter = nanoAdapter,
            omniRouteAdapter = cloudFallback,
            preferLocal = { ecoConfig?.pixelAiPreferLocal != false },
            omniRouteFallbackEnabled = { ecoConfig?.omniRouteFallbackEnabled == true },
        )
    }

    /** Summarizes a news article with 24h caching, Nano-first routing, and opt-in cloud fallback. */
    suspend fun summarizeArticle(
        title: String,
        paragraphs: List<String>,
        fallbackSummary: String,
        german: Boolean,
        ecoConfig: FaserfRuntimeConfig?,
        bulletCount: Int = 3,
    ): ArticleSummaryResult {
        val lang = if (german) "de" else "en"
        val scope = "article_$bulletCount"
        val fingerprint = "$title|${paragraphs.take(3).joinToString("|").take(400)}|${fallbackSummary.take(200)}"
        cache.get(scope, lang, fingerprint)?.let { hit ->
            if (hit.tier == AiExecutionTier.ON_DEVICE_AICORE_NANO ||
                hit.tier == AiExecutionTier.ON_DEVICE_NPU_MANAGER ||
                hit.tier == AiExecutionTier.OMNIROUTE_FALLBACK
            ) {
                return ArticleSummaryResult(hit.text, tierToSummarySource(hit.tier))
            }
        }
        val preferLocal = ecoConfig?.pixelAiPreferLocal != false
        val allowCloud = ecoConfig?.omniRouteFallbackEnabled == true
        val onDeviceSummarizer: (suspend (String, List<String>) -> String?)? = if (preferLocal) {
            { prompt, contextLines ->
                if (!runtime.hasOnDeviceAccelerator()) null
                else runtime.generateOnDevice(
                    AiSummaryRequest(prompt = prompt, contextLines = contextLines),
                    GenAiTaskKind.SUMMARIZATION,
                ).getOrNull()?.first
            }
        } else null
        val result = ArticleSummaryEngine.summarize(
            cfg = ecoConfig,
            title = title,
            paragraphs = paragraphs,
            fallbackSummary = fallbackSummary,
            german = german,
            bulletCount = bulletCount,
            onDeviceSummarizer = onDeviceSummarizer,
            allowCloudFallback = allowCloud,
        )
        if (result.source == SummarySource.ON_DEVICE_NANO ||
            result.source == SummarySource.OMNIROUTE_AI ||
            result.source == SummarySource.HERMES_AI
        ) {
            cache.put(scope, lang, fingerprint, result.text, summarySourceToTier(result.source))
        }
        return result
    }

    /** Generates a concise 1–2 sentence daily briefing cached per hour and signal snapshot. */
    suspend fun summarizeDailyBriefing(
        weatherLabel: String?,
        nextDepartureLabel: String?,
        nextEventTitle: String,
        activeLights: Int,
        topStoryTitle: String?,
        german: Boolean,
        ecoConfig: FaserfRuntimeConfig?,
    ): AiSummaryResult? {
        val contextLines = buildList {
            if (!weatherLabel.isNullOrBlank()) add(if (german) "Wetter: $weatherLabel" else "Weather: $weatherLabel")
            if (!nextDepartureLabel.isNullOrBlank()) add(if (german) "Nächste Bahn: $nextDepartureLabel" else "Next transit: $nextDepartureLabel")
            if (nextEventTitle.isNotBlank()) add(if (german) "Termin: $nextEventTitle" else "Event: $nextEventTitle")
            if (activeLights > 0) add(if (german) "$activeLights Lichter an" else "$activeLights lights on")
            if (!topStoryTitle.isNullOrBlank()) add(if (german) "Top-News: $topStoryTitle" else "Top story: $topStoryTitle")
        }
        if (contextLines.isEmpty()) return null
        val lang = if (german) "de" else "en"
        val hourBucket = Calendar.getInstance().let { "${it.get(Calendar.DAY_OF_YEAR)}-${it.get(Calendar.HOUR_OF_DAY)}" }
        val fingerprint = "$hourBucket|${contextLines.joinToString("|")}"
        cache.get("briefing", lang, fingerprint)?.let { hit ->
            return AiSummaryResult(hit.text, hit.tier)
        }
        val prompt = if (german) {
            "Fasse den aktuellen Tag in 1-2 kurzen, natürlichen Sätzen auf Deutsch zusammen (kein Markdown):"
        } else {
            "Summarize the user's current day in 1-2 concise, natural sentences (no markdown):"
        }
        val result = createLocalEngine(ecoConfig).summarize(AiSummaryRequest(prompt = prompt, contextLines = contextLines))
        if (result.text.isNotBlank() && result.tier != AiExecutionTier.ON_DEVICE_HEURISTIC) {
            cache.put("briefing", lang, fingerprint, result.text, result.tier)
        }
        return result
    }

    /** Optional cached digest line for SmartSpace At a Glance when >= 2 unread notifications exist. */
    suspend fun summarizeUnreadNotifications(
        messages: List<String>,
        german: Boolean,
        ecoConfig: FaserfRuntimeConfig?,
    ): AiSummaryResult? {
        val cleaned = messages.map { it.trim() }.filter { it.isNotEmpty() }.take(6)
        if (cleaned.size < 2 || !runtime.hasOnDeviceAccelerator()) return null
        val lang = if (german) "de" else "en"
        val fingerprint = cleaned.joinToString("|").take(400)
        cache.get("unread_digest", lang, fingerprint)?.let { return AiSummaryResult(it.text, it.tier) }
        val prompt = if (german) {
            "Fasse diese Benachrichtigungen in maximal 10 Wörtern auf Deutsch zusammen:"
        } else {
            "Summarize these notifications in at most 10 words:"
        }
        val res = createLocalEngine(ecoConfig).summarize(AiSummaryRequest(prompt = prompt, contextLines = cleaned))
        if (res.text.isNotBlank() && res.tier != AiExecutionTier.ON_DEVICE_HEURISTIC) {
            cache.put("unread_digest", lang, fingerprint, res.text, res.tier)
        }
        return res
    }

    /** Runs a live diagnostic summary through the on-device runtime and returns result + elapsed ms. */
    suspend fun runDiagnosticTest(german: Boolean): Pair<AiSummaryResult, Long> {
        val start = System.nanoTime()
        val request = if (german) {
            AiSummaryRequest(
                prompt = "Fasse diese Nachricht in einem kurzen deutschen Satz zusammen:",
                contextLines = listOf("Adrian schlägt vor, die Hauptzutaten für Silvester zu teilen, statt dass Lorenz alles einkauft. Außerdem ist um 10:00 Uhr ein Arzttermin."),
            )
        } else {
            AiSummaryRequest(
                prompt = "Summarize this message in one short sentence:",
                contextLines = listOf("Adrian suggests splitting the main New Year's groceries instead of Lorenz buying everything. Also there is a doctor appointment at 10:00."),
            )
        }
        val engine = createLocalEngine(ecoConfig = null)
        val result = engine.summarize(request)
        val elapsedMs = ((System.nanoTime() - start) / 1_000_000L).coerceAtLeast(0L)
        return result to elapsedMs
    }

    companion object {
        @Volatile
        private var instance: OnDeviceAiSummaryCoordinator? = null

        fun get(context: Context): OnDeviceAiSummaryCoordinator =
            instance ?: synchronized(this) {
                instance ?: OnDeviceAiSummaryCoordinator(context.applicationContext).also { instance = it }
            }
    }
}

/** Pixel-style sparkle provenance badge (`Nano` / `Offline` / `Cloud`) for [AiExecutionTier]. */
@Composable
fun AiProvenanceBadge(
    tier: AiExecutionTier,
    modifier: Modifier = Modifier,
) {
    ProvenanceBadgePill(provenanceForTier(tier), modifier)
}

/** Pixel-style sparkle provenance badge (`Nano` / `Offline` / `Cloud`) for [SummarySource]. */
@Composable
fun SummarySourceBadge(
    source: SummarySource,
    modifier: Modifier = Modifier,
) {
    ProvenanceBadgePill(provenanceForSource(source), modifier)
}

@Composable
private fun ProvenanceBadgePill(
    kind: ProvenanceKind,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val (bg, fg, icon: ImageVector) = when (kind) {
        ProvenanceKind.NANO -> Triple(cs.tertiaryContainer, cs.onTertiaryContainer, Icons.Rounded.AutoAwesome)
        ProvenanceKind.OFFLINE -> Triple(cs.secondaryContainer, cs.onSecondaryContainer, Icons.Rounded.OfflineBolt)
        ProvenanceKind.CLOUD -> Triple(cs.primaryContainer, cs.onPrimaryContainer, Icons.Rounded.Cloud)
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(bg.copy(alpha = 0.88f))
            .padding(horizontal = 7.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Icon(imageVector = icon, contentDescription = null, tint = fg, modifier = Modifier.size(11.dp))
        Text(
            text = kind.label,
            color = fg,
            fontSize = 10.sp,
            lineHeight = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}
