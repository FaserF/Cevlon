// SPDX-License-Identifier: MIT
package app.flick.tv.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.tv.material3.Text
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import app.flick.tv.R
import app.flick.tv.platform.TvIdlePowerController
import app.flick.tv.weather.WeatherReading
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.SmartFeedCard
import de.faserf.common.widgets.WidgetDesignSpec
import de.faserf.common.widgets.WidgetFreshnessFormatter
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.common.widgets.WidgetSpanHint
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.integration.transit.TransitLocationResolver
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Calendar
import java.util.Date

/**
 * Unified M3 Expressive Bento Smart Widgets Grid shared across Android TV & Pixel Phone.
 * - TV: 3-column Bento grid with hero/wide/compact spans & proper D-pad focus surfaces.
 * - Phone: Responsive 1–2 column grid with pull-to-refresh.
 * - Live-first partitioning: unconfigured integrations collapse cleanly into "Available to Connect".
 * - Shared [WidgetDataRepository] with disk cache, 2-min visible polling, and inline actions.
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun UniversalWidgetsGrid(
    cards: List<SmartFeedCard>,
    isPhone: Boolean,
    onOpenHa: () -> Unit,
    onOpenMedia: () -> Unit,
    onOpenRemote: () -> Unit,
    onSnoozeAlert: (String) -> Unit,
    onOpenHermes: () -> Unit = onOpenHa,
    onPrevMedia: () -> Unit = onOpenMedia,
    onToggleMedia: () -> Unit = onOpenMedia,
    onNextMedia: () -> Unit = onOpenMedia,
    weather: WeatherReading? = null,
    topContentInset: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycleOwner = LocalLifecycleOwner.current
    val configuration = LocalConfiguration.current
    val german = remember(configuration) { configuration.locales[0]?.language == "de" }
    val nowPlaying by NowPlayingDreamBus.state.collectAsState()
    val board by WidgetDataRepository.state.collectAsState()
    var prefs by remember(context) { mutableStateOf(SmartWidgetPrefsStore.load(context)) }
    var customizing by remember { mutableStateOf(false) }
    var showManager by remember { mutableStateOf(false) }
    var showUnconfigured by remember { mutableStateOf(false) }

    LaunchedEffect(context) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            WidgetDataRepository.hydrateFromCache(context)
        }
    }

    LaunchedEffect(lifecycleOwner, context, german) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                if (!isPhone) TvIdlePowerController.awaitActive()
                WidgetDataRepository.refresh(context, german, force = false)
                delay(WidgetDesignSpec.AUTO_REFRESH_INTERVAL_MS)
            }
        }
    }

    val ecoCfg by remember(context) { EcosystemConfigStore.get(context).state }.collectAsState()
    LaunchedEffect(board.actionFeedbackSeq) {
        if (board.actionFeedback.isNotBlank()) {
            delay(4_000L)
            WidgetDataRepository.clearActionFeedback()
        }
    }
    val stationEntry = remember(ecoCfg.dbfFavoriteStations, ecoCfg.dbfWalkTimeMinutes) {
        TransitLocationResolver.parseStationConfigs(ecoCfg.dbfFavoriteStations, ecoCfg.dbfWalkTimeMinutes).firstOrNull()
    }
    val station = stationEntry?.name.orEmpty()
    val walkMinutes = stationEntry?.walkMinutes ?: ecoCfg.dbfWalkTimeMinutes
    val jellyfinPicks = remember(board.lastRefreshEpochMs) { JellyfinRecommendationEngine.peekCached() }

    val alertCard = cards.firstOrNull { it.id == "ha_alert" }
    val calCard = cards.firstOrNull { it.id == "ha_calendar" }
    val weatherCard = cards.firstOrNull { it.id == "ha_weather" }
    val lightsCard = cards.firstOrNull { it.id == "ha_lights" }
    val mediaCard = cards.firstOrNull { it.id == "media_hub_smart" || it.id == "seerr_pick" }
    val unreadCount = board.snapshots[SmartWidgetId.LIVE_UPDATES]?.extraLines?.size ?: 0

    val configuredIds = remember(board.snapshots, ecoCfg, alertCard, lightsCard, jellyfinPicks, station) {
        buildSet {
            board.snapshots.forEach { (id, snap) -> if (snap.isConfigured) add(id) }
            if (ecoCfg.haConfigured || alertCard != null || lightsCard != null) add(SmartWidgetId.HOME_CONTROLS)
            if (station.isNotBlank()) add(SmartWidgetId.DBF_DEPARTURES)
            if (jellyfinPicks.isNotEmpty() || (ecoCfg.jellyfinUrl.isNotBlank() && ecoCfg.jellyfinApiKey.isNotBlank())) add(SmartWidgetId.JELLYFIN_PICKS)
        }
    }

    val hour = remember(board.lastRefreshEpochMs) { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val dateLabel = remember(context, board.lastRefreshEpochMs) { OsDateTimeFormat.formatFullDate(context, Date()) }
    val greeting = when (greetingResKey(hour)) {
        "morning" -> stringResource(R.string.greeting_morning)
        "afternoon" -> stringResource(R.string.greeting_afternoon)
        "evening" -> stringResource(R.string.greeting_evening)
        else -> stringResource(R.string.greeting_night)
    }

    val widgetCtx = remember(hour, alertCard, calCard, nowPlaying, lightsCard, unreadCount) {
        SmartWidgetContext(
            hourOfDay = hour,
            hasActiveAlert = alertCard != null,
            hasUpcomingEvent = calCard != null,
            isMediaPlaying = nowPlaying?.isPlaying == true,
            activeLightsCount = if (lightsCard != null) 1 else 0,
            unreadUpdatesCount = unreadCount,
        )
    }
    val orderedIds = remember(widgetCtx, prefs) { rankSmartWidgets(widgetCtx, prefs) }
    val partitioned = remember(orderedIds, configuredIds, prefs.pinnedIds) {
        partitionSmartWidgets(orderedIds, configuredIds, prefs.pinnedIds)
    }
    val updatedLabel = remember(board.lastRefreshEpochMs, german) {
        WidgetFreshnessFormatter.formatUpdatedLabel(board.lastRefreshEpochMs, german)
    }

    fun updatePrefs(next: SmartWidgetPrefs) {
        prefs = next
        SmartWidgetPrefsStore.save(context, next)
    }

    fun moveWidget(id: SmartWidgetId, delta: Int) {
        val active = partitioned.active
        val activeIdx = active.indexOf(id)
        val activeTarget = activeIdx + delta
        if (activeIdx < 0 || activeTarget !in active.indices) return
        val swapWith = active[activeTarget]
        val current = orderedIds.toMutableList()
        val idxA = current.indexOf(id)
        val idxB = current.indexOf(swapWith)
        if (idxA < 0 || idxB < 0) return
        current[idxA] = swapWith
        current[idxB] = id
        updatePrefs(prefs.copy(manualOrder = current))
    }

    fun openOverlayOr(overlay: EcosystemOverlay, fallback: () -> Unit) {
        (context.applicationContext as? FlickApplication)?.ecosystem?.openOverlay(overlay) ?: fallback()
    }

    val topPad = if (isPhone) 4.dp else topContentInset + 8.dp
    val horizPad = if (isPhone) 4.dp else 44.dp

    if (showManager) {
        WidgetManagerDialog(
            prefs = prefs,
            configuredIds = configuredIds,
            german = german,
            isPhone = isPhone,
            onUpdatePrefs = ::updatePrefs,
            onResetAll = {
                prefs = SmartWidgetPrefsStore.reset(context)
                showManager = false
            },
            onDismiss = { showManager = false },
        )
    }

    val gridBody: @Composable () -> Unit = {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val cols = when {
                !isPhone -> 3
                maxWidth >= 560.dp -> 2
                else -> 1
            }
            if (maxHeight > 0.dp && maxWidth > 0.dp) {
                LazyVerticalGrid(
                    columns = GridCells.Fixed(cols),
                    contentPadding = PaddingValues(top = topPad, start = horizPad, end = horizPad, bottom = 32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize(),
                ) {
                    item(key = "widgets_header", span = { GridItemSpan(cols) }) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        text = stringResource(R.string.widgets_title),
                                        color = Color.White,
                                        fontSize = if (isPhone) 20.sp else 26.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                    val sub = updatedLabel.ifBlank { stringResource(R.string.widgets_subtitle) }
                                    Text(sub, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = if (isPhone) 11.5.sp else 12.5.sp)
                                }
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    WidgetActionChip(
                                        label = if (board.isRefreshing) (if (german) "Lädt…" else "Syncing…") else (if (german) "Aktualisieren" else "Refresh"),
                                        accent = M3ExpressiveTokens.OnSurfaceSubtle,
                                        icon = Icons.Rounded.Refresh,
                                        isPhone = isPhone,
                                        onClick = { scope.launch { WidgetDataRepository.refresh(context, german, force = true) } },
                                    )
                                    WidgetActionChip(
                                        label = if (german) "Verwalten" else "Manage",
                                        accent = M3ExpressiveTokens.AccentSecondary,
                                        icon = Icons.Rounded.Widgets,
                                        isPhone = isPhone,
                                        onClick = { showManager = true },
                                    )
                                    WidgetActionChip(
                                        label = stringResource(if (customizing) R.string.widgets_done else R.string.widgets_customize),
                                        accent = if (customizing) FaserfDarkColors.Ok else M3ExpressiveTokens.AccentPrimary,
                                        icon = if (customizing) Icons.Rounded.Check else Icons.Rounded.Tune,
                                        isPhone = isPhone,
                                        onClick = { customizing = !customizing },
                                    )
                                }
                            }
                            if (board.actionFeedback.isNotBlank()) {
                                Text(
                                    text = board.actionFeedback,
                                    color = if (board.actionFeedbackIsError) M3Theme.colorScheme.error else FaserfDarkColors.Ok,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }
                    }

                    if (!board.hasLoadedOnce && board.snapshots.isEmpty()) {
                        item(key = "widgets_cold_skeleton", span = { GridItemSpan(cols) }) {
                            de.faserf.designsystem.glass.SkeletonWidgetGrid(columns = cols, count = if (isPhone) 4 else 6)
                        }
                    } else if (orderedIds.isEmpty()) {
                        item(key = "widgets_empty", span = { GridItemSpan(cols) }) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 12.dp)) {
                                Text(stringResource(R.string.widgets_hidden_empty), color = M3ExpressiveTokens.OnSurfaceMuted, fontSize = 13.5.sp)
                                WidgetActionChip(
                                    label = if (german) "Widgets verwalten" else "Manage Widgets",
                                    accent = M3ExpressiveTokens.AccentPrimary,
                                    icon = Icons.Rounded.Widgets,
                                    isPhone = isPhone,
                                    onClick = { showManager = true },
                                )
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = partitioned.active,
                            key = { _, id -> id.name },
                            span = { _, id ->
                                val span = when {
                                    cols == 1 -> 1
                                    id == SmartWidgetId.AT_A_GLANCE -> cols
                                    cols >= 3 && prefs.effectiveSpan(id) == WidgetSpanHint.WIDE -> 2
                                    else -> 1
                                }
                                GridItemSpan(span)
                            },
                        ) { index, id ->
                            val customizeBar: (@Composable () -> Unit)? = if (!customizing) null else ({
                                WidgetCustomizeBar(
                                    isPinned = id in prefs.pinnedIds,
                                    canMoveUp = index > 0,
                                    canMoveDown = index < partitioned.active.lastIndex,
                                    isPhone = isPhone,
                                    onTogglePin = {
                                        val nextPins = if (id in prefs.pinnedIds) prefs.pinnedIds - id else prefs.pinnedIds + id
                                        updatePrefs(prefs.copy(pinnedIds = nextPins))
                                    },
                                    onHide = { updatePrefs(prefs.copy(hiddenIds = prefs.hiddenIds + id)) },
                                    onMoveUp = { moveWidget(id, -1) },
                                    onMoveDown = { moveWidget(id, +1) },
                                )
                            })
                            val snap = board.snapshots[id]
                            val isLoading = board.isRefreshing && snap == null && !board.hasLoadedOnce
                            when (id) {
                                SmartWidgetId.AT_A_GLANCE -> AtAGlanceHeroWidget(
                                    greeting = greeting,
                                    dateLabel = dateLabel,
                                    weather = weather,
                                    weatherCard = weatherCard,
                                    highlightCard = alertCard ?: calCard ?: mediaCard,
                                    isPhone = isPhone,
                                    onClick = {
                                        when {
                                            alertCard != null -> onOpenHa()
                                            nowPlaying?.isPlaying == true -> onOpenMedia()
                                            else -> onOpenHa()
                                        }
                                    },
                                    customizeBar = customizeBar,
                                )
                                SmartWidgetId.WEATHER -> WeatherSmartWidget(weather, weatherCard, german, isPhone, onOpenHa, customizeBar)
                                SmartWidgetId.CALENDAR -> CalendarSmartWidget(calCard, isPhone, onOpenHa, customizeBar)
                                SmartWidgetId.HOME_CONTROLS -> HomeControlsWidget(alertCard, lightsCard, isPhone, onOpenHa, onSnoozeAlert, customizeBar)
                                SmartWidgetId.MEDIA_NOW_PLAYING -> MediaSmartWidget(
                                    nowPlaying, mediaCard, isPhone, onOpenMedia, onPrevMedia, onToggleMedia, onNextMedia, customizeBar,
                                )
                                SmartWidgetId.QUICK_ACTIONS -> QuickActionsWidget(isPhone, onOpenHa, onOpenMedia, onOpenRemote, onOpenHermes, customizeBar)
                                SmartWidgetId.JELLYFIN_PICKS -> JellyfinPicksBentoWidget(snap, jellyfinPicks, german, isPhone, onOpenMedia, customizeBar)
                                SmartWidgetId.HERMES_AI -> HermesAiBentoWidget(
                                    snapshot = snap,
                                    german = german,
                                    isPhone = isPhone,
                                    onOpenHermes = onOpenHermes,
                                    onOpenFleet = { openOverlayOr(EcosystemOverlay.Agents(), onOpenRemote) },
                                    onOpenHa = onOpenHa,
                                    customizeBar = customizeBar,
                                )
                                SmartWidgetId.FLEET_STATUS -> FleetStatusBentoWidget(
                                    snapshot = snap,
                                    german = german,
                                    isPhone = isPhone,
                                    onOpenFleet = { openOverlayOr(EcosystemOverlay.Agents(), onOpenRemote) },
                                    customizeBar = customizeBar,
                                )
                                SmartWidgetId.LIVE_UPDATES -> LiveUpdatesBentoWidget(
                                    snapshot = snap,
                                    german = german,
                                    isPhone = isPhone,
                                    onOpenUpdates = { openOverlayOr(EcosystemOverlay.AiNotificationHub(), onOpenHa) },
                                    customizeBar = customizeBar,
                                )
                                SmartWidgetId.DBF_DEPARTURES -> DbfDeparturesBentoWidget(
                                    station = station,
                                    walkMinutes = walkMinutes,
                                    state = board.dbfState,
                                    german = german,
                                    isPhone = isPhone,
                                    onRefresh = { scope.launch { WidgetDataRepository.refresh(context, german, force = true) } },
                                    onClick = { openOverlayOr(EcosystemOverlay.DbfDepartures, onOpenHa) },
                                    customizeBar = customizeBar,
                                )
                                SmartWidgetId.CUSTOM_METRIC -> CustomMetricBentoCard(
                                    snapshot = snap,
                                    isLoading = isLoading,
                                    german = german,
                                    isPhone = isPhone,
                                    customizeBar = customizeBar,
                                )
                                else -> RenderLiveIntegrationCard(
                                    id = id,
                                    snapshot = snap,
                                    isLoading = isLoading,
                                    german = german,
                                    isPhone = isPhone,
                                    onClick = {
                                        when (id) {
                                            SmartWidgetId.PRIVATE_DNS -> openOverlayOr(EcosystemOverlay.PrivateDns, onOpenRemote)
                                            SmartWidgetId.TAILSCALE -> openOverlayOr(EcosystemOverlay.Tailscale, onOpenHa)
                                            else -> openOverlayOr(EcosystemOverlay.IntegrationsHub, onOpenHa)
                                        }
                                    },
                                    onAction = { action ->
                                        scope.launch { WidgetDataRepository.executeQuickAction(context, id, action.id, german) }
                                    },
                                    customizeBar = customizeBar,
                                )
                            }
                        }

                        if (partitioned.unconfigured.isNotEmpty()) {
                            item(key = "unconfigured_toggle", span = { GridItemSpan(cols) }) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (german) "Verfügbar zum Verbinden (${partitioned.unconfigured.size})"
                                        else "Available to Connect (${partitioned.unconfigured.size})",
                                        color = M3ExpressiveTokens.OnSurfaceMuted,
                                        fontSize = if (isPhone) 13.sp else 14.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    WidgetActionChip(
                                        label = if (showUnconfigured) (if (german) "Ausblenden" else "Collapse") else (if (german) "Anzeigen" else "Show"),
                                        accent = M3ExpressiveTokens.OnSurfaceSubtle,
                                        icon = if (showUnconfigured) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore,
                                        isPhone = isPhone,
                                        onClick = { showUnconfigured = !showUnconfigured },
                                    )
                                }
                            }
                            if (showUnconfigured) {
                                itemsIndexed(
                                    items = partitioned.unconfigured,
                                    key = { _, id -> "avail_${id.name}" },
                                ) { _, id ->
                                    val openSetupTarget: () -> Unit = {
                                        when (id) {
                                            SmartWidgetId.TAILSCALE -> openOverlayOr(EcosystemOverlay.Tailscale, onOpenHa)
                                            SmartWidgetId.DBF_DEPARTURES -> openOverlayOr(EcosystemOverlay.DbfDepartures, onOpenHa)
                                            SmartWidgetId.FLEET_STATUS -> openOverlayOr(EcosystemOverlay.Agents(), onOpenRemote)
                                            SmartWidgetId.HERMES_AI -> onOpenHermes()
                                            SmartWidgetId.JELLYFIN_PICKS -> onOpenMedia()
                                            else -> openOverlayOr(EcosystemOverlay.IntegrationsHub, onOpenHa)
                                        }
                                    }
                                    IntegrationBentoWidgetCard(
                                        title = widgetFallbackTitle(id, german),
                                        subtitle = widgetFallbackSubtitle(id, german),
                                        badge = if (german) "VERBINDEN" else "CONNECT",
                                        accent = M3Theme.colorScheme.outline,
                                        icon = widgetIconFor(id),
                                        isPhone = isPhone,
                                        onClick = openSetupTarget,
                                        actions = listOf(
                                            de.faserf.common.widgets.WidgetActionSpec(
                                                id = "setup",
                                                label = if (german) "Einrichten" else "Set up",
                                                isPrimary = false,
                                            ),
                                        ),
                                        onAction = { openSetupTarget() },
                                        german = german,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (isPhone) {
        PullToRefreshBox(
            isRefreshing = board.isRefreshing,
            onRefresh = { scope.launch { WidgetDataRepository.refresh(context, german, force = true) } },
            modifier = modifier.fillMaxSize(),
        ) { gridBody() }
    } else {
        Column(modifier = modifier.fillMaxSize()) { gridBody() }
    }
}
