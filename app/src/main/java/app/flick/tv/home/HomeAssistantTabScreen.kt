// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.ambilight.HaLightClient
import app.flick.tv.homeassistant.HaControl
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfig
import de.faserf.common.TuningConfigStore
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.tvui.control.TvControlCategory
import de.faserf.tvui.control.TvControlCenterScreen
import de.faserf.tvui.control.TvControlDetailOverlay
import de.faserf.tvui.control.TvControlStatusBadge
import de.faserf.tvui.control.TvControlTileModel
import de.faserf.tvui.control.TvControlToolItem
import de.faserf.tvui.control.TvControlToolsSheet
import de.faserf.tvui.control.TvControlUiState
import kotlinx.coroutines.launch

/**
 * Thin Android TV adapter hosting the centralized KMP [TvControlCenterScreen] for both
 * Home Assistant live entities and Google Home devices.
 *
 * Keeps all secondary actions inside a single D-pad-navigable Tools sheet, disables grid
 * Left/Right hijacking, and traps focus + Back inside every modal overlay.
 */
@Composable
fun HomeAssistantTabScreen(
    configStore: EcosystemConfigStore,
    controls: List<HaControl>,
    onToggleControl: (HaControl) -> Unit,
    onOpenDashboard: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenQrLogin: () -> Unit = {},
    ambilightEnabled: Boolean = false,
    onToggleAmbilight: () -> Unit = {},
    tuningStore: TuningConfigStore? = null,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onBackHome: () -> Unit,
    topContentInset: Dp = 0.dp,
    haLiveRepo: HaLiveStateRepository? = null,
    onMoveToHeader: (() -> Unit)? = null,
) {
    val cfg = configStore.current
    val tuning = tuningStore?.state?.collectAsState()?.value ?: TuningConfig()
    val pinnedSet = remember(tuning.haPinnedEntities) { HaEntityFilter.parseCsv(tuning.haPinnedEntities) }
    val hiddenSet = remember(tuning.haHiddenEntities) { HaEntityFilter.parseCsv(tuning.haHiddenEntities) }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val repo = haLiveRepo ?: remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.haLiveRepo ?: HaLiveStateRepository()
    }
    val snap by repo.state.collectAsStateWithLifecycle()
    val liveEntities = snap.entities
    val lightClient = remember(configStore) { HaLightClient(configStore) }
    val lightVisualCache = remember(lightClient) { HaLightVisualCache(lightClient) }
    val lightVisuals by lightVisualCache.visuals.collectAsStateWithLifecycle()
    DisposableEffect(lightClient) { onDispose { lightClient.close() } }

    var selectedCategoryId by remember { mutableStateOf("pinned") }
    var refreshKey by remember { mutableIntStateOf(0) }
    var optionsTarget by remember { mutableStateOf<HaLiveEntity?>(null) }
    var showTools by remember { mutableStateOf(false) }
    var showSpatialConfig by remember { mutableStateOf(false) }
    var showExclusionConfig by remember { mutableStateOf(false) }
    var showGoogleHomeSource by remember { mutableStateOf(false) }
    val ecosystemHost = remember(context) {
        (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
    }
    val configuredLamps = remember(tuning.ambilightRoomProfile, tuning.ambilightLampsJson) {
        de.faserf.ambilight.RoomPresets.resolveLamps(tuning.ambilightRoomProfile, tuning.ambilightLampsJson)
    }

    LaunchedEffect(cfg.haUrl, cfg.haToken) { repo.configure(cfg.haUrl, cfg.haToken); repo.setForeground(true) }
    LaunchedEffect(refreshKey) { if (refreshKey > 0) repo.refreshNow() }
    LaunchedEffect(liveEntities) {
        lightVisualCache.syncFromEntities(liveEntities)
        val onLights = liveEntities.filter { it.domain == "light" && it.state == "on" }.map { it.entityId }
        if (onLights.isNotEmpty() && cfg.haConfigured) lightVisualCache.hydrateVisibleColors(onLights)
    }
    LaunchedEffect(liveEntities.isNotEmpty()) {
        if (liveEntities.isNotEmpty() && selectedCategoryId == "pinned" &&
            liveEntities.none { it.entityId.lowercase() in pinnedSet }
        ) {
            selectedCategoryId = "active"
        }
    }
    LaunchedEffect(optionsTarget?.entityId) {
        val target = optionsTarget ?: return@LaunchedEffect
        if (target.domain == "light" && cfg.haConfigured) lightVisualCache.refreshSingle(target.entityId)
    }

    val adaptiveSwitches = remember(liveEntities) {
        liveEntities.filter { it.domain == "switch" && it.entityId.startsWith("switch.adaptive_lighting_", true) }.map { it.entityId }
    }
    val roomFilters = remember(liveEntities) { deriveHaRoomGroupFilters(liveEntities) }
    val categories = remember(liveEntities, roomFilters, pinnedSet, hiddenSet, tuning.haShowHidden) {
        buildList {
            add(TvControlCategory("pinned", "Pinned", "pinned", liveEntities.count { it.entityId.lowercase() in pinnedSet }, isSpecial = true))
            add(TvControlCategory("active", "Active", "active", liveEntities.count { it.state == "on" || it.state == "playing" || it.state == "open" }, isSpecial = true))
            roomFilters.forEach { rf ->
                add(TvControlCategory("room:${rf.token}", rf.label, "room", liveEntities.count { it.name.contains(rf.token, true) || it.entityId.contains(rf.token, true) }))
            }
            add(TvControlCategory("lights", "Lights", "light", liveEntities.count { it.domain == "light" }))
            add(TvControlCategory("switches", "Switches", "switch", liveEntities.count { it.domain == "switch" || it.domain == "cover" }))
            add(TvControlCategory("scenes", "Scenes", "scene", liveEntities.count { it.domain == "scene" || it.domain == "script" }))
            add(TvControlCategory("all", "All", "apps", liveEntities.size))
            if (tuning.haShowHidden) add(TvControlCategory("hidden", "Hidden", "hidden", hiddenSet.size))
        }
    }

    val filteredEntities = remember(liveEntities, selectedCategoryId, tuning.haSyncedEntities, tuning.haPinnedEntities, tuning.haHiddenEntities, tuning.haExcludedPatterns, tuning.haShowHidden) {
        val domainFiltered = when {
            selectedCategoryId == "pinned" -> liveEntities.filter { it.entityId.lowercase() in pinnedSet }
            selectedCategoryId == "active" -> liveEntities.filter { it.state == "on" || it.state == "playing" || it.state == "open" }
            selectedCategoryId.startsWith("room:") -> {
                val tok = selectedCategoryId.removePrefix("room:")
                liveEntities.filter { it.name.contains(tok, true) || it.entityId.contains(tok, true) }
            }
            selectedCategoryId == "lights" -> liveEntities.filter { it.domain == "light" }
            selectedCategoryId == "switches" -> liveEntities.filter { it.domain == "switch" || it.domain == "cover" }
            selectedCategoryId == "scenes" -> liveEntities.filter { it.domain == "scene" || it.domain == "script" }
            else -> liveEntities
        }
        HaEntityFilter.curateLive(
            items = domainFiltered,
            syncedCsv = tuning.haSyncedEntities,
            pinnedCsv = tuning.haPinnedEntities,
            hiddenCsv = tuning.haHiddenEntities,
            showHidden = tuning.haShowHidden,
            ignoreSyncedAllowlist = selectedCategoryId == "all" || selectedCategoryId == "hidden",
            onlyHidden = selectedCategoryId == "hidden",
            excludedPatternsCsv = tuning.haExcludedPatterns,
        ).take(60)
    }

    val tiles = remember(filteredEntities, controls, lightVisuals, pinnedSet, hiddenSet, liveEntities.isEmpty()) {
        if (filteredEntities.isNotEmpty()) {
            filteredEntities.map { ent ->
                val vis = lightVisuals[ent.entityId]
                TvControlTileModel(
                    id = ent.entityId,
                    name = ent.name,
                    domain = ent.domain,
                    stateLabel = ent.state.uppercase(),
                    isOn = ent.state == "on" || ent.state == "playing" || ent.state == "open",
                    isUnavailable = ent.state == "unavailable" || ent.state == "unknown",
                    isPinned = ent.entityId.lowercase() in pinnedSet,
                    isHidden = ent.entityId.lowercase() in hiddenSet,
                    brightnessPct = vis?.brightnessPct,
                    colorTempK = vis?.colorTempKelvin,
                    supportsBrightness = ent.domain == "light" && !ent.isOnOffOnly,
                    temperatureC = ent.currentTemp.toFloatOrNull(),
                    targetTempC = ent.targetTemp?.toFloat(),
                    iconKey = ent.domain,
                )
            }
        } else if (liveEntities.isEmpty()) {
            controls.map { ctrl ->
                TvControlTileModel(
                    id = ctrl.id,
                    name = ctrl.name,
                    domain = ctrl.id.substringBefore('.', "switch"),
                    stateLabel = ctrl.state.orEmpty().uppercase(),
                    isOn = ctrl.state == "on",
                    iconKey = ctrl.id.substringBefore('.', "switch"),
                )
            }
        } else {
            emptyList()
        }
    }

    val tools = remember(ambilightEnabled, showGoogleHomeSource, cfg.googleHomeEnabled, tuningStore != null, cfg.haConfigured) {
        listOf(
            TvControlToolItem("ambilight", "Ambilight", if (ambilightEnabled) "Active" else "Off", "ambilight", badge = if (ambilightEnabled) "ON" else "OFF", active = ambilightEnabled),
            TvControlToolItem("spatial", "Spatial Lamps", "Zones, presets & night cap", "light", visible = tuningStore != null),
            TvControlToolItem("exclusions", "Manage Exclusions", "Hide entities or glob patterns", "hidden", visible = tuningStore != null),
            TvControlToolItem("source", if (showGoogleHomeSource) "Switch to Home Assistant" else "Switch to Google Home", "Change smart home source", "source", active = showGoogleHomeSource, visible = cfg.googleHomeEnabled),
            TvControlToolItem("refresh", "Refresh Entities", "Sync latest states now", "refresh"),
            TvControlToolItem("kiosk", "Kiosk Dashboard", "Open ambient screensaver view", "dashboard"),
            TvControlToolItem("qr", "QR Sign-In", "Pair Home Assistant / Hub", "qr", visible = !cfg.haConfigured),
            TvControlToolItem("settings", "Settings", "Open launcher settings", "settings"),
        )
    }

    val anyOverlay = showTools || optionsTarget != null || showSpatialConfig || showExclusionConfig || showGoogleHomeSource
    val closeActiveOverlay: () -> Unit = {
        when {
            showExclusionConfig -> showExclusionConfig = false
            showSpatialConfig -> showSpatialConfig = false
            optionsTarget != null -> optionsTarget = null
            showTools -> showTools = false
            showGoogleHomeSource -> showGoogleHomeSource = false
        }
    }
    BackHandler(enabled = anyOverlay) { closeActiveOverlay() }

    fun adjustLight(entity: HaLiveEntity, deltaPct: Int) {
        val spec = configuredLamps.firstOrNull { it.entityId.equals(entity.entityId, ignoreCase = true) }
        val minB = spec?.minBrightnessPct ?: 10
        val maxB = spec?.maxBrightnessPct ?: 100
        val cur = lightVisuals[entity.entityId]?.brightnessPct ?: if (entity.state == "on") 50 else minB
        val nextPct = (cur + deltaPct).coerceIn(minB, maxB)
        lightVisualCache.applyOptimistic(entity.entityId, isOn = true, brightnessPct = nextPct)
        scope.launch {
            if (lightClient.setLightState(entity.entityId, brightnessPct = nextPct, transitionSeconds = 0.4)) {
                HaLightVisual.adaptiveLightingSwitchFor(entity.entityId, adaptiveSwitches)?.let { sw ->
                    lightClient.setAdaptiveLightingManualControl(sw, listOf(entity.entityId), true)
                }
            }
        }
    }

    Box(Modifier.fillMaxSize()) {
        if (showGoogleHomeSource && cfg.googleHomeEnabled && ecosystemHost != null) {
            de.faserf.googlehome.GoogleHomeScreen(
                driver = ecosystemHost.pluginRuntime.googleHomeRelayDriver,
                controller = ecosystemHost.pluginRuntime.geminiForHomeController,
                geminiVoiceEnabled = cfg.googleHomeGeminiVoiceEnabled,
                onSourceModeSelected = { mode ->
                    configStore.update { it.copy(googleHomeSourceMode = mode.toConfigValue()) }
                },
                onBack = { showGoogleHomeSource = false },
                isTv = true,
            )
        } else {
            TvControlCenterScreen(
                state = TvControlUiState(
                    title = "Control",
                    sourceLabel = "Home Assistant",
                    activeCount = liveEntities.count { it.state == "on" },
                    isLoading = snap.isSyncing && liveEntities.isEmpty(),
                    statusBadges = listOf(
                        TvControlStatusBadge("HA", cfg.haConfigured),
                        TvControlStatusBadge("MQTT", cfg.mqttConfigured),
                        TvControlStatusBadge("Hub", cfg.mediaHubConfigured),
                    ),
                    categories = categories,
                    selectedCategoryId = selectedCategoryId,
                    tiles = tiles,
                    tools = tools,
                    emptyTitle = if (snap.isSyncing) "Syncing live entities…" else "No entities here",
                    emptySubtitle = if (cfg.haConfigured) "Pick another room or category on the left." else "Open Tools → QR Sign-In to connect Home Assistant.",
                ),
                topContentInset = topContentInset,
                controlsEnabled = !anyOverlay,
                onMoveToHeader = onMoveToHeader,
                onBindFocusAction = onBindFocusAction,
                onSelectCategory = { selectedCategoryId = it },
                onToggleTile = { tile ->
                    val ent = liveEntities.firstOrNull { it.entityId == tile.id }
                    if (ent != null) {
                        scope.launch { repo.toggle(ent.entityId); if (ent.domain == "scene" || ent.domain == "script") refreshKey++ }
                    } else {
                        controls.firstOrNull { it.id == tile.id }?.let(onToggleControl)
                    }
                },
                onOpenTileDetail = { tile ->
                    optionsTarget = liveEntities.firstOrNull { it.entityId == tile.id }
                },
                onOpenTools = { showTools = true },
                modifier = Modifier.focusProperties { canFocus = !anyOverlay },
            )
        }

        if (showTools) {
            TvControlToolsSheet(
                title = "Control Tools",
                tools = tools,
                onInvokeTool = { tool ->
                    showTools = false
                    when (tool.id) {
                        "ambilight" -> onToggleAmbilight()
                        "spatial" -> showSpatialConfig = true
                        "exclusions" -> showExclusionConfig = true
                        "source" -> showGoogleHomeSource = !showGoogleHomeSource
                        "refresh" -> refreshKey++
                        "kiosk" -> onOpenDashboard()
                        "qr" -> onOpenQrLogin()
                        "settings" -> onOpenSettings()
                    }
                },
                onDismiss = { showTools = false },
            )
        }

        optionsTarget?.let { rawTarget ->
            val target = liveEntities.firstOrNull { it.entityId == rawTarget.entityId } ?: rawTarget
            val vis = lightVisuals[target.entityId]
            val model = TvControlTileModel(
                id = target.entityId,
                name = target.name,
                domain = target.domain,
                stateLabel = target.state.uppercase(),
                isOn = target.state == "on" || target.state == "playing" || target.state == "open",
                isPinned = target.entityId.lowercase() in pinnedSet,
                isHidden = target.entityId.lowercase() in hiddenSet,
                brightnessPct = vis?.brightnessPct,
                colorTempK = vis?.colorTempKelvin,
                supportsBrightness = target.domain == "light" && !target.isOnOffOnly,
                temperatureC = target.currentTemp.toFloatOrNull(),
                targetTempC = target.targetTemp?.toFloat(),
                iconKey = target.domain,
            )
            TvControlDetailOverlay(
                tile = model,
                onToggle = {
                    scope.launch { repo.toggle(target.entityId); refreshKey++ }
                    optionsTarget = null
                },
                onAdjustBrightness = { delta -> adjustLight(target, delta) },
                onApplyPreset = { preset ->
                    lightVisualCache.applyOptimistic(target.entityId, isOn = true, brightnessPct = preset.brightnessPct, colorTempKelvin = preset.colorTempK)
                    scope.launch {
                        lightClient.setLightState(target.entityId, brightnessPct = preset.brightnessPct, colorTempKelvin = preset.colorTempK, transitionSeconds = 0.5)
                        refreshKey++
                    }
                },
                onAdjustTemperature = { delta ->
                    val next = ((target.targetTemp ?: 20.0) + delta).coerceIn(5.0, 35.0)
                    scope.launch { repo.setClimateTemperature(target.entityId, next) }
                },
                onTogglePin = {
                    tuningStore?.update { it.copy(haPinnedEntities = HaEntityFilter.toggleCsvEntry(it.haPinnedEntities, target.entityId)) }
                    optionsTarget = null
                },
                onToggleHidden = {
                    tuningStore?.update { it.copy(haHiddenEntities = HaEntityFilter.toggleCsvEntry(it.haHiddenEntities, target.entityId)) }
                    optionsTarget = null
                },
                onDismiss = { optionsTarget = null },
            )
        }

        if (showSpatialConfig && tuningStore != null) {
            app.flick.tv.settings.SpatialLampSettingsDialog(
                tuningStore = tuningStore,
                availableLights = liveEntities.filter { it.domain == "light" && !it.isOnOffOnly }.map { it.entityId to it.name },
                onClose = { showSpatialConfig = false },
            )
        }

        if (showExclusionConfig && tuningStore != null) {
            app.flick.tv.settings.HaExclusionListDialog(
                tuningStore = tuningStore,
                configStore = configStore,
                onClose = { showExclusionConfig = false },
            )
        }
    }
}
