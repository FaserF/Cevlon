// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cevlon.tvui

import androidx.compose.foundation.focusGroup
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import de.faserf.tvui.TvAllAppsTile
import de.faserf.tvui.TvAppCard
import de.faserf.tvui.TvHeroBannerCard
import de.faserf.tvui.TvLayout
import de.faserf.tvui.TvMediaPosterCard
import de.faserf.tvui.TvShelfRow
import de.faserf.tvui.preview.TvActivePreviewState
import de.faserf.tvui.preview.TvInlinePreviewCoordinator
import de.faserf.tvui.preview.TvInlinePreviewExpandableCover
import de.faserf.tvui.preview.TvInlinePreviewHeroBackdrop
import de.faserf.tvui.preview.TvPreviewSurfaceKind
import de.faserf.tvui.preview.TvResolvedPreview

private fun appFallbackIcon(id: String): ImageVector = when {
    id.contains("cinema") || id.contains("jellyfin") || id.contains("movie") -> Icons.Default.Movie
    id.contains("music") || id.contains("spotify") -> Icons.Default.MusicNote
    id.contains("home") || id.contains("ha") -> Icons.Default.Hub
    id.contains("hermes") -> Icons.Default.SmartToy
    id.contains("store") || id.contains("plugin") -> Icons.Default.Storefront
    id.contains("live") || id.contains("tv") -> Icons.Default.LiveTv
    else -> Icons.Default.Apps
}

/**
 * Pure helper computing playback handoff offset in seconds from an active inline preview
 * (or falling back to the item's resume position).
 */
fun resolveTvPreviewHandoffSeconds(
    coordinator: TvInlinePreviewCoordinator?,
    itemId: String,
    fallbackResumePositionMs: Long,
): Double {
    val activeMs = coordinator?.captureHandoffPositionMs(itemId) ?: 0L
    val effectiveMs = if (activeMs > 0L) activeMs else fallbackResumePositionMs.coerceAtLeast(0L)
    return effectiveMs / 1000.0
}

/**
 * Shared 1:1 Android TV home layout:
 * - `CLASSIC_DOCK`: exact `docs/screenshots/home.webp` composition (open wallpaper canvas + floating bottom dock + All Apps grid tile).
 * - `GOOGLE_TV_TABS`: full Android TV home (hero carousel + floating Your Apps dock + Continue Watching + Recs + Music + HA).
 *
 * When [isTv] and `state.settings.tvInlinePreviewEnabled` are both true and [previewCoordinator]
 * is provided, hero and focused media cards opt into muted inline previews with `startSeconds` handoff.
 */
@Composable
fun CevlonTvHomeContent(
    state: CevlonTvUiState,
    onFocusBackdrop: (String?) -> Unit,
    onHeroPrimary: () -> Unit,
    onHeroSecondary: () -> Unit,
    onAppClick: (TvAppTileModel) -> Unit,
    onOpenAllApps: () -> Unit,
    onMediaClick: (TvMediaItemModel) -> Unit,
    onHaToggle: (TvHaTileModel) -> Unit,
    isTv: Boolean = false,
    previewCoordinator: TvInlinePreviewCoordinator? = null,
    onPreviewActivate: ((itemId: String?, startSeconds: Double) -> Unit)? = null,
    previewVideoSlot: (@Composable (TvActivePreviewState, (Long, Long, Boolean, Boolean) -> Unit) -> Unit)? = null,
) {
    val previewEnabled = isTv && state.settings.tvInlinePreviewEnabled && previewCoordinator != null && previewVideoSlot != null
    val previewState = if (previewCoordinator != null) {
        previewCoordinator.state.collectAsState().value
    } else {
        TvActivePreviewState()
    }

    if (state.settings.layoutStyle == TvHomeLayoutStyle.CLASSIC_DOCK) {
        val dockFirstFocus = remember { FocusRequester() }
        LaunchedEffect(state.dockApps.firstOrNull()?.id) {
            runCatching { dockFirstFocus.requestFocus() }
        }
        Box(modifier = Modifier.fillMaxSize()) {
            LazyRow(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(bottom = TvLayout.AppDockBottom),
                contentPadding = PaddingValues(horizontal = TvLayout.SafeHorizontal),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                itemsIndexed(state.dockApps.take(6), key = { _, app -> app.id }) { idx, app ->
                    Box(modifier = if (idx == 0) Modifier.focusRequester(dockFirstFocus).focusGroup() else Modifier) {
                        TvAppCard(
                            title = app.title,
                            icon = appFallbackIcon(app.id),
                            artworkUrl = app.artworkUrl,
                            accentColor = app.accentColor,
                            badge = app.badge,
                            onFocusChanged = { if (it) onFocusBackdrop(app.artworkUrl) },
                            onClick = { onAppClick(app) },
                        )
                    }
                }
                item(key = "all_apps") {
                    TvAllAppsTile(onClick = onOpenAllApps)
                }
            }
        }
        return
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = 128.dp, bottom = TvLayout.AppDockBottom + 16.dp),
        verticalArrangement = Arrangement.spacedBy(26.dp),
    ) {
        item(key = "hero") {
            val heroPreviewUrl = state.hero.previewStreamUrl ?: state.hero.trailerUrl
            val onHeroActivate: () -> Unit = {
                val startSec = resolveTvPreviewHandoffSeconds(
                    coordinator = previewCoordinator,
                    itemId = HERO_PREVIEW_ID,
                    fallbackResumePositionMs = state.hero.resumePositionMs,
                )
                if (onPreviewActivate != null) onPreviewActivate(null, startSec) else onHeroPrimary()
            }
            if (previewEnabled && !heroPreviewUrl.isNullOrBlank()) {
                val isTrailer = state.hero.previewStreamUrl.isNullOrBlank()
                var heroFocused by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                Box(
                    modifier = Modifier.fillMaxWidth().onFocusChanged { fs ->
                        val has = fs.hasFocus
                        if (has != heroFocused) {
                            heroFocused = has
                            if (has) {
                                previewCoordinator!!.onItemFocused(HERO_PREVIEW_ID, TvPreviewSurfaceKind.HERO_BANNER) {
                                    TvResolvedPreview.fromSpecFields(
                                        streamUrl = heroPreviewUrl,
                                        startPositionMs = if (isTrailer) 0L else state.hero.resumePositionMs,
                                        isTrailer = isTrailer,
                                    )
                                }
                            } else {
                                previewCoordinator!!.onItemBlurred(HERO_PREVIEW_ID)
                            }
                        }
                    },
                ) {
                    TvInlinePreviewHeroBackdrop(
                        previewState = previewState,
                        itemId = HERO_PREVIEW_ID,
                        onProgress = { pos, dur, playing, buf ->
                            previewCoordinator!!.onPlaybackPosition(HERO_PREVIEW_ID, pos, dur, playing, buf)
                        },
                        artworkSlot = {
                            TvHeroBannerCard(
                                title = state.hero.title,
                                subtitle = state.hero.subtitle,
                                ctaLabel = state.hero.primaryLabel,
                                onPrimaryClick = onHeroActivate,
                                secondaryLabel = state.hero.secondaryLabel,
                                onSecondaryClick = onHeroSecondary,
                            )
                        },
                        videoPlayerSlot = { ps, onProg -> previewVideoSlot!!(ps, onProg) },
                    )
                }
            } else {
                TvHeroBannerCard(
                    title = state.hero.title,
                    subtitle = state.hero.subtitle,
                    ctaLabel = state.hero.primaryLabel,
                    onPrimaryClick = onHeroActivate,
                    secondaryLabel = state.hero.secondaryLabel,
                    onSecondaryClick = onHeroSecondary,
                )
            }
        }
        item(key = "your_apps") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                LazyRow(
                    contentPadding = PaddingValues(horizontal = TvLayout.SafeHorizontal),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    items(state.dockApps, key = { it.id }) { app ->
                        TvAppCard(
                            title = app.title,
                            icon = appFallbackIcon(app.id),
                            artworkUrl = app.artworkUrl,
                            accentColor = app.accentColor,
                            badge = app.badge,
                            onFocusChanged = { if (it) onFocusBackdrop(app.artworkUrl) },
                            onClick = { onAppClick(app) },
                        )
                    }
                    item(key = "all_apps_tile") {
                        TvAllAppsTile(onClick = onOpenAllApps)
                    }
                }
            }
        }
        if (state.continueWatching.isNotEmpty()) {
            item(key = "continue") {
                TvShelfRow(title = "Continue Watching") {
                    items(state.continueWatching, key = { it.id }) { item ->
                        PreviewableMediaCard(
                            item = item,
                            landscape = true,
                            progress = item.progress,
                            previewEnabled = previewEnabled,
                            previewCoordinator = previewCoordinator,
                            previewState = previewState,
                            previewVideoSlot = previewVideoSlot,
                            onFocusBackdrop = onFocusBackdrop,
                            onActivate = { startSec ->
                                if (onPreviewActivate != null) onPreviewActivate(item.id, startSec)
                                else onMediaClick(item)
                            },
                        )
                    }
                }
            }
        }
        if (state.recommendations.isNotEmpty()) {
            item(key = "recs") {
                TvShelfRow(title = "Recommended for You") {
                    items(state.recommendations, key = { it.id }) { item ->
                        PreviewableMediaCard(
                            item = item,
                            landscape = item.landscape,
                            progress = item.progress,
                            previewEnabled = previewEnabled,
                            previewCoordinator = previewCoordinator,
                            previewState = previewState,
                            previewVideoSlot = previewVideoSlot,
                            onFocusBackdrop = onFocusBackdrop,
                            onActivate = { startSec ->
                                if (onPreviewActivate != null) onPreviewActivate(item.id, startSec)
                                else onMediaClick(item)
                            },
                        )
                    }
                }
            }
        }
        if (state.musicRow.isNotEmpty()) {
            item(key = "music") {
                TvShelfRow(title = "Music") {
                    items(state.musicRow, key = { it.id }) { item ->
                        TvMediaPosterCard(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.artworkUrl,
                            landscape = true,
                            onFocusChanged = { if (it) onFocusBackdrop(item.artworkUrl) },
                            onClick = { onMediaClick(item) },
                        )
                    }
                }
            }
        }
        if (state.haEntities.isNotEmpty()) {
            item(key = "ha") {
                TvShelfRow(title = "Home Assistant") {
                    items(state.haEntities, key = { it.entityId }) { entity ->
                        TvAppCard(
                            title = "${entity.name}\n${entity.stateLabel}",
                            icon = Icons.Default.Hub,
                            accentColor = if (entity.isActive) androidx.compose.ui.graphics.Color(0xFF1E3A5F) else androidx.compose.ui.graphics.Color(0xFF141C2A),
                            onClick = { onHaToggle(entity) },
                        )
                    }
                }
            }
        }
        item(key = "spacer") { Spacer(Modifier.height(12.dp)) }
    }
}

private const val HERO_PREVIEW_ID = "__hero__"

@Composable
private fun PreviewableMediaCard(
    item: TvMediaItemModel,
    landscape: Boolean,
    progress: Float,
    previewEnabled: Boolean,
    previewCoordinator: TvInlinePreviewCoordinator?,
    previewState: TvActivePreviewState,
    previewVideoSlot: (@Composable (TvActivePreviewState, (Long, Long, Boolean, Boolean) -> Unit) -> Unit)?,
    onFocusBackdrop: (String?) -> Unit,
    onActivate: (startSeconds: Double) -> Unit,
) {
    val streamUrl = item.previewStreamUrl ?: item.trailerUrl
    val isTrailer = item.previewStreamUrl.isNullOrBlank()
    var focused by remember(item.id) { mutableStateOf(false) }

    val handleFocus: (Boolean) -> Unit = { isFocused ->
        focused = isFocused
        if (isFocused) {
            onFocusBackdrop(item.artworkUrl)
            if (previewEnabled && !streamUrl.isNullOrBlank()) {
                previewCoordinator?.onItemFocused(item.id, TvPreviewSurfaceKind.SHELF_COVER) {
                    TvResolvedPreview.fromSpecFields(
                        streamUrl = streamUrl,
                        startPositionMs = if (isTrailer) 0L else item.resumePositionMs,
                        isTrailer = isTrailer,
                    )
                }
            }
        } else if (previewEnabled) {
            previewCoordinator?.onItemBlurred(item.id)
        }
    }

    val handleClick: () -> Unit = {
        val startSec = resolveTvPreviewHandoffSeconds(
            coordinator = previewCoordinator,
            itemId = item.id,
            fallbackResumePositionMs = item.resumePositionMs,
        )
        onActivate(startSec)
    }

    val card: @Composable () -> Unit = {
        TvMediaPosterCard(
            title = item.title,
            subtitle = item.subtitle,
            artworkUrl = item.artworkUrl,
            progress = progress,
            landscape = landscape,
            onFocusChanged = handleFocus,
            onClick = handleClick,
        )
    }

    if (previewEnabled && previewCoordinator != null && previewVideoSlot != null && !streamUrl.isNullOrBlank()) {
        val cardWidth = if (landscape) 220.dp else 148.dp
        val baseRatio = if (landscape) 16f / 9f else 2f / 3f
        TvInlinePreviewExpandableCover(
            focused = focused,
            previewState = previewState,
            itemId = item.id,
            baseAspectRatio = baseRatio,
            modifier = Modifier.width(cardWidth),
            onProgress = { pos, dur, playing, buf ->
                previewCoordinator.onPlaybackPosition(item.id, pos, dur, playing, buf)
            },
            artworkSlot = card,
            videoPlayerSlot = { ps, onProg -> previewVideoSlot(ps, onProg) },
        )
    } else {
        card()
    }
}
