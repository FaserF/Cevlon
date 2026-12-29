// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.FaserfEcosystemHost
import coil.compose.AsyncImage
import de.faserf.cinema.state.UnifiedContinueEntry
import de.faserf.cinema.ui.DiscoverTab
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.common.JellyfinRecItem
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.designsystem.media.FaserfLandscapeThumbCard
import de.faserf.designsystem.media.FaserfMediaBarHero
import de.faserf.designsystem.media.MediaHeroBadge
import de.faserf.designsystem.media.MediaHeroModel
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.TasteScorer
import de.faserf.recommendation.UserTasteSummary
import de.faserf.streaming.StreamingTitle
import de.faserf.videohub.VideoHubItem
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext

data class CrossProviderForYouCard(
    val id: String,
    val title: String,
    val subtitle: String,
    val providerTag: String,
    val imageUrl: String?,
    val score: Double,
    val kind: String, // cinema | video | streaming | live
    val serverId: String = "",
    val payloadId: String = "",
    val progress: Float = 0f,
)

/**
 * Pure JVM-testable cross-provider `For You` ranker powered by `:core:recommendation-core`'s
 * [TasteScorer], blending Cinema Continue/NextUp, Video Hub, Streaming Hub, and Live TV.
 */
internal fun rankCrossProviderForYou(
    continueEntries: List<UnifiedContinueEntry>,
    videoItems: List<VideoHubItem>,
    streamingTitles: List<StreamingTitle>,
    taste: UserTasteSummary = UserTasteSummary(),
    badgeMappingSpec: String = de.faserf.common.JellyfinLibraryBadgeMapper.DEFAULT_MAPPING_SPEC,
    eveningPicks: List<JellyfinRecItem> = emptyList(),
): List<CrossProviderForYouCard> {
    val cards = mutableListOf<CrossProviderForYouCard>()

    continueEntries.take(10).forEach { entry ->
        val cand = RecommendationCandidate(
            id = entry.id,
            title = entry.title,
            mediaType = entry.mediaType,
            year = entry.year,
            rating = if (entry.progress > 0f) 8.4 else 7.6,
            isLocalLibrary = true,
            metadataSource = "cinema",
        )
        val scored = TasteScorer.score(cand, taste)
        val boost = if (entry.progress > 0f) 18.0 else 8.0
        cards.add(
            CrossProviderForYouCard(
                id = "cinema_${entry.id}",
                title = entry.title,
                subtitle = entry.subtitle.ifBlank { "Cinema" },
                providerTag = de.faserf.common.JellyfinLibraryBadgeMapper.resolveJellyfinBadge(entry.libraryName, badgeMappingSpec),
                imageUrl = entry.imageUrl.takeIf { it.isNotBlank() },
                score = scored.score + boost,
                kind = "cinema",
                serverId = entry.serverId,
                payloadId = entry.id,
                progress = entry.progress,
            ),
        )
    }

    eveningPicks.take(12).forEach { rec ->
        val ratingVal = rec.imdb.trim().replace(',', '.').substringBefore('/').toDoubleOrNull() ?: 7.5
        val cand = RecommendationCandidate(
            id = rec.id,
            title = rec.title,
            mediaType = rec.mediaType.lowercase(),
            genres = rec.genres,
            year = rec.year.toIntOrNull(),
            rating = ratingVal,
            isAnime = rec.isAnime,
            isLocalLibrary = rec.isLocalLibrary,
            metadataSource = rec.source,
        )
        val scored = TasteScorer.score(cand, taste)
        val sub = listOfNotNull(
            rec.imdb.takeIf { it.isNotBlank() }?.let { "★ $it" },
            rec.reasonTag.takeIf { it.isNotBlank() },
            rec.year.takeIf { it.isNotBlank() },
        ).joinToString(" · ").ifBlank { rec.subtitle.ifBlank { "StreamHub" } }
        cards.add(
            CrossProviderForYouCard(
                id = "evening_${rec.id}",
                title = rec.title,
                subtitle = sub,
                providerTag = if (rec.isAnime) "ANIME" else "STREAMHUB",
                imageUrl = rec.backdropUrl.takeIf { it.isNotBlank() },
                score = scored.score + 6.0,
                kind = "cinema",
                payloadId = rec.id,
            ),
        )
    }

    videoItems.take(8).forEachIndexed { idx, vid ->
        val cand = RecommendationCandidate(
            id = vid.videoId.ifBlank { vid.id },
            title = vid.title,
            mediaType = "video",
            rating = 7.4 - (idx * 0.1),
            metadataSource = "video",
        )
        val scored = TasteScorer.score(cand, taste)
        cards.add(
            CrossProviderForYouCard(
                id = "video_${vid.videoId.ifBlank { vid.id }}",
                title = vid.title,
                subtitle = vid.channelName.orEmpty().ifBlank { "YouTube" },
                providerTag = "VIDEO",
                imageUrl = vid.thumbnailUrl,
                score = scored.score + 4.0,
                kind = "video",
                payloadId = vid.videoId.ifBlank { vid.id },
            ),
        )
    }

    streamingTitles.take(8).forEach { st ->
        val cand = RecommendationCandidate(
            id = st.id,
            title = st.title,
            mediaType = st.contentType.wireName,
            year = st.year,
            rating = st.rating ?: 7.5,
            metadataSource = st.service.id,
        )
        val scored = TasteScorer.score(cand, taste)
        cards.add(
            CrossProviderForYouCard(
                id = "stream_${st.id}",
                title = st.title,
                subtitle = st.service.displayName,
                providerTag = st.service.displayName.uppercase(),
                imageUrl = st.backdropUrl ?: st.posterUrl,
                score = scored.score + if (st.isInProgress) 12.0 else 2.0,
                kind = "streaming",
                payloadId = st.id,
            ),
        )
    }

    return cards.distinctBy { it.title.trim().lowercase() }.sortedByDescending { it.score }.take(18)
}

@Composable
internal fun UnifiedMediaForYouTab(
    ecosystem: FaserfEcosystemHost,
    isTv: Boolean,
    onOpenCinemaItem: (MediaItem) -> Unit,
    onPlayCinemaItem: (MediaItem, String?) -> Unit,
    onOpenCinemaById: (itemId: String, serverId: String) -> Unit,
    onOpenVideoId: (String) -> Unit,
    onOpenStreamingTab: () -> Unit,
    onConnectServer: () -> Unit,
    onOpenDownloads: () -> Unit,
) {
    val continueEntries by ecosystem.unifiedContinueRepo.entries.collectAsStateWithLifecycle()
    val videoUi by ecosystem.videoHubController.uiState.collectAsStateWithLifecycle()
    val streamUi by ecosystem.pluginRuntime.streamingHubController.state.collectAsStateWithLifecycle()

    LaunchedEffect(Unit) {
        runCatching { ecosystem.videoHubController.loadFeeds() }
        runCatching { ecosystem.pluginRuntime.streamingHubController.refresh() }
    }

    val context = LocalContext.current
    val ecoCfg by ecosystem.configStore.state.collectAsStateWithLifecycle()
    var eveningPicks by remember { mutableStateOf<List<JellyfinRecItem>>(emptyList()) }
    LaunchedEffect(ecoCfg.jellyfinUrl, ecoCfg.jellyfinApiKey) {
        val feed = runCatching {
            JellyfinRecommendationEngine.fetchEveningFeed(ecoCfg, limit = 16, filesDir = context.filesDir)
        }.getOrNull()
        eveningPicks = feed?.localLibraryPicks.orEmpty()
    }

    val derivedTaste = remember(continueEntries, eveningPicks) {
        val genreCounts = mutableMapOf<String, Double>()
        eveningPicks.forEach { rec ->
            rec.genres.forEach { g ->
                val key = g.trim().lowercase()
                if (key.isNotEmpty()) genreCounts[key] = (genreCounts[key] ?: 0.0) + 1.0
            }
        }
        val animeRatio = if (eveningPicks.isEmpty()) 0.0 else eveningPicks.count { it.isAnime }.toDouble() / eveningPicks.size
        val seriesCount = continueEntries.count { !it.mediaType.equals("movie", ignoreCase = true) } +
            eveningPicks.count { !it.mediaType.equals("movie", ignoreCase = true) }
        val totalCount = (continueEntries.size + eveningPicks.size).coerceAtLeast(1)
        UserTasteSummary(
            genreWeights = genreCounts,
            seriesAffinityRatio = seriesCount.toDouble() / totalCount,
            animeAffinityRatio = animeRatio,
        )
    }

    val crossRanked = remember(continueEntries, videoUi.recommendedItems, videoUi.subscriptionItems, streamUi.allMerged, ecoCfg.jellyfinLibraryBadgeMappings, eveningPicks, derivedTaste) {
        rankCrossProviderForYou(
            continueEntries = continueEntries,
            videoItems = (videoUi.subscriptionItems + videoUi.recommendedItems).distinctBy { it.videoId.ifBlank { it.id } },
            streamingTitles = streamUi.allMerged,
            taste = derivedTaste,
            badgeMappingSpec = ecoCfg.jellyfinLibraryBadgeMappings,
            eveningPicks = eveningPicks,
        )
    }

    DiscoverTab(
        coordinator = ecosystem.cinemaCoordinator,
        onOpenItem = onOpenCinemaItem,
        onPlayItem = onPlayCinemaItem,
        isTv = isTv,
        onConnectServer = onConnectServer,
        onOpenDownloads = onOpenDownloads,
        hideContinueWatching = crossRanked.any { it.kind == "cinema" },
        headerContent = if (crossRanked.isEmpty()) null else ({
            Column(modifier = Modifier.fillMaxWidth()) {
                val heroCard = crossRanked.firstOrNull()
                if (heroCard != null) {
                    FaserfMediaBarHero(
                        model = MediaHeroModel(
                            title = heroCard.title,
                            subtitle = heroCard.subtitle,
                            badges = listOf(MediaHeroBadge(heroCard.providerTag, Color(0xFF38BDF8), filled = true)),
                            primaryActionLabel = if (heroCard.progress > 0.01f) "Resume" else "Play",
                            secondaryActionLabel = "Details",
                        ),
                        onPrimaryAction = {
                            when (heroCard.kind) {
                                "cinema" -> onOpenCinemaById(heroCard.payloadId, heroCard.serverId)
                                "video" -> onOpenVideoId(heroCard.payloadId)
                                "streaming" -> onOpenStreamingTab()
                            }
                        },
                        onSecondaryAction = {
                            when (heroCard.kind) {
                                "cinema" -> onOpenCinemaById(heroCard.payloadId, heroCard.serverId)
                                "video" -> onOpenVideoId(heroCard.payloadId)
                                "streaming" -> onOpenStreamingTab()
                            }
                        },
                        isTv = isTv,
                        accentColor = Color(0xFF38BDF8),
                        backdropContent = if (!heroCard.imageUrl.isNullOrBlank()) {
                            {
                                AsyncImage(
                                    model = heroCard.imageUrl,
                                    contentDescription = heroCard.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize(),
                                )
                            }
                        } else null,
                        modifier = Modifier.padding(horizontal = if (isTv) 36.dp else 16.dp, vertical = 10.dp),
                    )
                }
                Column(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        "Continue Watching & For You",
                        color = FaserfDarkColors.Text,
                        fontSize = if (isTv) 16.sp else 14.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = if (isTv) 36.dp else 16.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = if (isTv) 36.dp else 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(crossRanked, key = { it.id }) { card ->
                            FaserfLandscapeThumbCard(
                                title = card.title,
                                subtitle = card.subtitle,
                                width = if (isTv) 248.dp else 208.dp,
                                progressFraction = card.progress,
                                topLeftBadge = card.providerTag,
                                isTv = isTv,
                                accentColor = Color(0xFF38BDF8),
                                onClick = {
                                    when (card.kind) {
                                        "cinema" -> onOpenCinemaById(card.payloadId, card.serverId)
                                        "video" -> onOpenVideoId(card.payloadId)
                                        "streaming" -> onOpenStreamingTab()
                                    }
                                },
                                imageContent = if (!card.imageUrl.isNullOrBlank()) {
                                    {
                                        AsyncImage(
                                            model = card.imageUrl,
                                            contentDescription = card.title,
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                    }
                                } else null,
                            )
                        }
                    }
                }
            }
        }),
    )
}
