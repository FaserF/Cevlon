// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.ui.components.TvFocusSurface
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.EveningFeedResult
import de.faserf.common.JellyfinRecItem
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.WeeklyDigestResult
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.recommendation.EveningPresetSelector
import de.faserf.recommendation.StreamHubRecommendationClient
import kotlinx.coroutines.launch

@Immutable
internal data class EveningChipOption(
    val id: String,
    val labelRes: Int,
)

internal object EveningQuickPresets {
    const val SURPRISE_ID = "surprise"

    val options: List<EveningChipOption> = listOf(
        EveningChipOption("all", R.string.evening_preset_all),
        EveningChipOption("catch_up_new", R.string.evening_preset_new_episodes),
        EveningChipOption(EveningPresetSelector.ANIME.id, R.string.evening_preset_quick_anime),
        EveningChipOption("binge_series", R.string.evening_preset_binge),
        EveningChipOption("movie_night", R.string.evening_preset_movie_night),
        EveningChipOption("hidden_gems", R.string.evening_preset_hidden_gems),
        EveningChipOption(SURPRISE_ID, R.string.evening_preset_surprise),
    )

    private fun isAnimeItem(item: JellyfinRecItem): Boolean {
        if (item.isAnime) return true
        if (item.genres.any { it.equals("anime", ignoreCase = true) || it.contains("anime", ignoreCase = true) }) return true
        if (item.reasonTag.contains("anime", ignoreCase = true) || item.subtitle.contains("anime", ignoreCase = true)) return true
        return false
    }

    private fun isSeriesType(mediaType: String): Boolean {
        val t = mediaType.trim().lowercase()
        return t == "series" || t == "tv" || t == "show" || t == "episode"
    }

    private fun parseImdb(raw: String): Double =
        raw.trim().replace(',', '.').substringBefore('/').substringBefore(' ').toDoubleOrNull() ?: 0.0

    /** Clean category filtering aligned with Spec v2.1: Anime includes all anime (no 20m/30m cap). */
    fun filterItems(items: List<JellyfinRecItem>, presetId: String): List<JellyfinRecItem> {
        val key = EveningPresetSelector.normalizePresetId(presetId)
        if (items.isEmpty() || key == "all") return items
        if (key == SURPRISE_ID) return listOf(items.random())
        return when (key) {
            EveningPresetSelector.ANIME.id -> items.filter(::isAnimeItem)
            "movie_night", "movies" -> items.filter { it.mediaType.equals("movie", ignoreCase = true) }
                .sortedByDescending { parseImdb(it.imdb) }
            "binge_series", "series" -> items.filter { isSeriesType(it.mediaType) }
            "hidden_gems", "top_rated" -> {
                val high = items.filter { parseImdb(it.imdb) >= 7.2 }.sortedByDescending { parseImdb(it.imdb) }
                high.ifEmpty { JellyfinRecommendationEngine.filterEveningFeedByPreset(EveningFeedResult(localLibraryPicks = items), "hidden_gems").localLibraryPicks }
            }
            "catch_up_new" -> {
                val fresh = items.filter { it.hasNewEpisodesWithin30d || it.newRegularEpisodeCount > 0 || it.isNew }
                fresh.ifEmpty { JellyfinRecommendationEngine.filterEveningFeedByPreset(EveningFeedResult(localLibraryPicks = items), "catch_up_new").localLibraryPicks }
            }
            else -> JellyfinRecommendationEngine.filterEveningFeedByPreset(EveningFeedResult(localLibraryPicks = items), key).localLibraryPicks
        }
    }

    /** Hides 0-match categories while always keeping All, active selection (normalizing legacy aliases), and Surprise. */
    fun visibleOptions(items: List<JellyfinRecItem>, selectedPresetId: String): List<EveningChipOption> {
        val normalizedSelected = EveningPresetSelector.normalizePresetId(selectedPresetId)
        if (items.isEmpty()) return options.filter { it.id == "all" || it.id == normalizedSelected }
        return options.filter { opt ->
            when (opt.id) {
                "all", normalizedSelected -> true
                SURPRISE_ID -> items.size > 1
                else -> filterItems(items, opt.id).isNotEmpty()
            }
        }
    }

    private val dismissClient by lazy {
        StreamHubRecommendationClient(FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 8_000))
    }

    suspend fun dismissItem(
        configStore: EcosystemConfigStore,
        itemKey: String,
        reason: String = "user_dismiss",
    ): Boolean {
        val cfg = configStore.current
        val base = cfg.jellyfinUrl.trimEnd('/')
        val token = cfg.jellyfinApiKey.trim()
        if (base.isBlank() || token.isBlank() || itemKey.isBlank()) return false
        return dismissClient.submitDismiss(base, userId = "me", itemKey = itemKey, reason = reason, apiToken = token)
            .getOrDefault(false)
    }
}

/**
 * Compact D-Pad & touch focusable 0-token Evening Quick-Picker chips + Weekly Digest drawer button.
 */
@Composable
internal fun EveningQuickPickerRow(
    selectedPresetId: String,
    startPad: Dp,
    enabled: Boolean,
    onSelectPreset: (String) -> Unit,
    items: List<JellyfinRecItem> = emptyList(),
    chipModifier: (index: Int, key: String, isLast: Boolean) -> Modifier = { _, _, _ -> Modifier },
    onOpenDigestItem: ((JellyfinRecItem) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val configStore = remember(context) { EcosystemConfigStore.get(context) }
    var showDigest by remember { mutableStateOf(false) }
    var digest by remember { mutableStateOf<WeeklyDigestResult?>(null) }
    var loadingDigest by remember { mutableStateOf(false) }
    val shownOptions = remember(items, selectedPresetId) { EveningQuickPresets.visibleOptions(items, selectedPresetId) }

    LazyRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        contentPadding = PaddingValues(start = startPad, end = TvLayout.SafeHorizontal, top = 2.dp, bottom = 2.dp),
    ) {
        itemsIndexed(shownOptions, key = { _, it -> it.id }) { idx, opt ->
            val active = selectedPresetId == opt.id
            EveningChipButton(
                label = stringResource(opt.labelRes),
                active = active,
                accentColor = if (opt.id == EveningQuickPresets.SURPRISE_ID) Color(0xFFF59E0B) else M3Theme.colorScheme.primary,
                enabled = enabled,
                modifier = chipModifier(idx, "jfchip:${opt.id}", false),
                onClick = {
                    onSelectPreset(opt.id)
                    val eco = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
                    if (eco?.tuning?.current?.pgvectorEnrichmentEnabled == true && opt.id != "all") {
                        val zdt = java.time.Instant.now().atZone(java.time.ZoneId.systemDefault())
                        eco.eyeCare.distiller.recordMediaTaste("preset_selected", opt.id, 0, zdt.dayOfWeek.value - 1, zdt.hour)
                    }
                },
            )
        }
        item(key = "weekly_digest_btn") {
            EveningChipButton(
                label = "✦ ${stringResource(R.string.evening_weekly_digest)}",
                active = false,
                accentColor = M3Theme.colorScheme.tertiary,
                enabled = enabled,
                modifier = chipModifier(shownOptions.size, "jfchip:weekly_digest", true),
                onClick = {
                    showDigest = true
                    if (digest == null && !loadingDigest) {
                        loadingDigest = true
                        scope.launch {
                            digest = JellyfinRecommendationEngine.fetchWeeklyDigest(configStore.current, filesDir = context.filesDir)
                            loadingDigest = false
                        }
                    }
                },
            )
        }
    }

    if (showDigest) {
        WeeklyDigestModal(
            digest = digest,
            loading = loadingDigest,
            onItemClick = { item ->
                showDigest = false
                onOpenDigestItem?.invoke(item)
            },
            onDismiss = { showDigest = false },
        )
    }
}

@Composable
private fun EveningChipButton(
    label: String,
    active: Boolean,
    accentColor: Color,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    TvFocusSurface(
        onClick = onClick,
        enabled = enabled,
        focusedScale = 1.05f,
        focusedBorderColor = Color.White,
        focusedBorderWidth = 1.5.dp,
        focusedGlowColor = accentColor.copy(alpha = 0.45f),
        focusedGlowElevation = 8.dp,
        modifier = modifier
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) accentColor.copy(alpha = 0.28f) else M3Theme.colorScheme.surfaceContainer.copy(alpha = 0.60f))
            .border(1.dp, if (active) accentColor else M3Theme.colorScheme.outlineVariant, RoundedCornerShape(999.dp)),
    ) {
        Text(
            text = label,
            color = M3Theme.colorScheme.onSurface,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun WeeklyDigestModal(
    digest: WeeklyDigestResult?,
    loading: Boolean,
    onItemClick: (JellyfinRecItem) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            androidx.compose.material3.Text(
                digest?.title?.ifBlank { stringResource(R.string.evening_weekly_digest_title) }
                    ?: stringResource(R.string.evening_weekly_digest_title),
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    loading -> de.faserf.designsystem.glass.SkeletonListRows(count = 3, rowHeight = 52.dp)
                    digest == null -> androidx.compose.material3.Text(stringResource(R.string.evening_weekly_digest_empty))
                    else -> {
                        if (digest.summary.isNotBlank()) {
                            androidx.compose.material3.Text(digest.summary, fontSize = 13.sp)
                        }
                        digest.items.take(6).forEach { item ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(M3Theme.colorScheme.surfaceContainerHighest.copy(alpha = 0.40f))
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    androidx.compose.material3.Text(item.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val meta = listOfNotNull(item.year.ifBlank { null }, item.reasonTag.ifBlank { null }).joinToString(" · ")
                                    if (meta.isNotBlank()) androidx.compose.material3.Text(meta, fontSize = 11.sp, maxLines = 1)
                                }
                                TextButton(onClick = { onItemClick(item) }) { androidx.compose.material3.Text(stringResource(R.string.action_open)) }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                androidx.compose.material3.Text(stringResource(R.string.evening_close))
            }
        },
    )
}
