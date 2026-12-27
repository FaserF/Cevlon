// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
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
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.EcosystemOverlay
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.home.WidgetDataRepository
import app.flick.tv.home.widgetHealthAccent
import coil.compose.AsyncImage
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinRecItem
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.widgets.WidgetSnapshot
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
    val shape = RoundedCornerShape(24.dp)

    LaunchedEffect(context, german) {
        WidgetDataRepository.hydrateFromCache(context)
        WidgetDataRepository.refresh(context, german, force = false)
    }

    val smartId = PhoneSmartWidgetHelpers.parseSmartWidgetId(tile.widgetId)
    val snapshot = smartId?.let { board.snapshots[it] }

    Box(
        modifier = modifier
            .fillMaxSize()
            .padding(5.dp)
            .clip(shape)
            .background(cs.surfaceContainerHigh.copy(alpha = 0.85f))
            .border(
                width = if (isResizing) 2.dp else 1.dp,
                color = if (isResizing) cs.primary else cs.outlineVariant.copy(alpha = 0.34f),
                shape = shape,
            )
            .combinedClickable(
                onClick = { if (isResizing) onExitResize() else routeSmartWidgetTap(tile.widgetId, widgetContext) },
                onLongClick = onLongClick,
            )
            .padding(horizontal = 14.dp, vertical = 12.dp),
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
private fun WidgetCardHeader(
    icon: ImageVector,
    title: String,
    accent: Color,
    trailing: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(
            modifier = Modifier.size(26.dp).clip(CircleShape).background(accent.copy(alpha = 0.16f)),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, contentDescription = null, tint = accent, modifier = Modifier.size(15.dp)) }
        Text(
            text = title, color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
        )
        trailing?.invoke()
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

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        WidgetCardHeader(
            icon = Icons.Rounded.Home,
            title = tile.titleOverride.ifBlank { "Smart Home" },
            accent = cs.primary,
            trailing = {
                if (haConfigured && entities.isNotEmpty()) {
                    Text(
                        text = summary, color = cs.onSurfaceVariant, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1,
                        modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest.copy(alpha = 0.8f)).padding(horizontal = 8.dp, vertical = 2.dp),
                    )
                }
                Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(18.dp))
            },
        )
        if (!haConfigured || featured.isEmpty()) {
            Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.CenterStart) {
                Row(
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.primaryContainer)
                        .clickable(enabled = !isResizing) { onOpen() }.padding(horizontal = 14.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Rounded.Home, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(16.dp))
                    Text(
                        text = if (haConfigured) (if (german) "Steuerung öffnen" else "Open controls") else (if (german) "Home Assistant verbinden" else "Connect Home Assistant"),
                        color = cs.onPrimaryContainer, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    )
                }
            }
        } else {
            val cols = if (tile.spanX >= 3) 3 else 2
            Column(modifier = Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                featured.chunked(cols).forEach { rowItems ->
                    Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        rowItems.forEach { entity ->
                            HaControlPill(entity = entity, enabled = !isResizing, onClick = { onToggle(entity) }, modifier = Modifier.weight(1f).fillMaxHeight())
                        }
                        repeat((cols - rowItems.size).coerceAtLeast(0)) { Spacer(Modifier.weight(1f)) }
                    }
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
        modifier = modifier.clip(RoundedCornerShape(16.dp))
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
        Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Box(modifier = Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(cs.primary.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.MusicNote, null, tint = cs.primary, modifier = Modifier.size(20.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(tile.titleOverride.ifBlank { "Now Playing" }, color = cs.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                Text(if (german) "Tippen für Media Hub" else "Tap to open Media Hub", color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (tile.spanX >= 3) {
                Text(
                    if (german) "Öffnen" else "Browse", color = cs.onSecondaryContainer, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.secondaryContainer).clickable(enabled = !isResizing) { onOpenHub() }.padding(horizontal = 12.dp, vertical = 6.dp),
                )
            }
        }
    } else {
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
                IconButton(onClick = { if (!isResizing) controller.skipPrevious() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.SkipPrevious, null, tint = cs.onSurface, modifier = Modifier.size(20.dp))
                }
            }
            if (controller != null) {
                FilledTonalIconButton(
                    onClick = { if (!isResizing) controller.togglePlayPause() },
                    colors = IconButtonDefaults.filledTonalIconButtonColors(containerColor = cs.primaryContainer, contentColor = cs.onPrimaryContainer),
                    modifier = Modifier.size(40.dp),
                ) { Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, null, modifier = Modifier.size(22.dp)) }
            }
            if (controller != null && tile.spanX >= 3) {
                IconButton(onClick = { if (!isResizing) controller.skipNext() }, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Rounded.SkipNext, null, tint = cs.onSurface, modifier = Modifier.size(20.dp))
                }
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
    val maxCount = if (tile.spanX >= 3) 3 else 2
    var picks by remember { mutableStateOf(JellyfinRecommendationEngine.peekCached().take(maxCount)) }

    LaunchedEffect(context, maxCount) {
        if (picks.isEmpty()) {
            val eco = EcosystemConfigStore.get(context).current
            if (eco.jellyfinUrl.isNotBlank() && eco.jellyfinApiKey.isNotBlank()) {
                picks = runCatching {
                    JellyfinRecommendationEngine.fetchRecommendations(eco, forceRefresh = false, limit = 6)
                }.getOrDefault(emptyList()).take(maxCount)
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        WidgetCardHeader(
            icon = Icons.Rounded.Movie, title = tile.titleOverride.ifBlank { "Jellyfin Picks" }, accent = cs.secondary,
            trailing = { Icon(Icons.Rounded.ChevronRight, null, tint = cs.onSurfaceVariant, modifier = Modifier.size(16.dp)) },
        )
        if (picks.isEmpty()) {
            Row(modifier = Modifier.fillMaxWidth().weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (german) "Weiterschauen" else "Continue watching", color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Text(
                    if (german) "Öffnen" else "Open", color = cs.onSecondaryContainer, fontSize = 11.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.secondaryContainer).clickable(enabled = !isResizing) { onOpenHub() }.padding(horizontal = 10.dp, vertical = 4.dp),
                )
            }
        } else {
            Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                picks.forEach { item ->
                    Box(modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(12.dp)).background(cs.surfaceContainerHighest).clickable(enabled = !isResizing) { onOpenItem(item) }) {
                        if (item.backdropUrl.isNotBlank()) AsyncImage(model = item.backdropUrl, contentDescription = item.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        Box(modifier = Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xBB000000)))))
                        Text(item.title, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.BottomStart).padding(6.dp))
                    }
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
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        WidgetCardHeader(
            icon = Icons.Rounded.AutoAwesome,
            title = tile.titleOverride.ifBlank { "Hermes AI" },
            accent = accent,
            trailing = {
                snapshot?.badge?.takeIf(String::isNotBlank)?.let { b ->
                    Text(b, color = accent, fontSize = 9.5.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(accent.copy(alpha = 0.16f)).padding(horizontal = 7.dp, vertical = 2.dp))
                }
            },
        )
        snapshot?.headline?.takeIf { it.isNotBlank() && tile.spanY >= 2 }?.let { snippet ->
            Text(snippet, color = cs.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)).background(cs.tertiaryContainer.copy(alpha = 0.85f))
                .clickable(enabled = !isResizing) { onAsk() }.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = cs.onTertiaryContainer, modifier = Modifier.size(14.dp))
            Text(if (german) "Jarvis fragen…" else "Ask Jarvis…", color = cs.onTertiaryContainer, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (tile.spanX >= 3 || tile.spanY >= 2) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(if (german) "Routinen" else "Routines", color = cs.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest).clickable(enabled = !isResizing) { onOpenSmartHome() }.padding(horizontal = 9.dp, vertical = 3.dp))
                Text("Fleet", color = cs.onSurfaceVariant, fontSize = 10.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.clip(RoundedCornerShape(999.dp)).background(cs.surfaceContainerHighest).clickable(enabled = !isResizing) { onOpenFleet() }.padding(horizontal = 9.dp, vertical = 3.dp))
            }
        }
    }
}
