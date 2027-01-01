// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import de.faserf.cinema.R
import de.faserf.cinema.state.CinemaPluginsBridge
import de.faserf.cinemaproto.api.SuggestarrFeedItem
import de.faserf.designsystem.tokens.FaserfDarkColors
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import de.faserf.designsystem.shell.FaserfServiceSetupCard
import de.faserf.designsystem.shell.FaserfVirtualLoadingSkeleton
import de.faserf.designsystem.shell.VirtualSkeletonStyle
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.BrowseQueryOptions
import de.faserf.cinemaproto.api.DeduplicatedItem
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSortBy
import de.faserf.cinemaproto.api.MediaSortOrder
import de.faserf.common.FaserfLogger
import de.faserf.recommendation.RecommendationCandidate
import de.faserf.recommendation.StreamHubRecommendationClient
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Discover tab: Hero spotlight, cross-server deduplicated Continue Watching (with multi-copy picker),
 * Next Up, and personalized top-rated recommendations.
 */
@Composable
fun DiscoverTab(
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
    onPlayItem: (MediaItem, String?) -> Unit,
    isTv: Boolean = false,
    onConnectServer: (() -> Unit)? = null,
    onOpenDownloads: (() -> Unit)? = null,
    hideContinueWatching: Boolean = false,
    headerContent: (@Composable () -> Unit)? = null,
) {
    val vault by coordinator.vaultManager.vault.collectAsState()
    var continueWatching by remember { mutableStateOf<List<DeduplicatedItem<MediaItem>>>(emptyList()) }
    var nextUp by remember { mutableStateOf<List<DeduplicatedItem<MediaItem>>>(emptyList()) }
    var recommendations by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var streamHubPicks by remember { mutableStateOf<List<RecommendationCandidate>>(emptyList()) }
    var selectedPresetId by remember { mutableStateOf("all") }
    var suggestarrFeed by remember { mutableStateOf<List<SuggestarrFeedItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var refreshKey by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var multiCopyDialog by remember { mutableStateOf<DeduplicatedItem<MediaItem>?>(null) }

    LaunchedEffect(vault.activeServerId, vault.activeServer?.primaryBaseUrl, vault.activeServer?.token, vault.activeServer?.userId, vault.servers.size, refreshKey) {
        if (vault.servers.isEmpty()) {
            continueWatching = emptyList()
            nextUp = emptyList()
            recommendations = emptyList()
            streamHubPicks = emptyList()
            suggestarrFeed = emptyList()
            loadError = null
            isLoading = false
            return@LaunchedEffect
        }
        loadError = null
        isLoading = true
        try {
            coordinator.vaultManager.ensureAllUserIdsResolved()
            val client = coordinator.vaultManager.activeClient()
            coroutineScope {
                val cwDef = if (!hideContinueWatching) {
                    async {
                        try {
                            Result.success(coordinator.loadContinueWatchingMerged(16))
                        } catch (ex: CancellationException) {
                            throw ex
                        } catch (ex: Exception) {
                            Result.failure(ex)
                        }
                    }
                } else null
                val nextDef = async {
                    try {
                        Result.success(coordinator.loadNextUpMerged(16))
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Result.failure(ex)
                    }
                }
                val recDef = async {
                    try {
                        Result.success(
                            client?.browse?.getMovies(
                                options = BrowseQueryOptions(
                                    limit = 16,
                                    sortBy = MediaSortBy.COMMUNITY_RATING,
                                    sortOrder = MediaSortOrder.DESCENDING,
                                    filters = listOf("IsUnplayed"),
                                ),
                            )?.items.orEmpty(),
                        )
                    } catch (ex: CancellationException) {
                        throw ex
                    } catch (ex: Exception) {
                        Result.failure(ex)
                    }
                }
                val sugDef = async {
                    withTimeoutOrNull(2_500L) {
                        try {
                            client?.let { CinemaPluginsBridge.fetchSuggestarrFeed(it.faserfPlugins, limit = 16) }.orEmpty()
                        } catch (ex: CancellationException) {
                            throw ex
                        } catch (_: Exception) {
                            emptyList()
                        }
                    }.orEmpty()
                }
                val shDef = async {
                    val srv = vault.activeServer
                    val uid = srv?.userId?.takeIf { it.isNotBlank() }
                    val tok = srv?.token?.takeIf { it.isNotBlank() }
                    val base = srv?.primaryBaseUrl?.takeIf { it.isNotBlank() }
                    if (base != null && uid != null && tok != null) {
                        withTimeoutOrNull(3_000L) {
                            try {
                                StreamHubRecommendationClient().fetchEveningFeed(
                                    baseUrl = base,
                                    userId = uid,
                                    presetId = "all",
                                    count = 24,
                                    apiToken = tok,
                                ).getOrNull()?.items.orEmpty()
                            } catch (ex: CancellationException) {
                                throw ex
                            } catch (_: Exception) {
                                emptyList()
                            }
                        }.orEmpty()
                    } else {
                        emptyList()
                    }
                }
                val cwRes = cwDef?.await()
                val nextRes = nextDef.await()
                val recRes = recDef.await()
                continueWatching = cwRes?.getOrDefault(emptyList()).orEmpty()
                nextUp = nextRes.getOrDefault(emptyList())
                recommendations = recRes.getOrDefault(emptyList())
                streamHubPicks = shDef.await()
                suggestarrFeed = sugDef.await()
                val coreResults = listOfNotNull(cwRes, nextRes, recRes)
                val allEmpty = continueWatching.isEmpty() && nextUp.isEmpty() && recommendations.isEmpty() && streamHubPicks.isEmpty() && suggestarrFeed.isEmpty()
                if (allEmpty && coreResults.isNotEmpty() && coreResults.all { it.isFailure }) {
                    val firstCoreFailure = coreResults.firstNotNullOfOrNull { it.exceptionOrNull() }
                    loadError = firstCoreFailure?.message?.takeIf { it.isNotBlank() } ?: "Failed loading Discover feeds"
                }
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            loadError = ex.message?.takeIf { it.isNotBlank() } ?: "Failed loading Discover feeds"
            FaserfLogger.w("DiscoverTab", "Failed loading Discover feeds", ex)
        } finally {
            isLoading = false
        }
    }

    if (isLoading) {
        if (hideContinueWatching) {
            Box(modifier = Modifier.fillMaxWidth().padding(16.dp)) {
                FaserfVirtualLoadingSkeleton(isTv = isTv, style = VirtualSkeletonStyle.LIST)
            }
        } else {
            FaserfVirtualLoadingSkeleton(isTv = isTv, style = VirtualSkeletonStyle.POSTER_GRID)
        }
        return
    }

    val hero = continueWatching.firstOrNull()?.primary
        ?: nextUp.firstOrNull()?.primary
        ?: recommendations.firstOrNull()

    val bottomInset = de.faserf.designsystem.components.LocalBottomBarInsetDp.current
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = bottomInset + 24.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        if (headerContent != null) {
            item(key = "discover_external_header") {
                headerContent()
            }
        }
        if (!hideContinueWatching) {
            hero?.let { spotlight ->
                item {
                    HeroSpotlightCard(
                        item = spotlight,
                        onPlay = { onPlayItem(spotlight, null) },
                        onDetails = { onOpenItem(spotlight) },
                    )
                }
            }
        }

        if (!hideContinueWatching && continueWatching.isNotEmpty()) {
            item {
                SectionHeader("Continue Watching")
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(continueWatching, key = { "${it.primary.serverId}:${it.primary.id}" }) { entry ->
                        val badge = if (entry.hasMultipleCopies) "${entry.allCopies.size} copies" else null
                        CinemaPosterCard(
                            item = entry.primary,
                            badgeNote = badge,
                            onClick = { if (entry.hasMultipleCopies) multiCopyDialog = entry else onOpenItem(entry.primary) },
                        )
                    }
                }
            }
        }

        if (nextUp.isNotEmpty()) {
            item {
                SectionHeader("Next Up")
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(nextUp, key = { "${it.primary.serverId}:${it.primary.id}" }) { entry ->
                        CinemaPosterCard(item = entry.primary, onClick = { onOpenItem(entry.primary) })
                    }
                }
            }
        }

        if (streamHubPicks.isNotEmpty()) {
            item(key = "streamhub_evening_picks") {
                val activeServerId = vault.activeServer?.id.orEmpty()
                val activeServerKind = vault.activeServer?.kind ?: de.faserf.cinemaproto.vault.MediaServerKind.JELLYFIN
                DiscoverStreamHubSection(
                    candidates = streamHubPicks,
                    selectedPresetId = selectedPresetId,
                    onSelectPreset = { selectedPresetId = it },
                    onOpenCandidate = { cand ->
                        if (cand.isLocalLibrary && cand.id.isNotBlank()) {
                            onOpenItem(
                                MediaItem(
                                    id = cand.id,
                                    serverId = activeServerId,
                                    serverKind = activeServerKind,
                                    name = cand.title,
                                    type = if (cand.mediaType.equals("movie", true)) "Movie" else "Series",
                                    productionYear = cand.year,
                                    communityRating = cand.rating,
                                    overview = cand.reason.ifBlank { null },
                                ),
                            )
                        }
                    },
                )
            }
        }

        if (recommendations.isNotEmpty()) {
            item {
                SectionHeader("Recommended For You")
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(recommendations, key = { "${it.serverId}:${it.id}" }) { item ->
                        CinemaPosterCard(item = item, onClick = { onOpenItem(item) })
                    }
                }
            }
        }

        if (suggestarrFeed.isNotEmpty()) {
            item {
                SectionHeader("StreamHub Suggestarr Feed")
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(suggestarrFeed, key = { "sug_${it.id}" }) { entry ->
                        androidx.compose.material3.Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = CinemaColors.SurfaceGlass,
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(entry.title, color = CinemaColors.TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val sub = buildString {
                                    append(entry.mediaType.uppercase())
                                    entry.sourceTitle?.let { append(" · Like $it") }
                                }
                                Text(sub, color = CinemaColors.TextMuted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }

        if (hero == null) {
            item {
                val hasServers = vault.servers.isNotEmpty()
                FaserfServiceSetupCard(
                    icon = Icons.Rounded.Movie,
                    title = when {
                        !hasServers -> "Connect media server"
                        !loadError.isNullOrBlank() -> "Failed to load Discover"
                        else -> "Nothing loaded yet"
                    },
                    body = if (hasServers && !loadError.isNullOrBlank()) loadError.orEmpty() else stringResource(R.string.cinema_connect_server_discover),
                    primaryActionLabel = if (!hasServers && onConnectServer != null) "Connect server" else "Refresh",
                    onPrimaryAction = {
                        if (!hasServers && onConnectServer != null) onConnectServer() else refreshKey++
                    },
                    secondaryActionLabel = if (onOpenDownloads != null) "Downloads" else null,
                    onSecondaryAction = onOpenDownloads,
                    accentColor = CinemaColors.Accent,
                )
            }
        }
    }

    multiCopyDialog?.let { dedup ->
        AlertDialog(
            onDismissRequest = { multiCopyDialog = null },
            containerColor = CinemaColors.SurfaceElevated,
            title = { Text("Select Copy — ${dedup.primary.name}", color = CinemaColors.TextPrimary) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    dedup.allCopies.forEach { copy ->
                        val serverName = coordinator.vaultManager.vault.value.findById(copy.serverId)?.name ?: copy.serverId
                        val label = "$serverName · ${copy.badges.labels.joinToString(" ").ifBlank { copy.type }}"
                        OutlinedButton(
                            onClick = { multiCopyDialog = null; onPlayItem(copy, null) },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(label) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { multiCopyDialog = null; onOpenItem(dedup.primary) }) { Text(stringResource(R.string.cinema_details)) } },
            dismissButton = { TextButton(onClick = { multiCopyDialog = null }) { Text(stringResource(R.string.cinema_cancel)) } },
        )
    }
}

@Composable
private fun HeroSpotlightCard(
    item: MediaItem,
    onPlay: () -> Unit,
    onDetails: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(300.dp)
            .padding(horizontal = 20.dp, vertical = 12.dp)
            .clip(RoundedCornerShape(22.dp))
            .background(CinemaColors.SurfaceElevated),
    ) {
        val ctx = LocalContext.current
        AsyncImage(
            model = CinemaImageSizing.imageRequest(
                context = ctx,
                url = item.backdropImageUrl ?: item.primaryImageUrl,
                widthPx = 1280,
                heightPx = 720,
            ),
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
        Box(
            modifier = Modifier.fillMaxSize().background(
                Brush.horizontalGradient(listOf(MaterialTheme.colorScheme.scrim.copy(alpha = 0.93f), MaterialTheme.colorScheme.scrim.copy(alpha = 0.53f), Color.Transparent)),
            ),
        )
        Column(
            modifier = Modifier.align(Alignment.BottomStart).padding(20.dp).fillMaxWidth(0.88f),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(item.seriesName?.takeIf { it.isNotBlank() } ?: item.name, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            CinemaBadgeRow(item.badges)
            item.overview?.let {
                Text(it, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.87f), fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button(onClick = onPlay) { Text(if (item.playbackPositionMs > 0L) "Resume" else "Play", maxLines = 1, softWrap = false) }
                OutlinedButton(onClick = onDetails) { Text(stringResource(R.string.cinema_details), color = Color.White, maxLines = 1, softWrap = false) }
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        color = CinemaColors.TextPrimary,
        fontSize = 18.sp,
        fontWeight = FontWeight.Bold,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
    )
}
