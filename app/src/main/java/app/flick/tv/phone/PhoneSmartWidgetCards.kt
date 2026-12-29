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
import de.faserf.common.widgets.ResolvedWidgetVisualConfig
import de.faserf.common.widgets.WidgetFreshnessState
import de.faserf.common.widgets.WidgetPresentationPolicy
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.common.widgets.WidgetTapBehavior
import de.faserf.common.widgets.WidgetTileConfigCodec
import de.faserf.designsystem.widgets.FaserfMediaPosterStrip
import de.faserf.designsystem.widgets.FaserfPosterItem
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.widgetui.FaserfResponsiveWidgetScope
import de.faserf.widgetui.FaserfUnifiedWidgetHeader
import de.faserf.widgetui.FaserfWidgetStatusBody
import de.faserf.widgetui.FaserfWidgetSurface
import de.faserf.widgetui.WidgetLayoutInfo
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
    onOpenStudio: ((Int) -> Unit)? = null,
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

    val tileConfig = remember(tile.configJson) { WidgetTileConfigCodec.decode(tile.configJson) }
    val smartId = PhoneSmartWidgetHelpers.parseSmartWidgetId(tile.widgetId)
    val snapshot = smartId?.let { board.snapshots[it] }
    val cardAccent = snapshot?.let { widgetHealthAccent(it.health) } ?: cs.primary
    val ambientTint = when (tile.widgetId.uppercase()) {
        "WEATHER" -> widgetContext.weather?.let {
            when {
                it.code >= 61 -> androidx.compose.ui.graphics.Color(0xFF38BDF8)
                it.isDay && it.code <= 2 -> androidx.compose.ui.graphics.Color(0xFFF59E0B)
                else -> androidx.compose.ui.graphics.Color(0xFF818CF8)
            }
        }
        "MEDIA_NOW_PLAYING" -> cs.tertiary
        "JELLYFIN_PICKS" -> cs.secondary
        else -> null
    }

    val handleTap: () -> Unit = {
        if (isResizing) {
            onExitResize()
        } else {
            when (tileConfig.data.tapBehavior) {
                WidgetTapBehavior.REFRESH_INLINE -> {
                    PhoneHaptics.tick(view)
                    scope.launch { WidgetDataRepository.refresh(context, german, force = true) }
                }
                WidgetTapBehavior.OPEN_STUDIO -> onOpenStudio?.invoke(0) ?: routeSmartWidgetTap(tile.widgetId, widgetContext)
                WidgetTapBehavior.RUN_PRIMARY_ACTION -> {
                    val act = snapshot?.actions?.firstOrNull()
                    if (act != null && smartId != null) {
                        PhoneHaptics.tick(view)
                        scope.launch { WidgetDataRepository.executeQuickAction(context, smartId, act.id, german) }
                    } else routeSmartWidgetTap(tile.widgetId, widgetContext)
                }
                WidgetTapBehavior.LAUNCH_APP -> {
                    val pkg = tileConfig.data.tapTargetPackage
                    val launch = if (pkg.isNotBlank()) context.packageManager.getLaunchIntentForPackage(pkg) else null
                    if (launch != null) runCatching { context.startActivity(launch) }
                    else routeSmartWidgetTap(tile.widgetId, widgetContext)
                }
                WidgetTapBehavior.OPEN_DEFAULT -> routeSmartWidgetTap(tile.widgetId, widgetContext)
            }
        }
    }

    FaserfWidgetSurface(
        modifier = modifier
            .fillMaxSize()
            .padding(4.dp)
            .combinedClickable(onClick = handleTap, onLongClick = onLongClick),
        healthAccent = cardAccent,
        visualOverride = tileConfig.visual,
        ambientTint = ambientTint,
        isEditing = isResizing,
    ) { visual, resolvedAccent ->
        FaserfResponsiveWidgetScope(modifier = Modifier.fillMaxSize(), density = visual.density) { layout ->
            when (tile.widgetId.uppercase()) {
                "HOME_CONTROLS" -> SmartHomeWidgetContent(
                    tile = tile, entities = widgetContext.haEntities, haConfigured = eco.haConfigured,
                    visual = visual, layout = layout, german = german, isResizing = isResizing,
                    onToggle = { entity -> PhoneHaptics.tick(view); widgetContext.onToggleHaEntity(entity) },
                    onOpen = widgetContext.onOpenSmartHome,
                )
                "MEDIA_NOW_PLAYING" -> NowPlayingWidgetContent(
                    tile = tile, controller = widgetContext.playbackController,
                    visual = visual, layout = layout,
                    isResizing = isResizing, german = german, onOpenHub = widgetContext.onOpenMediaHub,
                )
                "JELLYFIN_PICKS" -> JellyfinPicksWidgetContent(
                    tile = tile, visual = visual, layout = layout, german = german, isResizing = isResizing,
                    onOpenItem = { item -> widgetContext.onOpenCinemaItem?.invoke(item.id) ?: widgetContext.onOpenMediaHub() },
                    onOpenHub = widgetContext.onOpenMediaHub,
                )
                "HERMES_AI" -> HermesAiWidgetContent(
                    tile = tile, snapshot = snapshot, visual = visual, layout = layout, german = german, isResizing = isResizing,
                    onAsk = widgetContext.onOpenHermes,
                    onOpenSmartHome = widgetContext.onOpenSmartHome,
                    onOpenFleet = { widgetContext.onOpenOverlay(EcosystemOverlay.Agents()) },
                )
                "CUSTOM_METRIC" -> CustomMetricWidgetContent(
                    tileId = tile.id,
                    titleOverride = tile.titleOverride,
                    binding = tileConfig.data,
                    haEntities = widgetContext.haEntities,
                    visual = visual,
                    layout = layout,
                    german = german,
                    isResizing = isResizing,
                    onToggleHaEntity = { entity -> PhoneHaptics.tick(view); widgetContext.onToggleHaEntity(entity) },
                    onOpenStudio = { onOpenStudio?.invoke(1) },
                )
                else -> LivePhoneSmartWidgetContent(
                    tile = tile,
                    eco = eco,
                    weather = widgetContext.weather,
                    haEntities = widgetContext.haEntities,
                    snapshot = snapshot,
                    dbfState = board.dbfState,
                    visual = visual,
                    layout = layout,
                    dataBinding = tileConfig.data,
                    accentOverride = resolvedAccent,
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
}

@Composable
private fun SmartHomeWidgetContent(
    tile: PhoneGridItem.SmartWidgetTile,
    entities: List<HaLiveEntity>,
    haConfigured: Boolean,
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
    german: Boolean,
    isResizing: Boolean,
    onToggle: (HaLiveEntity) -> Unit,
    onOpen: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val maxItems = PhoneSmartWidgetHelpers.maxHaItemsForSpan(tile.spanX, tile.spanY)
    val featured = remember(entities, maxItems) { PhoneSmartWidgetHelpers.selectFeaturedHaEntities(entities, maxItems) }
    val summary = remember(entities, german) { PhoneSmartWidgetHelpers.haSummaryLabel(entities, german) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (visual.showHeader) {
            FaserfUnifiedWidgetHeader(
                title = tile.titleOverride.ifBlank { "Smart Home" },
                icon = Icons.Rounded.Home,
                accent = cs.primary,
                layout = layout,
                badge = if (featured.isNotEmpty()) summary else null,
                showChevron = true,
            )
        }
        if (!haConfigured || featured.isEmpty()) {
            androidx.compose.foundation.layout.Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                FaserfWidgetStatusBody(
                    title = if (haConfigured) (if (german) "Keine Favoriten" else "No favorites") else (if (german) "HA verbinden" else "Connect HA"),
                    subtitle = if (german) "Smart Home öffnen" else "Open Smart Home",
                    accent = cs.primary,
                    actionLabel = if (haConfigured) (if (german) "Öffnen" else "Open") else (if (german) "Setup" else "Setup"),
                    onAction = if (!isResizing) onOpen else null,
                    compact = layout.isCompactWidth,
                )
            }
            return@Column
        }
        val cols = if (tile.spanX >= 3) 3 else 2
        Column(modifier = Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            featured.chunked(cols).forEach { rowItems ->
                Row(modifier = Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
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
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.SpaceBetween) {
            if (visual.showHeader) {
                FaserfUnifiedWidgetHeader(
                    title = tile.titleOverride.ifBlank { if (german) "Wiedergabe" else "Now Playing" },
                    icon = Icons.Rounded.MusicNote,
                    accent = cs.primary,
                    layout = layout,
                )
            }
            androidx.compose.foundation.layout.Box(
                modifier = Modifier.fillMaxWidth().weight(1f),
                contentAlignment = Alignment.CenterStart,
            ) {
                FaserfWidgetStatusBody(
                    title = if (german) "Nichts läuft" else "Nothing playing",
                    subtitle = if (german) "Media Hub" else "Open Media Hub",
                    accent = cs.primary,
                    actionLabel = if (!layout.isCompactWidth) (if (german) "Öffnen" else "Browse") else null,
                    onAction = if (!isResizing) onOpenHub else null,
                    compact = layout.isCompactWidth,
                )
            }
        }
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
    visual: ResolvedWidgetVisualConfig,
    layout: WidgetLayoutInfo,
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

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (visual.showHeader) {
            FaserfUnifiedWidgetHeader(
                title = tile.titleOverride.ifBlank { if (german) "Jellyfin" else "Jellyfin Picks" },
                icon = Icons.Rounded.Movie,
                accent = cs.secondary,
                layout = layout,
                showChevron = true,
            )
        }
        if (picks.isEmpty()) {
            FaserfWidgetStatusBody(
                title = if (german) "Keine Vorschläge" else "No picks cached",
                subtitle = if (german) "Weiterschauen" else "Continue watching",
                accent = cs.secondary,
                actionLabel = if (german) "Öffnen" else "Open",
                onAction = if (!isResizing) onOpenHub else null,
                compact = layout.isCompactWidth,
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
                var posterFailed by remember(item.imageUrl) { mutableStateOf(false) }
                if (item.imageUrl.isNotBlank() && !posterFailed) {
                    AsyncImage(
                        model = item.imageUrl,
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        onError = { posterFailed = true },
                        modifier = imgMod,
                    )
                } else {
                    Box(
                        modifier = imgMod.background(cs.surfaceContainerHighest.copy(alpha = 0.85f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Rounded.Movie, contentDescription = null, tint = cs.onSurfaceVariant.copy(alpha = 0.65f), modifier = Modifier.size(22.dp))
                    }
                }
            }
        }
    }
}

