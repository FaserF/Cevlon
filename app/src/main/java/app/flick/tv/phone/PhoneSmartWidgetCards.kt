// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Lightbulb
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Thermostat
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.EcosystemOverlay
import app.flick.tv.home.WidgetDataRepository
import app.flick.tv.home.widgetHealthAccent
import coil.compose.AsyncImage
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinRecItem
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.designsystem.widgets.FaserfMediaPosterStrip
import de.faserf.designsystem.widgets.FaserfPosterItem
import de.faserf.designsystem.widgets.FaserfSlimWidgetStatusRow
import de.faserf.designsystem.widgets.FaserfSmartWidgetCard
import de.faserf.designsystem.widgets.FaserfWidgetHeader
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.mediahub.controller.FaserfPlaybackController
import kotlinx.coroutines.launch

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SmartWidgetM3Card(
    tile: PhoneGridItem.SmartWidgetTile,
    widgetContext: PhoneSmartWidgetContext,
    isResizing: Boolean,
    onLongClick: () -> Unit,
    onExitResize: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val eco = EcosystemConfigStore.get(context).current
    val board by WidgetDataRepository.state.collectAsState()
    val cs = MaterialTheme.colorScheme

    LaunchedEffect(context, german) {
        WidgetDataRepository.hydrateFromCache(context)
        WidgetDataRepository.refresh(context, german, force = false)
    }

    val smartId = PhoneSmartWidgetHelpers.parseSmartWidgetId(tile.widgetId)
    val snapshot = smartId?.let { board.snapshots[it] }
    val cardAccent = snapshot?.let { widgetHealthAccent(it.health) } ?: cs.primary

    FaserfSmartWidgetCard(
        modifier = modifier
            .fillMaxSize()
            .padding(5.dp)
            .combinedClickable(
                onClick = { if (isResizing) onExitResize() else routeSmartWidgetTap(tile.widgetId, widgetContext) },
                onLongClick = onLongClick,
            ),
        accent = cardAccent,
        cornerRadius = 24.dp,
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 10.dp),
        containerAlpha = 0.72f,
        isEditing = isResizing,
    ) {
        when (tile.widgetId.uppercase()) {
            "HOME_CONTROLS" -> SmartHomeWidgetContent(
                tile = tile, entities = widgetContext.haEntities, haConfigured = eco.haConfigured,
                german = german, isResizing = isResizing,
                onToggle = { entity -> PhoneHaptics.tick(view); widgetContext.onToggleHaEntity(entity) },
                onOpen = widgetContext.onOpenSmartHome,
            )
            "MEDIA_NOW_PLAYING" -> NowPlayingWidgetContent(
                tile = tile, controller = widgetContext.playbackController,
                isResizing = isResizing, german = german, onOpenHub = widgetContext.onOpenMediaHub,
            )
            "JELLYFIN_PICKS" -> JellyfinPicksWidgetContent(
                tile = tile, german = german, isResizing = isResizing,
                onOpenItem = { item -> widgetContext.onOpenCinemaItem?.invoke(item.id) ?: widgetContext.onOpenMediaHub() },
                onOpenHub = widgetContext.onOpenMediaHub,
            )
            "HERMES_AI" -> HermesAiWidgetContent(
                tile = tile, snapshot = snapshot, german = german, isResizing = isResizing,
                onAsk = widgetContext.onOpenHermes,
                onOpenSmartHome = widgetContext.onOpenSmartHome,
                onOpenFleet = { widgetContext.onOpenOverlay(EcosystemOverlay.Agents()) },
            )
            else -> LivePhoneSmartWidgetContent(
                tile = tile,
                eco = eco,
                weather = widgetContext.weather,
                haEntities = widgetContext.haEntities,
                snapshot = snapshot,
                dbfState = board.dbfState,
                german = german,
                isResizing = isResizing,
                onQuickAction = { wId, action ->
                    PhoneHaptics.tick(view)
                    scope.launch { WidgetDataRepository.executeQuickAction(context, wId, action.id, german) }
                },
                onRefresh = {
                    PhoneHaptics.tick(view)
                    scope.launch { WidgetDataRepository.refresh(context, german, force = true) }
                },
            )
        }
    }
}

@Composable
private fun SmartHomeWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    entities: List<HaLiveEntity>,
    haConfigured: Boolean,
    german: Boolean,
    isResizing: Boolean,
    onToggle: (HaLiveEntity) -> Unit,
    onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val maxItems = PhoneSmartWidgetHelpers.maxHaItemsForSpan(tile.spanX, tile.spanY)
    val featured = remember(entities, maxItems) { PhoneSmartWidgetHelpers.selectFeaturedHaEntities(entities, maxItems) }
    val summary = remember(entities, german) { PhoneSmartWidgetHelpers.haSummaryLabel(entities, german) }

    if (!haConfigured || featured.isEmpty()) {
        FaserfSlimWidgetStatusRow(
            title = tile.titleOverride.ifBlank { "Smart Home" },
            subtitle = if (haConfigured) {
                if (german) "Keine Favoriten synchronisiert" else "No favorites synced yet"
            } else {
                if (german) "Home Assistant verbinden" else "Connect Home Assistant"
            },
            icon = Icons.Rounded.Home,
            accent = cs.primary,
            actionLabel = if (haConfigured) (if (german) "Öffnen" else "Open") else (if (german) "Verbinden" else "Connect"),
            onAction = if (!isResizing) onOpen else null,
            modifier = Modifier.fillMaxWidth(),
        )
        return
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FaserfWidgetHeader(
            title = tile.titleOverride.ifBlank { "Smart Home" },
            icon = Icons.Rounded.Home,
            accent = cs.primary,
            badge = summary,
            showChevron = true,
        )
        val cols = if (tile.spanX >= 3) 3 else 2
        Column(modifier = Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            featured.chunked(cols).forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    rowItems.forEach { entity ->
                        HaControlPill(
                            entity = entity,
                            enabled = !isResizing,
                            onClick = { onToggle(entity) },
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                        )
                    }
                    repeat((cols - rowItems.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun HaControlPill(entity: HaLiveEntity, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val active = PhoneSmartWidgetHelpers.isEntityActive(entity)
    val icon = when (entity.domain) {
        "light" -> Icons.Rounded.Lightbulb
        "climate" -> Icons.Rounded.Thermostat
        "scene", "script" -> Icons.Rounded.AutoAwesome
        else -> Icons.Rounded.PowerSettingsNew
    }
    Row(
        modifier = modifier.clip(RoundedCornerShape(14.dp))
            .background(if (active) cs.primaryContainer else cs.surfaceContainerHighest.copy(alpha = 0.72f))
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, tint = if (active) cs.onPrimaryContainer else cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(entity.name, color = if (active) cs.onPrimaryContainer else cs.onSurface, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (entity.domain == "climate" && entity.currentTemp.isNotBlank()) "${entity.currentTemp}°" else entity.state,
                color = (if (active) cs.onPrimaryContainer else cs.onSurfaceVariant).copy(alpha = 0.8f),
                fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun NowPlayingWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    controller: FaserfPlaybackController?,
    isResizing: Boolean,
    german: Boolean,
    onOpenHub: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val bus by NowPlayingDreamBus.state.collectAsState()
    val uiState = controller?.uiState?.collectAsState()?.value
    val title = uiState?.track?.title?.takeIf { it.isNotBlank() } ?: bus?.title.orEmpty()
    val artist = uiState?.track?.artist?.takeIf { it.isNotBlank() } ?: bus?.artist.orEmpty()
    val artworkUrl = uiState?.track?.artworkUrl?.takeIf { it.isNotBlank() } ?: bus?.artworkUrl.orEmpty()
    val isPlaying = uiState?.isPlaying ?: (bus?.isPlaying == true)

    if (title.isBlank()) {
        FaserfSlimWidgetStatusRow(
            title = tile.titleOverride.ifBlank { if (german) "Aktuelle Wiedergabe" else "Nothing playing" },
            subtitle = if (german) "Media Hub öffnen" else "Open Media Hub",
            icon = Icons.Rounded.MusicNote,
            accent = cs.primary,
            actionLabel = if (tile.spanX >= 3) (if (german) "Öffnen" else "Browse") else null,
            onAction = if (!isResizing) onOpenHub else null,
        )
        return
    }

    Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(modifier = Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            if (artworkUrl.isNotBlank()) AsyncImage(model = artworkUrl, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Icon(Icons.Rounded.MusicNote, null, tint = cs.primary, modifier = Modifier.size(22.dp))
        }
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(title, color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (artist.isNotBlank()) Text(artist, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (controller != null && tile.spanX >= 3) {
            IconButton(onClick = { if (!isResizing) controller.skipPrevious() }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipPrevious, null, tint = cs.onSurface, modifier = Modifier.size(20.dp))
            }
        }
        if (controller != null) {
            FilledTonalIconButton(
                onClick = { if (!isResizing) controller.togglePlayPause() },
                colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer),
                modifier = Modifier.size(38.dp),
            ) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, modifier = Modifier.size(20.dp)) }
        }
        if (controller != null && tile.spanX >= 3) {
            IconButton(onClick = { if (!isResizing) controller.skipNext() }, modifier = Modifier.size(34.dp)) {
                Icon(Icons.Rounded.SkipNext, null, tint = cs.onSurface, modifier = Modifier.size(20.dp))
            }
        }
    }
}

@Composable
private fun JellyfinPicksWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    german: Boolean,
    isResizing: Boolean,
    onOpenItem: (JellyfinRecItem) -> Unit,
    onOpenHub: () -> Unit,
) {
    val context = LocalContext.current
    val cs = MaterialTheme.colorScheme
    var picks by remember { mutableStateOf(JellyfinRecommendationEngine.peekCached().take(4)) }

    LaunchedEffect(context) {
        if (picks.isEmpty()) {
            val eco = EcosystemConfigStore.get(context).current
            if (eco.jellyfinUrl.isNotBlank() && eco.jellyfinApiKey.isNotBlank()) {
                picks = runCatching {
                    JellyfinRecommendationEngine.fetchRecommendations(eco, forceRefresh = false, limit = 6)
                }.getOrDefault(emptyList()).take(4)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FaserfWidgetHeader(
            title = tile.titleOverride.ifBlank { if (german) "Jellyfin" else "Jellyfin Picks" },
            icon = Icons.Rounded.Movie,
            accent = cs.secondary,
            showChevron = true,
        )
        if (picks.isEmpty()) {
            FaserfSlimWidgetStatusRow(
                title = if (german) "Keine Vorschläge" else "No picks cached",
                subtitle = if (german) "Weiterschauen öffnen" else "Open continue watching",
                icon = Icons.Rounded.Movie,
                accent = cs.secondary,
                actionLabel = if (german) "Öffnen" else "Open",
                onAction = if (!isResizing) onOpenHub else null,
            )
        } else {
            val posterItems = remember(picks, isResizing) {
                picks.map { item ->
                    FaserfPosterItem(
                        id = item.id,
                        title = item.title,
                        imageUrl = item.backdropUrl,
                        onClick = { if (!isResizing) onOpenItem(item) },
                    )
                }
            }
            FaserfMediaPosterStrip(
                items = posterItems,
                modifier = Modifier.fillMaxWidth(),
                itemAspectRatio = 16f / 10f,
            ) { item, imgMod ->
                if (item.imageUrl.isNotBlank()) {
                    AsyncImage(model = item.imageUrl, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = imgMod)
                }
            }
        }
    }
}

@Composable
private fun HermesAiWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    snapshot: WidgetSnapshot?,
    german: Boolean,
    isResizing: Boolean,
    onAsk: () -> Unit,
    onOpenSmartHome: () -> Unit,
    onOpenFleet: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val accent = snapshot?.let { widgetHealthAccent(it.health) } ?: cs.tertiary
    val isNarrow = tile.spanX <= 2
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        FaserfWidgetHeader(
            title = tile.titleOverride.ifBlank { if (isNarrow) "Hermes" else "Hermes AI" },
            icon = Icons.Rounded.AutoAwesome,
            accent = accent,
            badge = snapshot?.badge?.takeIf(String::isNotBlank),
            badgeColor = accent,
        )
        snapshot?.headline?.takeIf { it.isNotBlank() && tile.spanY >= 2 }?.let { snippet ->
            Text(snippet, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp))
                .background(cs.tertiaryContainer.copy(alpha = 0.88f))
                .clickable(enabled = !isResizing) { onAsk() }
                .padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = cs.onTertiaryContainer, modifier = Modifier.size(14.dp))
            Text(
                text = when {
                    isNarrow && german -> "Fragen"
                    isNarrow -> "Ask"
                    german -> "Hermes fragen…"
                    else -> "Ask Hermes…"
                },
                color = cs.onTertiaryContainer,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
            )
        }
        if (tile.spanX >= 3 || tile.spanY >= 2) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (german) "Routinen" else "Routines", color = cs.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest).clickable(enabled = !isResizing) { onOpenSmartHome() }.padding(horizontal = 9.dp, vertical = 3.dp))
                Text(if (german) "Flotte" else "Fleet", color = cs.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest).clickable(enabled = !isResizing) { onOpenFleet() }.padding(horizontal = 9.dp, vertical = 3.dp))
            }
        }
    }
}
