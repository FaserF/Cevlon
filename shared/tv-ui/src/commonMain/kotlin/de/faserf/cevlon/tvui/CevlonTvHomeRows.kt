// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cevlon.tvui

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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import de.faserf.tvui.TvAllAppsTile
import de.faserf.tvui.TvAppCard
import de.faserf.tvui.TvHeroBannerCard
import de.faserf.tvui.TvLayout
import de.faserf.tvui.TvMediaPosterCard
import de.faserf.tvui.TvShelfRow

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
 * Shared 1:1 Android TV home layout:
 * - `CLASSIC_DOCK`: exact `docs/screenshots/home.webp` composition (open wallpaper canvas + floating bottom dock + All Apps grid tile).
 * - `GOOGLE_TV_TABS`: full Android TV home (hero carousel + floating Your Apps dock + Continue Watching + Recs + Music + HA).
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
) {
    if (state.settings.layoutStyle == TvHomeLayoutStyle.CLASSIC_DOCK) {
        Box(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .padding(start = TvLayout.SafeHorizontal, end = TvLayout.SafeHorizontal, bottom = TvLayout.AppDockBottom),
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                state.dockApps.take(6).forEach { app ->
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
                TvAllAppsTile(onClick = onOpenAllApps)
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
            TvHeroBannerCard(
                title = state.hero.title,
                subtitle = state.hero.subtitle,
                ctaLabel = state.hero.primaryLabel,
                onPrimaryClick = onHeroPrimary,
                secondaryLabel = state.hero.secondaryLabel,
                onSecondaryClick = onHeroSecondary,
            )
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
                        TvMediaPosterCard(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.artworkUrl,
                            progress = item.progress,
                            landscape = true,
                            onFocusChanged = { if (it) onFocusBackdrop(item.artworkUrl) },
                            onClick = { onMediaClick(item) },
                        )
                    }
                }
            }
        }
        if (state.recommendations.isNotEmpty()) {
            item(key = "recs") {
                TvShelfRow(title = "Recommended for You") {
                    items(state.recommendations, key = { it.id }) { item ->
                        TvMediaPosterCard(
                            title = item.title,
                            subtitle = item.subtitle,
                            artworkUrl = item.artworkUrl,
                            landscape = item.landscape,
                            onFocusChanged = { if (it) onFocusBackdrop(item.artworkUrl) },
                            onClick = { onMediaClick(item) },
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
