// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cevlon.tvui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import de.faserf.tvui.TvAppCard
import de.faserf.tvui.TvLayout
import de.faserf.tvui.TvMediaPosterCard
import de.faserf.tvui.TvSettingRow
import de.faserf.tvui.TvShelfRow

/** Unified 10-ft sub-tabs sharing exact spacing, scrim, and card focus behavior across platforms. */
@Composable
fun CevlonTvSubTabContent(
    tab: TvLauncherTab,
    state: CevlonTvUiState,
    onFocusBackdrop: (String?) -> Unit,
    onMediaClick: (TvMediaItemModel) -> Unit,
    onHaToggle: (TvHaTileModel) -> Unit,
    onStoreInstall: (TvStoreEntryModel) -> Unit,
    onAppClick: (TvAppTileModel) -> Unit,
    hermesSlot: (@Composable () -> Unit)? = null,
    subTabOverrideSlot: (@Composable (TvLauncherTab) -> Unit)? = null,
) {
    if (subTabOverrideSlot != null && tab != TvLauncherTab.STORE) {
        subTabOverrideSlot(tab)
        return
    }
    when (tab) {
        TvLauncherTab.FOR_YOU -> Unit
        TvLauncherTab.MOVIES, TvLauncherTab.SERIES, TvLauncherTab.LIVE_TV -> {
            val pool = (state.continueWatching + state.recommendations).distinctBy { it.id }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = TvLayout.SubTabTopInset + 16.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (pool.isEmpty()) {
                    item {
                        Text(
                            "Connect Jellyfin / Media Hub in Settings to populate ${tab.label}.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = TvLayout.SafeHorizontal),
                        )
                    }
                } else {
                    item {
                        TvShelfRow(title = tab.label) {
                            items(pool, key = { it.id }) { item ->
                                TvMediaPosterCard(
                                    title = item.title,
                                    subtitle = item.subtitle,
                                    artworkUrl = item.artworkUrl,
                                    progress = item.progress,
                                    landscape = tab == TvLauncherTab.LIVE_TV || item.landscape,
                                    onFocusChanged = { if (it) onFocusBackdrop(item.artworkUrl) },
                                    onClick = { onMediaClick(item) },
                                )
                            }
                        }
                    }
                }
            }
        }
        TvLauncherTab.MUSIC -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(top = TvLayout.SubTabTopInset + 16.dp, bottom = 48.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                if (state.musicRow.isEmpty()) {
                    item(key = "music_empty") {
                        Text(
                            "No music tracks synced yet. Connect a music provider in Settings.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = TvLayout.SafeHorizontal),
                        )
                    }
                } else {
                    item {
                        TvShelfRow(title = "Music Library") {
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
            }
        }
        TvLauncherTab.HOME -> {
            val selectedCatState = androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("all") }
            val selectedCat = selectedCatState.value
            val activeCount = state.haEntities.count { it.isActive }
            val visibleEntities = androidx.compose.runtime.remember(state.haEntities, selectedCat) {
                when (selectedCat) {
                    "active" -> state.haEntities.filter { it.isActive }
                    else -> state.haEntities
                }
            }
            val tiles = androidx.compose.runtime.remember(visibleEntities) {
                visibleEntities.map { ent ->
                    val dom = ent.entityId.substringBefore('.', "switch")
                    de.faserf.tvui.control.TvControlTileModel(
                        id = ent.entityId,
                        name = ent.name,
                        domain = dom,
                        stateLabel = ent.stateLabel,
                        isOn = ent.isActive,
                        iconKey = dom,
                    )
                }
            }
            val controlState = de.faserf.tvui.control.TvControlUiState(
                title = "Control",
                sourceLabel = "Home Assistant",
                activeCount = activeCount,
                categories = listOf(
                    de.faserf.tvui.control.TvControlCategory("all", "All", "apps", state.haEntities.size, isSpecial = true),
                    de.faserf.tvui.control.TvControlCategory("active", "Active", "active", activeCount, isSpecial = true),
                ),
                selectedCategoryId = selectedCat,
                tiles = tiles,
            )
            de.faserf.tvui.control.TvControlCenterScreen(
                state = controlState,
                topContentInset = TvLayout.SubTabTopInset,
                onSelectCategory = { selectedCatState.value = it },
                onToggleTile = { tile ->
                    state.haEntities.firstOrNull { it.entityId == tile.id }?.let(onHaToggle)
                },
                onOpenTileDetail = { tile ->
                    state.haEntities.firstOrNull { it.entityId == tile.id }?.let(onHaToggle)
                },
                onOpenTools = {},
            )
        }
        TvLauncherTab.HERMES -> {
            if (hermesSlot != null) {
                hermesSlot()
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = TvLayout.SubTabTopInset + 16.dp, start = TvLayout.SafeHorizontal, end = TvLayout.SafeHorizontal),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        TvAppCard(
                            title = "Open Hermes AI Assistant",
                            icon = Icons.Default.SmartToy,
                            tileWidth = 260.dp,
                            accentColor = MaterialTheme.colorScheme.primaryContainer,
                            onClick = {
                                state.allApps.firstOrNull { it.id.contains("hermes") }?.let(onAppClick)
                            },
                        )
                    }
                }
            }
        }
        TvLauncherTab.STORE -> {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = TvLayout.SafeHorizontal,
                    end = TvLayout.SafeHorizontal,
                    top = TvLayout.SubTabTopInset + 16.dp,
                    bottom = 48.dp,
                ),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (state.storeEntries.isEmpty()) {
                    item(key = "store_empty") {
                        Text(
                            "No store items available right now. Check your connection or refresh.",
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    items(state.storeEntries, key = { it.id }) { entry ->
                        TvSettingRow(
                            title = entry.title,
                            subtitle = "${entry.kind} · ${entry.description}",
                            trailingText = if (entry.installed) "Installed" else "Install",
                            selected = entry.installed,
                            onClick = { onStoreInstall(entry) },
                        )
                    }
                }
            }
        }
    }
}
