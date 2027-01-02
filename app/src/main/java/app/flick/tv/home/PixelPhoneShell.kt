// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Intent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.AgyCompanionHost; import app.flick.tv.AgyConditionalAlertPill; import app.flick.tv.AgyMinusOneCardHost
import app.flick.tv.EcosystemOverlay; import app.flick.tv.FlickApplication; import app.flick.tv.R; import app.flick.tv.apps.AppEntry
import app.flick.tv.cast.UniversalHandoffSheetHost; import app.flick.tv.homeassistant.HaControl
import app.flick.tv.phone.*
import app.flick.tv.weather.WeatherReading
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.components.MorphingPlayerSheetHost
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.motion.faserfGyroParallax
import de.faserf.designsystem.motion.rememberParallaxSensorState
import de.faserf.designsystem.motion.faserfSharedCardBounds
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.launcherux.VirtualApps
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.phone.ImmersiveMiniPlayer
import de.faserf.mediahub.phone.ImmersivePlayerOverlay
import de.faserf.pixelai.AppPredictionBridge
import de.faserf.pixelai.GeminiAppBridge
import de.faserf.pixelai.GeminiLaunchAction
import de.faserf.pixelai.PredictedApp
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Smartphone Launcher Shell:
 * - State slicing (`collectAsStateWithLifecycle` + `snapshotFlow`)
 * - Compact `ImmersiveMiniPlayer` above Hotseat & QSB
 * - Drag-to-Dock support + visible editable dock during `editMode`
 * - Touch-native `PhoneSmartHomeSheet` Control Center
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PixelPhoneShell(
    apps: List<AppEntry>,
    configStore: EcosystemConfigStore,
    playbackController: FaserfPlaybackController? = null,
    homeShortcutVersion: Int = 0,
    weather: WeatherReading? = null,
    homeControls: List<HaControl> = emptyList(),
    onToggleHomeControl: (HaControl) -> Unit = {},
    onOpenWallpaperPicker: (() -> Unit)? = null,
    onOpenHomeSettings: (() -> Unit)? = null,
    onBindBackdropProgressProvider: (() -> Float) -> Unit = {},
    onBindParallaxProvider: (() -> Float) -> Unit = {},
    onLaunchApp: (AppEntry) -> Unit,
    onOpenHermes: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenQrLogin: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier,
    onOpenCinemaItem: ((String) -> Unit)? = null,
    heroBrowse: HeroWallpaperController? = null,
) {
    val context = LocalContext.current; val view = LocalView.current; val density = LocalDensity.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val configuration = LocalConfiguration.current; val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current; val focusManager = LocalFocusManager.current
    val cfg by configStore.state.collectAsStateWithLifecycle()
    val prefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val phoneCfg by prefsStore.state.collectAsStateWithLifecycle()
    val workspaceStore = remember(context) { PhoneWorkspaceStore.get(context) }
    val workspace by workspaceStore.state.collectAsStateWithLifecycle()
    val badges by LauncherNotificationListenerService.badges.collectAsStateWithLifecycle()
    val glassTier = remember(context) { FaserfGlassTier.detect(context) }
    val ecosystem = remember(context) { (context.applicationContext as? FlickApplication)?.ecosystem }
    val emptyTuning = remember { kotlinx.coroutines.flow.MutableStateFlow(de.faserf.common.TuningConfig()) }
    val tuning by (ecosystem?.tuning?.state ?: emptyTuning).collectAsStateWithLifecycle()
    val hubSettingsLabel = stringResource(R.string.vapp_hub_settings_short)
    val displayApps = remember(apps, hubSettingsLabel) {
        apps.map { if (it.packageName == VirtualApps.LAUNCHER_PKG) it.copy(name = hubSettingsLabel) else it }
    }
    val viewportMetrics = rememberPhonePostureViewport(
        isTvHardware = DeviceModeHelper.isTvHardware(context), formFactorOverride = cfg.formFactorOverride,
    )
    val isBubble = viewportMetrics.isFloatingBubbleViewport
    val effectiveCols = if (phoneCfg.autoDpiGrid) viewportMetrics.recommendedColumns else phoneCfg.gridColumns
    val effectiveRows = if (phoneCfg.autoDpiGrid) viewportMetrics.recommendedRows else phoneCfg.gridRows
    val effectiveCompact = phoneCfg.compactMargins || tuning.uiCompact
    val effectivePhoneCfg = remember(phoneCfg, effectiveCols, effectiveRows, effectiveCompact) {
        phoneCfg.copy(gridColumns = effectiveCols, gridRows = effectiveRows, compactMargins = effectiveCompact)
    }
    LaunchedEffect(displayApps, effectiveCols, effectiveRows, phoneCfg.dockSlots, workspace.items.isEmpty()) {
        workspaceStore.syncGridLayout(displayApps, cfg, effectiveCols, effectiveRows, phoneCfg.dockSlots)
    }
    LaunchedEffect(cfg.activePreset) { prefsStore.applyPresetWorkProfileMode(cfg.activePreset, forceOverride = false) }
    LaunchedEffect(displayApps.size) { if (displayApps.isNotEmpty()) PhoneAppSearchIndexer.indexApps(context, displayApps) }
    val appsByPkg = remember(displayApps) { buildPersonalPreferredMap(displayApps) }
    val appsByRef = remember(displayApps) { buildProfileEntryMap(displayApps) }
    val aiLabel = if (cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI) "Gemini" else "Hermes"
    val screenHeightPx = with(density) { configuration.screenHeightDp.dp.toPx() }.coerceAtLeast(600f)
    val predBridge = remember(context) { AppPredictionBridge(context) }
    var predictedRaw by remember { mutableStateOf<List<PredictedApp>>(emptyList()) }
    var usageSuggested by remember { mutableStateOf<List<AppEntry>>(emptyList()) }
    DisposableEffect(predBridge) { onDispose { predBridge.release() } }
    LaunchedEffect(displayApps.size) {
        predBridge.fetchSuggestions("hotseat", 8, emptySet()) { predictedRaw = it }
        usageSuggested = PhoneUsageScorer.rankSuggested(context, displayApps, limit = 8)
    }
    val predictedApps = remember(predictedRaw, usageSuggested, appsByPkg, displayApps, badges, phoneCfg.pixelOnDeviceAiEnabled, phoneCfg.workProfileMode, cfg.haConfigured) {
        val ctx = if (phoneCfg.pixelOnDeviceAiEnabled) ContextualAppPredictor.rankApps(displayApps, predictedRaw.map { it.packageName }, badges, ContextualAppPredictor.readSignals(context, cfg.haConfigured), ContextualAppPredictor.loadHistory(context), phoneCfg.excludedPackages, 8) else emptyList()
        val dedupe: (AppEntry) -> Any = { if (phoneCfg.workProfileMode == PhoneWorkProfileMode.DUPLICATE) PhoneAppRef.fromEntry(it) else it.packageName }
        val merged = (ctx + predictedRaw.mapNotNull { appsByPkg[it.packageName] } + usageSuggested).distinctBy(dedupe)
        if (merged.size >= 6) merged else (merged + PixelPhoneDefaults.resolveSuggested(displayApps, emptyList())).distinctBy(dedupe) }
    val hasMinusOne = !cfg.appsOnlyMode
    val minusOneOffset = if (hasMinusOne) 1 else 0
    val homePagerIndex = (workspace.defaultHomePage + minusOneOffset).coerceIn(minusOneOffset, workspace.pageCount + minusOneOffset - 1)
    val totalPagerPages = workspace.pageCount + minusOneOffset
    val pagerState = rememberPagerState(initialPage = homePagerIndex, pageCount = { totalPagerPages })
    val (widgetHost, placeWidget) = rememberPhoneWidgetBinder(
        context = context, workspaceStore = workspaceStore, gridColumns = effectiveCols,
        gridRows = effectiveRows, currentPageIndex = { (pagerState.currentPage - minusOneOffset).coerceAtLeast(0) },
    )
    val drawerMotion = remember(scope) { PhoneDrawerMotion(scope) { screenHeightPx } }
    var searchQuery by remember { mutableStateOf("") }; var focusSearchTrigger by remember { mutableIntStateOf(0) }
    var playerExpanded by remember { mutableStateOf(false) }; var popupTarget by remember { mutableStateOf<PhonePopupTarget?>(null) }
    var openFolder by remember { mutableStateOf<PhoneOpenFolderTarget?>(null) }; var editMode by remember { mutableStateOf(false) }
    val showTwoPane = hasMinusOne && viewportMetrics.supportsTwoPaneDetail && pagerState.currentPage >= minusOneOffset && !editMode
    var resizingWidgetId by remember { mutableStateOf<String?>(null) }; var draggingTile by remember { mutableStateOf(false) }
    var showWidgetPicker by remember { mutableStateOf(false) }; var showSmartHomeSheet by remember { mutableStateOf(false) }; var showHomeMenu by remember { mutableStateOf(false) }
    var widgetFilterPkg by remember { mutableStateOf<String?>(null) }
    val tileSwipeCoordinator = remember { app.flick.tv.phone.HomeTileSwipeCoordinator() }
    val globalWidgetTheme = app.flick.tv.phone.rememberDefaultedGlobalWidgetTheme(phoneCfg.globalWidgetThemeJson)
    app.flick.tv.phone.AutoConsolidateWorkspaceV2Effect(workspaceStore, workspace, effectiveCols, effectiveRows, phoneCfg.showTopSmartSpace, ecosystem != null)
    val discoverCfg by remember(context) { app.flick.tv.phone.DiscoverAndSmartSpaceStore.get(context) }.discover.collectAsStateWithLifecycle()
    var studioTarget by remember { mutableStateOf<Pair<PhoneGridItem.SmartWidgetTile, Int>?>(null) }
    var showGlobalWidgetTheme by remember { mutableStateOf(false) }
    val isGerman = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0)?.language == "de"
    LaunchedEffect(phoneCfg.showTopSmartSpace) { if (phoneCfg.showTopSmartSpace) workspaceStore.update { PhoneWorkspaceWidgetOps.dedupeRedundantAtAGlance(it, true) } }
    var showLockOptIn by remember { mutableStateOf(false) }; var oneHandPulledDown by remember { mutableStateOf(false) }
    var moveToPageTarget by remember { mutableStateOf<Pair<String, Int>?>(null) }
    var pendingScrollPagerPage by remember { mutableStateOf<Int?>(null) }
    var dockRootRect by remember { mutableStateOf<Rect?>(null) }; var footerHeightPx by remember { mutableIntStateOf(0) }
    LaunchedEffect(editMode) { if (!editMode) workspaceStore.update { PhoneWorkspaceOps.pruneEmptyTrailingPages(it) } }
    LaunchedEffect(totalPagerPages, pendingScrollPagerPage) {
        val target = pendingScrollPagerPage
        if (target != null && target in 0 until totalPagerPages) {
            pendingScrollPagerPage = null
            pagerState.animateScrollToPage(target)
        } else if (pagerState.currentPage >= totalPagerPages) {
            pagerState.scrollToPage((totalPagerPages - 1).coerceAtLeast(0))
        }
    }
    val reducedMotion = remember(context) { isReducedMotionEnabled(context) }
    val isInteracting by remember(drawerMotion, pagerState) {
        derivedStateOf { drawerMotion.isDragging || drawerMotion.currentFraction() > 0.02f || pagerState.isScrollInProgress }
    }
    val parallaxState = rememberParallaxSensorState(enabled = !reducedMotion && cfg.spatialDepthMode != "off" && !isInteracting && !editMode)
    val homeReturn = rememberHomeReturnSpring(reducedMotion = reducedMotion)
    val drawerSettledOpen = drawerMotion.isSettledOpen
    LaunchedEffect(drawerMotion) {
        snapshotFlow { drawerMotion.currentFraction() }.distinctUntilChanged()
            .collect { frac -> if (shouldClearSearchFocusOnClose(frac)) { focusManager.clearFocus(); keyboard?.hide() } }
    }
    val editScaleAnim by animateFloatAsState(if (editMode) 0.90f else 1f, FaserfMotion.spatialSnappy(), label = "phone_edit_scale")
    val reachOffsetPx by animateFloatAsState(if (phoneCfg.oneHandReachability && oneHandPulledDown) screenHeightPx * 0.36f else 0f, FaserfMotion.spatialStandard(), label = "phone_reachability_offset")
    val anyTransientOverlay = showHomeMenu || showWidgetPicker || showSmartHomeSheet || showGlobalWidgetTheme || studioTarget != null || openFolder != null || editMode
    val backdropLambda = remember(drawerMotion, anyTransientOverlay) { { maxOf(drawerMotion.currentFraction(), if (anyTransientOverlay) 0.52f else 0f) } }
    LaunchedEffect(backdropLambda) { onBindBackdropProgressProvider(backdropLambda) }
    BindPhonePagerParallax(pagerState, totalPagerPages, onBindParallaxProvider)
    HomeWallpaperZoomEffect(context, view, drawerMotion); app.flick.tv.phone.ObservePhoneLifecycleForRecents(drawerMotion); app.flick.tv.phone.SyncPhoneNavBarAppearance(drawerSettledOpen)
    LaunchedEffect(phoneCfg.oneHandReachability) { if (!phoneCfg.oneHandReachability) oneHandPulledDown = false }
    val haEmptyFlow = remember { kotlinx.coroutines.flow.MutableStateFlow<List<de.faserf.ecosystem.ha.HaLiveEntity>>(emptyList()) }
    val haEntities by (ecosystem?.haLiveRepo?.state?.map { it.entities }?.distinctUntilChanged() ?: haEmptyFlow)
        .collectAsStateWithLifecycle(initialValue = emptyList())
    val launchWithReveal: (AppEntry, Rect?) -> Unit = { entry, rect ->
        oneHandPulledDown = false
        if (entry.packageName.startsWith("virtual.") || entry.packageName.startsWith("de.faserf.virtual.")) onLaunchApp(entry)
        else if (!PhoneSystemActions.launchPackageWithReveal(context, view, rect, entry.packageName, entry.userSerial, entry.componentName)) onLaunchApp(entry)
    }
    val dismissTransientOverlays: (String) -> Unit = { except ->
        if (except != "popup") popupTarget = null; if (except != "folder") openFolder = null; if (except != "widgetPicker") showWidgetPicker = false
        if (except != "smartHome") showSmartHomeSheet = false; if (except != "homeMenu") showHomeMenu = false; if (except != "lockOptIn") showLockOptIn = false
        if (except != "player") playerExpanded = false; if (except != "moveToPage") moveToPageTarget = null; if (except != "studio") studioTarget = null; if (except != "widgetTheme") showGlobalWidgetTheme = false
        if (except != "drawer" && drawerMotion.currentFraction() > 0.01f) { searchQuery = ""; keyboard?.hide(); focusManager.clearFocus(); drawerMotion.close() }
    }
    val openInstantSearch: () -> Unit = { oneHandPulledDown = false; dismissTransientOverlays("drawer"); searchQuery = ""; drawerMotion.open(); focusSearchTrigger++ }
    LaunchedEffect(homeShortcutVersion) {
        if (homeShortcutVersion > 0) {
            dismissTransientOverlays(""); editMode = false; resizingWidgetId = null; oneHandPulledDown = false
            app.flick.tv.media.RemoteMediaSessionRepository.closeExpandedSheet(); ecosystem?.universalHandoff?.dismissPicker()
            if (pagerState.currentPage != homePagerIndex) pagerState.animateScrollToPage(homePagerIndex)
        }
    }
    val backTarget = resolvePhoneBackTarget(
        hasPopup = popupTarget != null, hasFolder = openFolder != null,
        hasSheet = showWidgetPicker || showLockOptIn || showSmartHomeSheet || showHomeMenu || playerExpanded || moveToPageTarget != null || studioTarget != null || showGlobalWidgetTheme,
        isDrawerOpen = drawerSettledOpen, isEditOrResize = editMode || resizingWidgetId != null,
        currentPage = pagerState.currentPage, homePage = homePagerIndex,
    )
    val handleBack: () -> Unit = {
        if (oneHandPulledDown) oneHandPulledDown = false
        else when (backTarget) {
            PhoneBackTarget.POPUP -> popupTarget = null
            PhoneBackTarget.FOLDER -> openFolder = null
            PhoneBackTarget.SHEET -> { showWidgetPicker = false; showLockOptIn = false; showSmartHomeSheet = false; showHomeMenu = false; playerExpanded = false; moveToPageTarget = null; studioTarget = null; showGlobalWidgetTheme = false }
            PhoneBackTarget.DRAWER_OR_SEARCH -> { searchQuery = ""; keyboard?.hide(); focusManager.clearFocus(); drawerMotion.close() }
            PhoneBackTarget.EDIT_OR_RESIZE -> { editMode = false; resizingWidgetId = null }
            PhoneBackTarget.NON_HOME_PAGE -> scope.launch { pagerState.animateScrollToPage(homePagerIndex, animationSpec = FaserfMotion.spatialStandard()) }
            PhoneBackTarget.NONE -> Unit
        }
    }
    val backScrub = de.faserf.designsystem.motion.rememberPredictiveBackScrubState(enabled = oneHandPulledDown || backTarget != PhoneBackTarget.NONE, onBack = handleBack)
    val backProgress = backScrub.progress
    val edgePx = with(density) { 20.dp.toPx() }
    // Respect system mandatory gesture bar so bottom swipe-up-to-home is never hijacked into the App Drawer.
    val bottomPx = maxOf(maxOf(WindowInsets.mandatorySystemGestures.getBottom(density).toFloat(), WindowInsets.navigationBars.getBottom(density).toFloat()) + with(density) { 18.dp.toPx() }, with(density) { 48.dp.toPx() })
    val expandedMediaOpen by app.flick.tv.media.RemoteMediaSessionRepository.expandedSheetOpen.collectAsStateWithLifecycle()
    val handoffPickerOpen by (ecosystem?.universalHandoff?.activeRequest ?: remember { kotlinx.coroutines.flow.MutableStateFlow(null) }).collectAsStateWithLifecycle()
    val canStartHomeGesture = { !expandedMediaOpen && handoffPickerOpen == null && drawerMotion.isClosedForHomeGestures() && !pagerState.isScrollInProgress && popupTarget == null && openFolder == null && !draggingTile && !editMode && !showWidgetPicker && !showSmartHomeSheet && !showHomeMenu && !showGlobalWidgetTheme && !showLockOptIn && studioTarget == null && moveToPageTarget == null }
    val dockBlock: @Composable (Boolean) -> Unit = { isRail ->
        PhoneBottomDockAndQsb(
            dockSlots = workspace.dock, appsByPkg = appsByPkg, predictedApps = predictedApps, badges = badges,
            config = phoneCfg, aiLabel = aiLabel, verticalRail = isRail, editMode = editMode,
            reducedMotion = reducedMotion,
            onDockBoundsChanged = { dockRootRect = it }, appsByRef = appsByRef,
            onLaunchApp = launchWithReveal,
            onLongPressApp = { entry, rect -> oneHandPulledDown = false; popupTarget = PhonePopupTarget(entry, rect) },
            onOpenFolder = { folder, rect ->
                oneHandPulledDown = false
                openFolder = PhoneOpenFolderTarget.Dock(folder, workspace.dock.indexOf(folder).coerceAtLeast(0), rect)
            },
            onLaunchShortcut = { sc, rect -> oneHandPulledDown = false; PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
            onOpenInstantSearch = openInstantSearch,
            onOpenVoice = { oneHandPulledDown = false; GeminiAppBridge.launch(context, GeminiLaunchAction.VOICE) },
            onOpenQrOrLens = {
                oneHandPulledDown = false
                if (!GeminiAppBridge.launch(context, GeminiLaunchAction.CAMERA_LENS)) onOpenQrLogin()
            },
            onOpenAi = { oneHandPulledDown = false; DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
            onOpenHermes = { _ -> oneHandPulledDown = false; onOpenHermes() }, onLongPressAi = { oneHandPulledDown = false; GeminiAppBridge.launch(context, GeminiLaunchAction.LIVE) },
            onVoiceQueryResult = { spoken -> oneHandPulledDown = false; dismissTransientOverlays("drawer"); searchQuery = spoken; drawerMotion.open() },
            hermesConfigured = cfg.hermesConfigured || cfg.hermesHubUrl.isNotBlank(), preferGeminiFallback = cfg.aiAssistantProvider == DeviceModeHelper.AI_GEMINI,
            onReorderDockSlot = { from, to -> workspaceStore.update { PhoneWorkspaceDragOps.reorderDockSlot(it, from, to, phoneCfg.dockSlots) } },
            onDragDockItemToHome = { idx -> val pg = (pagerState.currentPage - minusOneOffset).coerceAtLeast(0); workspaceStore.update { PhoneWorkspaceDragOps.moveDockItemToHome(it, idx, pg, effectiveCols, effectiveRows) }; android.widget.Toast.makeText(context, resources.getString(R.string.phone_moved_to_home), android.widget.Toast.LENGTH_SHORT).show() },
            onDragStateChanged = { d -> draggingTile = d; if (d) popupTarget = null },
            modifier = if (isRail) Modifier else Modifier
                .oneHandPullDownTrigger(phoneCfg.oneHandReachability, phoneCfg.gestureSensitivity, dockRootRect) { oneHandPulledDown = !oneHandPulledDown }
                .bottomPillQuickSwitch(enabled = !editMode && !draggingTile, sensitivity = phoneCfg.gestureSensitivity) { fwd -> triggerDockQuickSwitch(context, view, dockRootRect, fwd) },
        )
    }

    PhoneMonetTheme(useDynamicColor = cfg.dynamicColorEnabled) {
        val preBg = androidx.compose.material3.MaterialTheme.colorScheme.secondaryContainer.toArgb(); val preFg = androidx.compose.material3.MaterialTheme.colorScheme.onSecondaryContainer.toArgb()
        LaunchedEffect(displayApps, phoneCfg.iconShape, phoneCfg.themedIcons, preBg, preFg) { if (displayApps.isNotEmpty()) PhoneIconCache.prewarmAll(context, displayApps, phoneCfg.iconShape, phoneCfg.themedIcons, preBg, preFg) }
        androidx.compose.runtime.CompositionLocalProvider(de.faserf.widgetui.LocalGlobalWidgetTheme provides globalWidgetTheme, app.flick.tv.phone.LocalTileSwipeCoordinator provides tileSwipeCoordinator) {
        MorphingPlayerSheetHost(
            expanded = playerExpanded && playbackController != null,
            onExpandedChange = { playerExpanded = it },
            modifier = modifier.clipToBounds(),
            backdrop = {
                Box(
                    modifier = Modifier.fillMaxSize().phoneHomeGestures(
                        canStartGesture = canStartHomeGesture, scope = scope, edgeExclusionPx = edgePx, bottomExclusionPx = bottomPx, motion = drawerMotion,
                        onSwipeDown = {
                            PhoneHaptics.gestureSnap(view)
                            when (phoneCfg.swipeDownAction) {
                                PhoneSwipeDownAction.NOTIFICATIONS -> PhoneSystemActions.expandNotificationsShade(context)
                                PhoneSwipeDownAction.QUICK_SETTINGS -> PhoneSystemActions.expandQuickSettingsShade(context)
                                PhoneSwipeDownAction.UNIVERSAL_SEARCH -> openInstantSearch()
                                PhoneSwipeDownAction.SMART_HOME -> showSmartHomeSheet = true
                            }
                        },
                        onTwoFingerSwipeDown = { PhoneSystemActions.expandQuickSettingsShade(context) },
                        onSwipeUpAndHoldRecents = { PhoneHaptics.gestureSnap(view); PhoneSystemActions.openRecents() },
                        onPinchIn = { PhoneHaptics.gestureSnap(view); Android18PlatformCompat.requestHighRefreshSpringBurst(view); editMode = true },
                        onDrawerDragStart = { Android18PlatformCompat.requestHighRefreshSpringBurst(view) },
                        canTriggerRecentsHold = { PhoneSystemActions.isAccessibilityEnabled() },
                        sensitivity = phoneCfg.gestureSensitivity,
                        allowSwipeDown = { !draggingTile && drawerMotion.isClosedForHomeGestures() && pagerState.currentPage >= minusOneOffset && !pagerState.isScrollInProgress },
                        allowSwipeUp = { !draggingTile && pagerState.currentPage >= minusOneOffset && !pagerState.isScrollInProgress },
                        tileSwipeCoordinator = tileSwipeCoordinator,
                    ),
                ) {
                    val minusOneProgressProvider: () -> Float = remember(pagerState, hasMinusOne) { { if (!hasMinusOne) 0f else (1f - (pagerState.currentPage + pagerState.currentPageOffsetFraction)).coerceIn(0f, 1f) } }
                    val minusOneScrimColor = androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLowest
                    val showHomeChrome by remember(pagerState) { derivedStateOf { minusOneProgressProvider() < 0.99f } }
                    val hubScrimAlpha = discoverCfg.hubScrimOpacity.coerceIn(0.10f, 0.85f)
                    Box(Modifier.fillMaxSize().graphicsLayer { val p = minusOneProgressProvider(); alpha = if (p > 0.005f) p * hubScrimAlpha else 0f }.background(minusOneScrimColor))
                    if (oneHandPulledDown) Box(Modifier.fillMaxWidth().fillMaxHeight(0.36f).clickable { oneHandPulledDown = false })
                    val homeHPad = if (effectiveCompact || isBubble) 6.dp else 14.dp
                    val homeVPad = if (viewportMetrics.isLandscape || isBubble) 6.dp else 12.dp
                    Row(
                        modifier = Modifier.fillMaxSize().pixelHomeLayer(
                            motion = drawerMotion, screenHeightPx = screenHeightPx,
                            scaleProvider = {
                                val editBack = if (backTarget == PhoneBackTarget.EDIT_OR_RESIZE) backProgress * 0.06f else 0f
                                val pageBack = if (backTarget == PhoneBackTarget.NON_HOME_PAGE) backProgress * 0.04f else 0f
                                homeReturn.scale.value * editScaleAnim * (1f - editBack - pageBack)
                            },
                            reachOffsetPx = { reachOffsetPx }, alphaProvider = { homeReturn.alpha.value },
                        ).displayCutoutPadding(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                    val showHomeChromeLocal = showHomeChrome
                    Box(modifier = Modifier.weight(1f).fillMaxHeight()) {
                        HorizontalPager(
                            state = pagerState, userScrollEnabled = !draggingTile, modifier = Modifier.fillMaxSize(),
                            flingBehavior = androidx.compose.foundation.pager.PagerDefaults.flingBehavior(state = pagerState, snapAnimationSpec = FaserfMotion.spatialStandard()),
                        ) { pageIdx ->
                                if (hasMinusOne && pageIdx == 0) {
                                    PixelPhoneMinusOneHost(
                                        context = context, scope = scope, ecosystem = ecosystem, cfg = cfg, viewportMetrics = viewportMetrics,
                                        playbackController = playbackController, haEntities = haEntities, onOpenCinemaItem = onOpenCinemaItem,
                                        onShowSmartHomeSheet = { dismissTransientOverlays("smartHome"); showSmartHomeSheet = true }, weather = weather, onOpenHermes = onOpenHermes, onOpenSearch = openInstantSearch, onOpenQrOrLens = onOpenQrLogin,
                                    )
                                } else {
                                    val wsPage = pageIdx - minusOneOffset
                                    Column(
                                        modifier = Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().faserfGyroParallax(parallaxState, depthScale = 0.85f).padding(start = homeHPad, end = homeHPad, top = homeVPad, bottom = homeVPad + with(density) { footerHeightPx.toDp() }),
                                        verticalArrangement = Arrangement.SpaceBetween,
                                    ) {
                                        val phoneHeader: @Composable () -> Unit = {
                                            PhoneAtAGlanceHeader(
                                                weather = weather, haConfigured = cfg.haConfigured, aiLabel = aiLabel,
                                                playbackController = playbackController, haEntities = haEntities,
                                                onExpandPlayer = { oneHandPulledDown = false; dismissTransientOverlays("player"); playerExpanded = true },
                                                onOpenAtAGlance = { oneHandPulledDown = false; dismissTransientOverlays("smartHome"); showSmartHomeSheet = true },
                                                onOpenHermes = onOpenHermes,
                                                onOpenDiscover = { scope.launch { pagerState.animateScrollToPage(0) } },
                                                onOpenSetup = { oneHandPulledDown = false; onOpenQrLogin() },
                                                clockStyle = phoneCfg.clockStyle,
                                            )
                                        }
                                        if (phoneCfg.showTopSmartSpace) {
                                            if (heroBrowse != null) heroBrowse.PhoneHeader(!drawerSettledOpen && !editMode, phoneHeader) else phoneHeader()
                                        }
                                        Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 6.dp)) {
                                            PhoneWorkspaceGrid(
                                                pageIndex = wsPage, items = workspace.items, appsByPkg = appsByPkg, appsByRef = appsByRef, badges = badges,
                                                config = effectivePhoneCfg, widgetHost = widgetHost, resizingWidgetId = resizingWidgetId, viewportMetrics = viewportMetrics,
                                                onSetResizingWidget = { resizingWidgetId = it },
                                                onOpenWidgetStudio = { t, tab -> dismissTransientOverlays("studio"); studioTarget = t to tab },
                                                onResizeWidget = { id, sx, sy -> workspaceStore.update { PhoneWorkspaceOps.resizeWidgetClamped(it, id, sx, sy, effectiveCols, effectiveRows) } },
                                                onRemoveItem = { id -> workspaceStore.update { PhoneWorkspaceOps.removeItem(it, id, pruneTrailing = !editMode) } },
                                                onMoveOrMerge = { id, p, x, y, preferMerge -> workspaceStore.update { PhoneWorkspaceDragOps.moveSwapOrMerge(it, id, p, x, y, effectiveCols, effectiveRows, preferMerge) } },
                                                onRequestPageShift = { delta, itemId ->
                                                    val targetWsPage = (wsPage + delta).coerceAtLeast(0)
                                                    workspaceStore.update { PhoneWorkspaceOps.moveItemToPage(it, itemId, targetWsPage, effectiveCols, effectiveRows, pruneTrailing = !editMode) }
                                                    pendingScrollPagerPage = targetWsPage + minusOneOffset
                                                },
                                                onDropToDock = { itemId, rootDrop ->
                                                    val dockRect = dockRootRect ?: return@PhoneWorkspaceGrid false
                                                    val slopPx = with(density) { 28.dp.toPx() }
                                                    val inDock = rootDrop.x in (dockRect.left - slopPx)..(dockRect.right + slopPx) &&
                                                        rootDrop.y in (dockRect.top - slopPx)..(dockRect.bottom + slopPx)
                                                    if (inDock) {
                                                        val slots = phoneCfg.dockSlots.coerceIn(4, 7)
                                                        val slotIdx = if (viewportMetrics.useSideDockRail) {
                                                            val slotH = (dockRect.height / slots).coerceAtLeast(1f)
                                                            ((rootDrop.y - dockRect.top) / slotH).toInt().coerceIn(0, slots - 1)
                                                        } else {
                                                            val slotW = (dockRect.width / slots).coerceAtLeast(1f)
                                                            ((rootDrop.x - dockRect.left) / slotW).toInt().coerceIn(0, slots - 1)
                                                        }
                                                        workspaceStore.update { PhoneWorkspaceOps.moveItemToDockSlot(it, itemId, slotIdx, maxDockSlots = phoneCfg.dockSlots) }
                                                        PhoneHaptics.confirm(view)
                                                        true
                                                    } else false
                                                },
                                                onLaunchApp = launchWithReveal,
                                                onLaunchShortcut = { sc, rect -> oneHandPulledDown = false; PhoneShortcuts.launchPinned(context, sc.packageName, sc.shortcutId, sc.intentUri, view, rect) },
                                                onLongPressApp = { entry, _, rect -> oneHandPulledDown = false; dismissTransientOverlays("popup"); popupTarget = PhonePopupTarget(entry, rect) },
                                                onOpenFolder = { folder, rect -> oneHandPulledDown = false; dismissTransientOverlays("folder"); openFolder = PhoneOpenFolderTarget.Grid(folder, rect) },
                                                onEmptyLongPress = { dismissTransientOverlays("homeMenu"); showHomeMenu = true },
                                                onEmptyDoubleTap = { if (oneHandPulledDown) oneHandPulledDown = false else when (phoneCfg.doubleTapAction) { PhoneDoubleTapAction.LOCK_SCREEN -> if (!PhoneSystemActions.tryLockScreen()) { dismissTransientOverlays("lockOptIn"); showLockOptIn = true }; PhoneDoubleTapAction.HERMES_AI -> DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes); PhoneDoubleTapAction.HA_QUICK_CONTROL -> { dismissTransientOverlays("smartHome"); showSmartHomeSheet = true }; PhoneDoubleTapAction.NONE -> Unit } },
                                                onDragStateChanged = { d -> draggingTile = d; if (d) popupTarget = null },
                                                smartWidgetContext = buildPhoneSmartWidgetContext(
                                                    haEntities, weather, playbackController,
                                                    { e -> scope.launch { ecosystem?.haLiveRepo?.toggle(e.entityId) } },
                                                    { oneHandPulledDown = false; dismissTransientOverlays("smartHome"); showSmartHomeSheet = true },
                                                    { oneHandPulledDown = false; if (playbackController != null) { dismissTransientOverlays("player"); playerExpanded = true } else onOpenMediaHub() },
                                                    onOpenMediaHub, onOpenCinemaItem, onOpenHermes,
                                                    { if (hasMinusOne) scope.launch { pagerState.animateScrollToPage(0) } else { dismissTransientOverlays("smartHome"); showSmartHomeSheet = true } },
                                                    onOpenSettings, { ov -> ecosystem?.openOverlay(ov) },
                                                ),
                                            )
                                        }
                                    }
                                }
                            }
                            if (!isBubble && showHomeChromeLocal) {
                                Column(
                                    modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth().navigationBarsPadding().onSizeChanged { footerHeightPx = it.height }
                                        .padding(horizontal = homeHPad, vertical = homeVPad)
                                        .graphicsLayer { val m = minusOneProgressProvider(); alpha = (1f - m * 1.15f).coerceIn(0f, 1f); translationY = m * 90.dp.toPx() },
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    var scrubJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
                                    PhonePageIndicatorRow(
                                        workspace.pageCount, workspace.defaultHomePage, pagerState.currentPage,
                                        onSelectPagerPage = { idx -> scrubJob?.cancel(); scrubJob = scope.launch { pagerState.animateScrollToPage(idx, animationSpec = FaserfMotion.spatialStandard()) } },
                                        hasMinusOne = hasMinusOne, editMode = editMode,
                                        onScrubPagerPage = { idx -> scrubJob?.cancel(); scrubJob = scope.launch { pagerState.animateScrollToPage(idx, animationSpec = FaserfMotion.spatialSnappy()) } },
                                        onTogglePageManager = { dismissTransientOverlays(""); editMode = !editMode },
                                    )
                                    if (ecosystem != null && !editMode) PixelPhoneUnifiedNowPlayingDock(ecosystem = ecosystem)
                                    PhoneHomeFooterCluster(
                                        editMode = editMode, playbackController = if (ecosystem != null) null else playbackController, glassTier = glassTier,
                                        workspace = workspace, currentWorkspacePage = (pagerState.currentPage - minusOneOffset).coerceAtLeast(0),
                                        effectiveCols = effectiveCols, effectiveRows = effectiveRows, useSideDockRail = viewportMetrics.useSideDockRail,
                                        minusOneProgressProvider = { 0f }, onExpandPlayer = { oneHandPulledDown = false; dismissTransientOverlays("player"); playerExpanded = true },
                                        onSelectPage = { idx -> scope.launch { pagerState.animateScrollToPage(idx + minusOneOffset, animationSpec = FaserfMotion.spatialStandard()) } },
                                        onAddPage = { val n = workspace.pageCount; workspaceStore.update { PhoneWorkspaceOps.addPage(it) }; pendingScrollPagerPage = n + minusOneOffset },
                                        onMovePage = { from, to -> workspaceStore.update { PhoneWorkspaceOps.movePage(it, from, to) }; pendingScrollPagerPage = to + minusOneOffset },
                                        onSetDefaultHome = { idx -> workspaceStore.update { PhoneWorkspaceOps.setDefaultHomePage(it, idx) } },
                                        onDeletePage = { idx, move -> workspaceStore.update { PhoneWorkspaceOps.removePage(it, idx, effectiveCols, effectiveRows, move) } },
                                        onCompactPage = { val p = (pagerState.currentPage - minusOneOffset).coerceAtLeast(0); workspaceStore.update { s -> PhoneWorkspaceOps.compactPage(app.flick.tv.phone.PhoneWorkspaceWidgetOps.optimizeCompactWidgetSpans(app.flick.tv.phone.PhoneWorkspaceWidgetOps.consolidateRedundantWidgets(s, effectiveCols, true)), p, effectiveCols, effectiveRows) } },
                                        onWallpapers = { editMode = false; onOpenWallpaperPicker?.invoke() ?: onOpenSettings() },
                                        onWidgets = { editMode = false; dismissTransientOverlays("widgetPicker"); widgetFilterPkg = null; showWidgetPicker = true },
                                        onHomeSettings = { editMode = false; onOpenHomeSettings?.invoke() ?: onOpenSettings() },
                                        onDone = { editMode = false }, dockBlock = dockBlock,
                                    )
                                }
                            }
                        }
                        if (showTwoPane) {
                            Box(Modifier.weight(0.75f).fillMaxHeight()) {
                                PixelPhoneMinusOneHost(context, scope, ecosystem, cfg, viewportMetrics, playbackController, haEntities, onOpenCinemaItem, { dismissTransientOverlays("smartHome"); showSmartHomeSheet = true }, weather, onOpenHermes, openInstantSearch, onOpenQrLogin)
                            }
                        }
                        if (viewportMetrics.useSideDockRail && !isBubble) Box(Modifier.statusBarsPadding().navigationBarsPadding()) { dockBlock(true) }
                    }

                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pixelDrawerScrim(drawerMotion)
                            .background(androidx.compose.material3.MaterialTheme.colorScheme.surfaceContainerLow.copy(alpha = phoneCfg.drawerOpacity.coerceIn(0.45f, 1f))),
                    )
                    PhoneUniversalSearchDrawer(
                        apps = displayApps, suggestedApps = predictedApps, homeControls = homeControls, badges = badges, config = phoneCfg,
                        motion = drawerMotion, searchQuery = searchQuery, focusSearchTrigger = focusSearchTrigger,
                        reducedMotion = reducedMotion,
                        onSearchChange = { searchQuery = it },
                        onLaunchApp = { entry, rect -> searchQuery = ""; drawerMotion.close(); launchWithReveal(entry, rect) },
                        onLongPressApp = { entry, rect -> dismissTransientOverlays("popup"); popupTarget = PhonePopupTarget(entry, rect) },
                        onToggleHaControl = onToggleHomeControl,
                        onAskAi = { _ -> searchQuery = ""; drawerMotion.close(); DeviceModeHelper.launchAiAssistant(context, cfg, onOpenHermes) },
                        onClose = { searchQuery = ""; drawerMotion.close() },
                        pluginSearchProvider = ecosystem?.let { eco -> { q -> eco.pluginRuntime.searchAll(q) } },
                        onOpenPluginHit = ecosystem?.let { eco -> { hit -> searchQuery = ""; drawerMotion.close(); hit.deepLink?.takeIf { it.isNotBlank() }?.let { app.flick.tv.dispatchPluginDeepLink(context, eco, it) } } },
                        ecoCfg = cfg,
                        onOpenCinemaItem = onOpenCinemaItem,
                        onOpenMusicHub = onOpenMediaHub,
                        onDragAppToHome = { entry -> popupTarget = null; drawerMotion.close(); workspaceStore.update { s -> PhoneWorkspaceOps.addAppToHome(s, entry.packageName, effectiveCols, effectiveRows, (pagerState.currentPage - minusOneOffset).coerceAtLeast(0), entry.userSerial) }; android.widget.Toast.makeText(context, "${entry.name} added to Home", android.widget.Toast.LENGTH_SHORT).show() },
                        onDragStartDismissPopup = { popupTarget = null },
                        modifier = Modifier.pixelDrawerSheet(drawerMotion, screenHeightPx, { backTarget == PhoneBackTarget.DRAWER_OR_SEARCH }, { backProgress }),
                    )
                    PhoneShellOverlays(context, view, displayApps, appsByPkg, badges, effectivePhoneCfg, workspace, (pagerState.currentPage - minusOneOffset).coerceAtLeast(0), popupTarget, openFolder, showWidgetPicker, widgetFilterPkg, showLockOptIn, prefsStore, workspaceStore, { popupTarget = it }, { openFolder = it }, { widgetFilterPkg = it; drawerMotion.close(); showWidgetPicker = true }, { showWidgetPicker = false }, placeWidget, onOpenSettings, { showLockOptIn = false }, launchWithReveal, viewportMetrics.folderColumns, backTarget, { backProgress }, appsByRef, { id, page -> moveToPageTarget = id to page }, { searchQuery = ""; drawerMotion.close() })
                    app.flick.tv.phone.PhoneHomeLongPressMenu(remember(heroBrowse) { app.flick.tv.wallpaper.BuiltInWallpapers.items.take(5).map { it.drawable } }, 0, { _ -> onOpenWallpaperPicker?.invoke() }, { dismissTransientOverlays(""); onOpenWallpaperPicker?.invoke() ?: onOpenSettings() }, { dismissTransientOverlays("widgetPicker"); widgetFilterPkg = null; showWidgetPicker = true }, { scope.launch { showHomeMenu = false; kotlinx.coroutines.delay(110); drawerMotion.open() } }, { dismissTransientOverlays(""); onOpenHomeSettings?.invoke() ?: onOpenSettings() }, { showHomeMenu = false }, visible = showHomeMenu, onOpenWidgetTheme = { dismissTransientOverlays("widgetTheme"); showGlobalWidgetTheme = true })
                    moveToPageTarget?.let { (itemId, curPage) -> PhoneMoveToPageDialog(workspace.pageCount, curPage, workspace.defaultHomePage, { p -> workspaceStore.update { PhoneWorkspaceOps.moveItemToPage(it, itemId, p, effectiveCols, effectiveRows) }; pendingScrollPagerPage = p + minusOneOffset }, { moveToPageTarget = null }) }
                    PixelPhoneSmartHomeAndCompanionOverlays(scope, ecosystem, cfg, haEntities, weather, dockRootRect?.height ?: 0f, showSmartHomeSheet, { if (backTarget == PhoneBackTarget.SHEET) backProgress else 0f }, { showSmartHomeSheet = true }, onOpenHermes, onOpenMediaHub, onOpenSettings, { showSmartHomeSheet = false })
                    PixelPhoneWidgetStudioHost(studioTarget, showGlobalWidgetTheme, globalWidgetTheme, workspaceStore, prefsStore, isGerman, { studioTarget = null }, { showGlobalWidgetTheme = false }, haEntities = haEntities)
                }
            },
            sheet = { if (playbackController != null) ImmersivePlayerOverlay(playbackController, glassTier, onCollapse = { playerExpanded = false }) },
        )
        }
    }
}
