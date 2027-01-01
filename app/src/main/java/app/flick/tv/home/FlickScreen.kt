// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.integration.BridgeConnection
import app.flick.tv.profiles.ProfileSessionScreen
import app.flick.tv.settings.SettingsPage
import app.flick.tv.ui.components.RemotePress
import app.flick.tv.ui.components.TvMessage
import app.flick.tv.ui.components.navigationFeedback
import app.flick.tv.ui.theme.TvLayout
import app.flick.tv.ui.theme.homeMetadataStyle
import de.faserf.common.*
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun FlickScreen(
    state: HomeState,
    actions: HomeActions,
    smartFeed: List<SmartFeedCard> = emptyList(),
    rowOrder: List<String> = listOf("your_apps", "continue_watching", "smart_feed", "channels"),
    hiddenRows: Set<String> = emptySet(),
    topSpacerDp: Int = 64,
    isIdle: Boolean = false,
    tvInputs: List<TvInputItem>? = null,
    smartFeedRotateSeconds: Int = 8,
    smartFeedInlineQr: Boolean = true,
    onUserActivity: () -> Unit = {},
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    homeShortcutVersion: Int = 0,
    onStartScreensaver: () -> Unit = {},
    onSmartFeedClick: (SmartFeedCard) -> Unit = {},
    onSmartFeedLongPressQr: (SmartFeedCard) -> Unit = {},
    onSmartFeedQuickAction: (SmartFeedCard, SmartFeedAction) -> Unit = { c, _ -> onSmartFeedClick(c) },
    onContinueFocus: (SeerrWallpaperItem?) -> Unit = {},
    onHeroMetaVisible: (Boolean) -> Unit = {},
    jellyfinRecs: List<JellyfinRecItem> = emptyList(),
    onJellyfinRecClick: (JellyfinRecItem) -> Unit = {},
    seerrTrending: List<SeerrDiscoverItem> = emptyList(),
    onSeerrItemClick: (SeerrDiscoverItem) -> Unit = {},
    videoSubscriptions: List<VideoHubItem> = emptyList(),
    videoRecommended: List<VideoHubItem> = emptyList(),
    onVideoItemClick: (VideoHubItem) -> Unit = {},
    onOpenVideoHub: () -> Unit = {},
    onOpenUnifiedSettings: (() -> Unit)? = null,
    onMoveToHeader: (() -> Unit)? = null,
    onPanelOpenChanged: (Boolean) -> Unit = {},
    channels: List<TvHomeChannelConfig> = emptyList(),
    heroBrowse: HeroWallpaperController? = null,
    onOpenHeroDetail: (SeerrWallpaperItem) -> Unit = {},
    nowPlayingBarVisible: Boolean = false,
    onMoveChannel: (String, Int) -> Unit = { _, _ -> },
    onHideChannel: (String) -> Unit = {},
    onOpenChannelManager: (String?) -> Unit = {},
    pluginShelves: List<de.faserf.plugin.PluginShelf> = emptyList(),
    onOpenPluginLink: (String) -> Unit = {},
    pluginQuickBar: (@Composable () -> Unit)? = null,
    nowPlayingEnvelope: de.faserf.designsystem.media.NowPlayingEnvelope = de.faserf.designsystem.media.NowPlayingEnvelope.Empty,
    unifiedMediaActions: app.flick.tv.media.UnifiedMediaActions? = null,
    jellyfinColdLoading: Boolean = false, seerrColdLoading: Boolean = false,
) {
    if (state.recoveryRequired) { RecoveryScreen(actions.openRecoverySettings); return }
    if (state.profileSession.authorizedProfileId == null || state.profileSession.authorizedProfileId != state.settings.activeProfileId) {
        ProfileSessionScreen(state, actions); return
    }
    val profile = HomePolicy.profile(state.settings)
    val child = profile.child
    val showNextWallpaper = state.settings.showWallpaper && profile.wallpaperUri == null
    val apps = remember(state.settings, state.apps) { HomePolicy.visibleApps(state.settings, state.apps) }
    val byPackage = remember(apps) { apps.associateBy { it.packageName } }
    val favorites = remember(state.settings, state.apps) { HomePolicy.homeAppPackages(state.settings, state.apps) }
    var panel by remember { mutableStateOf<HomePanel?>(null) }
    var settingsPage by remember { mutableStateOf(SettingsPage.Root) }
    var retainedPanel by remember { mutableStateOf<HomePanel?>(null) }
    val panelVisibility = remember { MutableTransitionState(false) }
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val layoutDirection = LocalLayoutDirection.current
    val allAppsScroll = rememberLazyGridState()
    var focusedAllApp by remember { mutableStateOf<String?>(null) }
    val feedScroll = rememberLazyListState()
    val appsScroll = rememberLazyListState()
    val tvInputsScroll = rememberLazyListState()
    val continueScroll = rememberLazyListState()
    val jellyfinRecsScroll = rememberLazyListState()
    val seerrHomeScroll = rememberLazyListState()
    val videoSubsScroll = rememberLazyListState()
    val videoRecsScroll = rememberLazyListState()
    val musicContinueScroll = rememberLazyListState()
    val channelScroll = rememberLazyListState()
    val homeListState = rememberLazyListState()
    val shortcutScope = rememberCoroutineScope()
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val focusState = rememberSaveableTvHomeFocusState("your_apps")
    val lastFocusedKeyByRow = focusState.lastFocusedKeyByRow
    val rowScrollStates = remember {
        mapOf(
            "smart_feed" to feedScroll, "your_apps" to appsScroll, "tv_inputs" to tvInputsScroll,
            "continue_watching" to continueScroll, "jellyfin_recs" to jellyfinRecsScroll,
            "seerr_trending" to seerrHomeScroll, "video_subscriptions" to videoSubsScroll,
            "video_recommended" to videoRecsScroll, "music_continue" to musicContinueScroll,
        )
    }
    val resolvedTvInputs = tvInputs ?: rememberConnectedTvInputs()
    val tvInputIds = remember(resolvedTvInputs) { resolvedTvInputs.map { it.id } }
    var hadPanel by remember { mutableStateOf(false) }
    var initialHomeFocusPending by remember { mutableStateOf(true) }
    var initialAppsAligned by remember(profile.id, state.profileSession.generation) { mutableStateOf(false) }
    var homePlaced by remember { mutableStateOf(false) }
    var lastBackPressMs by remember { mutableLongStateOf(0L) }
    var lastHomeShortcutAtMs by remember { mutableLongStateOf(0L) }
    var resumeToken by remember { mutableIntStateOf(0) }
    var hasActiveHomeFocus by remember { mutableStateOf(false) }
    var focusLostAtMs by remember { mutableLongStateOf(0L) }
    var reorderingChannelId by remember { mutableStateOf<String?>(null) }
    val focusedGutterIds = remember { mutableStateMapOf<String, Boolean>() }
    val gutterFocused = focusedGutterIds.isNotEmpty()
    var firstFilteredJfId by remember { mutableStateOf<String?>(null) }
    var mediaVerticalZone by remember { mutableStateOf(false to false) }

    val localContext = androidx.compose.ui.platform.LocalContext.current
    val effectiveChannels = remember(channels, rowOrder, hiddenRows, state.previewChannels, pluginShelves, localContext) {
        if (channels.isNotEmpty()) channels else TvHomeChannelsCodec.resolveEffectiveChannels(
            savedJson = "", legacyRowOrder = rowOrder, legacyHiddenRows = hiddenRows,
            previewChannels = state.previewChannels.map { Triple(it.id, it.displayName, it.packageName) },
            internalProviderIdsByChannelId = state.previewChannels.associate { it.id to it.internalProviderId },
            ownPackageName = localContext.packageName, pluginShelves = pluginShelves.map { it.id to it.title },
        )
    }
    val customAppsByChannel = remember(effectiveChannels, byPackage) {
        effectiveChannels.filter { it.kind == TvChannelKind.CUSTOM_APPS }.associate { ch -> ch.id to ch.appPackages.mapNotNull(byPackage::get) }
    }
    val hasHeroCarousel = heroBrowse != null && heroBrowse.items.isNotEmpty() && effectiveChannels.any { it.id == "hero_carousel" && it.visible }
    val previewChannelIds = remember(effectiveChannels, state.previewChannels) {
        val avail = state.previewChannels.filter { it.items.isNotEmpty() }.mapTo(HashSet()) { it.id }
        effectiveChannels.filter { it.kind == TvChannelKind.PREVIEW_CHANNEL && it.previewChannelId in avail && !TvHomeChannelsCodec.isShadowedByVisibleBuiltin(it, effectiveChannels) }.mapTo(HashSet()) { it.id }
    }
    val customCategoryIds = remember(effectiveChannels) { effectiveChannels.filter { it.kind == TvChannelKind.CUSTOM_APPS }.mapTo(HashSet()) { it.id } }
    val pluginShelfChannelIds = remember(effectiveChannels, pluginShelves) {
        val avail = pluginShelves.filter { it.items.isNotEmpty() }.mapTo(HashSet()) { it.id }
        effectiveChannels.filter { it.kind == TvChannelKind.PLUGIN_SHELF && it.pluginShelfId in avail }.mapTo(HashSet()) { it.id }
    }

    LaunchedEffect(focusState) {
        snapshotFlow { focusState.activeRowKey }
            .distinctUntilChanged()
            .collect { row ->
                if (row !in setOf("continue_watching", "jellyfin_recs", "seerr_trending")) onContinueFocus(null)
            }
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) { if (!hasActiveHomeFocus) resumeToken++; onUserActivity() } else if (event == Lifecycle.Event.ON_STOP) hasActiveHomeFocus = false
        }
        lifecycleOwner.lifecycle.addObserver(observer); onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    var prevWindowFocused by remember { mutableStateOf(windowFocused) }
    LaunchedEffect(windowFocused) {
        if (!windowFocused && prevWindowFocused) { focusLostAtMs = System.currentTimeMillis(); hasActiveHomeFocus = false }
        else if (windowFocused && !prevWindowFocused) { if (!hasActiveHomeFocus && (System.currentTimeMillis() - focusLostAtMs) >= 500L) resumeToken++; onUserActivity() }
        prevWindowFocused = windowFocused
    }

    val backgroundEnabled = panel == null && !panelVisibility.currentState && !panelVisibility.targetState
    val homeSemantics = if (backgroundEnabled) Modifier else Modifier.clearAndSetSemantics {}
    val homeFocus: (String, Boolean, Boolean, String?, Int) -> Modifier = remember(backgroundEnabled, hadPanel, focusState) {
        { id, startB, endB, rowKey, itemIndex ->
            Modifier.focusProperties {
                canFocus = backgroundEnabled
                start = if (startB) FocusRequester.Cancel else FocusRequester.Default
                end = if (endB) FocusRequester.Cancel else FocusRequester.Default
            }.focusRequester(requesters.getOrPut(id) { FocusRequester() }).onFocusChanged {
                if (it.isFocused) {
                    hasActiveHomeFocus = true
                    initialHomeFocusPending = false
                    focusState.onItemFocused(rowKey, id, itemIndex, recordReturn = backgroundEnabled && !hadPanel)
                }
            }
        }
    }

    var moving by remember(profile.id, state.profileSession.generation) { mutableStateOf<String?>(null) }
    var moveOrder by remember(profile.id, state.profileSession.generation) { mutableStateOf<List<String>>(emptyList()) }
    val movePress = remember(profile.id, state.profileSession.generation) { RemotePress() }
    val displayedApps = remember(moving, moveOrder, favorites, byPackage) { (if (moving != null) moveOrder else favorites).mapNotNull(byPackage::get) }
    val lastTopAction = when {
        showNextWallpaper -> "wallpaper"
        !child && state.settings.showSettings -> "settings"
        !child && state.settings.showHomeAssistant && state.haConfiguration.configured -> "home-assistant"
        else -> "profile"
    }
    LaunchedEffect(moving, windowFocused, byPackage.keys) { movePress.cancel(); if (moving != null && moving !in byPackage) moving = null }
    DisposableEffect(movePress) { onDispose { movePress.cancel() } }

    LaunchedEffect(
        displayedApps.size, state.continueItems.size, smartFeed.size, state.previewChannels.size,
        jellyfinRecs.size, seerrTrending.size, videoSubscriptions.size, videoRecommended.size,
        tvInputIds.size, hasHeroCarousel, customAppsByChannel.size, pluginShelves,
    ) {
        val valid = computeValidHomeFocusKeys(
            displayedApps, state.continueItems, smartFeed, state.previewChannels,
            jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds,
            hasHeroCarousel = hasHeroCarousel, customCategoryApps = customAppsByChannel,
            pluginShelves = pluginShelves,
        )
        retainValidHomeRequesters(requesters, valid)
    }
    val orderedRows = remember(effectiveChannels) { effectiveChannels.filter { it.visible }.map { it.id } }
    val showContinueLeadMedia = !hasHeroCarousel && nowPlayingEnvelope.isActive && unifiedMediaActions != null
    val musicRowVisible = remember(effectiveChannels, nowPlayingEnvelope) { effectiveChannels.any { it.id == "music_continue" && it.visible } }
    var musicTrackKeys by remember { mutableStateOf<List<String>>(emptyList()) }
    val hasContinueRow = state.continueItems.isNotEmpty() || showContinueLeadMedia
    val hasMusicContinue = musicRowVisible && musicTrackKeys.isNotEmpty()
    val visibleRowKeys = remember(orderedRows, child, state.settings.showContinue, smartFeed.isNotEmpty(), hasContinueRow, jellyfinRecs.isNotEmpty(), seerrTrending.isNotEmpty(), videoSubscriptions.isNotEmpty(), videoRecommended.isNotEmpty(), state.previewChannels.isNotEmpty(), tvInputIds.isNotEmpty(), hasHeroCarousel, previewChannelIds, customCategoryIds, pluginShelfChannelIds, hasMusicContinue) {
        computeVisibleHomeRowKeys(
            orderedRows, emptySet(), child, state.settings.showContinue, smartFeed.isNotEmpty(), hasContinueRow,
            jellyfinRecs.isNotEmpty(), seerrTrending.isNotEmpty(), videoSubscriptions.isNotEmpty(), videoRecommended.isNotEmpty(),
            state.previewChannels.isNotEmpty(), tvInputIds.isNotEmpty(),
            hasHeroCarousel = hasHeroCarousel, previewChannelIds = previewChannelIds, customCategoryIds = customCategoryIds,
            pluginShelfChannelIds = pluginShelfChannelIds, includeCustomizeFooter = true, hasMusicContinue = hasMusicContinue,
        )
    }
    val heroMetaHidePx = with(LocalDensity.current) { 48.dp.roundToPx() }
    LaunchedEffect(homeListState, heroMetaHidePx) {
        snapshotFlow {
            homeListState.firstVisibleItemIndex == 0 && homeListState.firstVisibleItemScrollOffset < heroMetaHidePx
        }
            .distinctUntilChanged()
            .collect(onHeroMetaVisible)
    }
    fun rowStartKey(rowKey: String): String? =
        if (rowKey == "jellyfin_recs") (firstFilteredJfId?.takeIf { "jfrec:$it" in requesters }?.let { "jfrec:$it" } ?: jellyfinRecs.firstOrNull()?.let { "jfrec:${it.id}" })
        else resolveRowStartKey(rowKey, displayedApps, state.continueItems, smartFeed, state.previewChannels, jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds, hasHeroCarousel = hasHeroCarousel, customCategoryApps = customAppsByChannel, pluginShelves = pluginShelves, musicTrackKeys = musicTrackKeys, hasContinueLeadMedia = showContinueLeadMedia)
    fun safeLastFocusedByRow(): Map<String, String> = lastFocusedKeyByRow.filterValues { key ->
        key != "home-assistant"
    }

    fun openPanel(destination: HomePanel) {
        moving = null; movePress.cancel()
        if (destination is HomePanel.Pin) actions.clearProfileError()
        hadPanel = true; panel = destination
    }
    fun openSettings() {
        onOpenUnifiedSettings?.let { it(); return }
        settingsPage = SettingsPage.Root; openPanel(HomePanel.Settings); panelVisibility.targetState = true
    }
    fun closePanel() { panelVisibility.targetState = false; panel = null }
    fun focusEntry(): Boolean {
        val visibleAppKeys = appsScroll.layoutInfo.visibleItemsInfo.mapNotNull { info -> displayedApps.getOrNull(info.index)?.let { "app:${it.packageName}" } }
        val candidates = resolveInitialHomeFocusCandidates(focusState.returnFocus, visibleAppKeys, displayedApps, state.continueItems, smartFeed)
        return candidates.any { key -> requesters[key]?.let { runCatching { it.requestFocus() }.isSuccess } == true }
    }
    val fontScale = if (state.settings.largeText) 1.12f else 1f
    val messageStyle = homeMetadataStyle(fontScale)
    val homeText = if (panel == null && state.bridge.homeTextEnabled && state.bridge.paired && state.bridge.connection == BridgeConnection.Connected) {
        state.homeText.visibleFor(profile.id, child, state.profileSession.generation)?.text
    } else null
    val headerItemsCount = (if (!homeText.isNullOrBlank()) 1 else 0) + (if (moving != null) 1 else 0)
    val lazyIndexByRowKey = remember(effectiveChannels, visibleRowKeys, headerItemsCount, child, state.settings.showContinue, state.loading, state.continueLoading, state.continueItems.isEmpty(), heroBrowse?.isColdLoading, jellyfinColdLoading, seerrColdLoading, state.previewChannels) {
        val prevSkelIds = effectiveChannels.filter { ch -> ch.kind == TvChannelKind.PREVIEW_CHANNEL && state.continueLoading && state.previewChannels.none { it.id == ch.previewChannelId } }.mapTo(HashSet()) { it.id }
        computeRenderedLazyIndexMap(
            effectiveChannels, visibleRowKeys, headerItemsCount, child, state.settings.showContinue,
            continueSkeleton = state.continueItems.isEmpty() && shouldShowColdStartSkeleton(state.loading || state.continueLoading, false),
            heroSkeleton = heroBrowse?.isColdLoading == true, jellyfinSkeleton = jellyfinColdLoading, seerrSkeleton = seerrColdLoading, previewSkeletonIds = prevSkelIds,
        )
    }
    val verticalDpadPacer = remember { TvVerticalDpadPacer() }
    var verticalFocusJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    fun focusRowTarget(target: UpwardRowFocusTarget): Boolean {
        verticalDpadPacer.markTransition()
        verticalFocusJob?.cancel()
        val rowScroll = rowScrollStates[target.rowKey]
        val startKey = rowStartKey(target.rowKey)
        val targetLazyIdx = rowLazyColumnIndex(target.rowKey, visibleRowKeys, headerItemsCount, lazyIndexByRowKey)
        val isRowVisible = homeListState.layoutInfo.visibleItemsInfo.any { it.index == targetLazyIdx }
        val req = requesters[target.focusKey.takeIf { it in requesters } ?: startKey]
        val immediateOk = isRowVisible && req?.let { r -> runCatching { val res: Any? = r.requestFocus(); (res as? Boolean) ?: true }.getOrDefault(false) } == true
        if (immediateOk) {
            focusState.commitActiveRow(target.rowKey, visibleRowKeys)
            return true
        }
        verticalDpadPacer.beginTransition()
        verticalFocusJob = shortcutScope.launch {
            try {
                if (rowScroll != null && target.focusKey == startKey) runCatching { rowScroll.animateScrollToItem(0) }
                scrollAndFocusRowTarget(target, visibleRowKeys, headerItemsCount, homeListState, requesters, ::rowStartKey, lazyIndexByRowKey)
                focusState.commitActiveRow(target.rowKey, visibleRowKeys)
            } finally {
                verticalDpadPacer.endTransition()
            }
        }
        return true
    }
    fun snapToTopRowFirstItem() {
        val topRow = visibleRowKeys.firstOrNull() ?: return
        val startKey = rowStartKey(topRow) ?: return
        focusRowTarget(UpwardRowFocusTarget(topRow, startKey))
    }
    fun focusTopRowFromHeader() {
        val target = resolveTopRowFocusTarget(visibleRowKeys, safeLastFocusedByRow(), ::rowStartKey) ?: return
        focusRowTarget(target)
    }
    LaunchedEffect(onBindFocusAction, visibleRowKeys, headerItemsCount) { onBindFocusAction?.invoke { focusTopRowFromHeader() } }
    FlickHomeEffects(
        state = state, actions = actions, child = child, displayedApps = displayedApps, smartFeed = smartFeed,
        panel = panel, panelVisibility = panelVisibility, windowFocused = windowFocused, homePlaced = homePlaced,
        backgroundEnabled = backgroundEnabled, hadPanel = hadPanel, initialHomeFocusPending = initialHomeFocusPending,
        initialAppsAligned = initialAppsAligned, returnFocus = focusState.returnFocus, moving = moving, moveOrder = moveOrder,
        resumeToken = resumeToken, homeShortcutVersion = homeShortcutVersion, lastHomeShortcutAtMs = lastHomeShortcutAtMs,
        homeListState = homeListState, appsScroll = appsScroll, continueScroll = continueScroll, requesters = requesters,
        onMoveToHeader = onMoveToHeader, onUserActivity = onUserActivity, onFocusEntry = ::focusEntry,
        onClosePanel = ::closePanel, onOpenPanel = ::openPanel, onClearMoving = { moving = null },
        onClearPanelState = { hadPanel = false; retainedPanel = null },
        onInitialAppsAligned = { initialAppsAligned = true },
        onFirstAppFocused = { firstKey -> focusState.commitActiveRow("your_apps", visibleRowKeys); focusState.focusedIndexInRow = 0; focusState.returnFocus = firstKey; focusState.lastFocusedKeyByRow["your_apps"] = firstKey },
        onLastHomeShortcutAtMs = { lastHomeShortcutAtMs = it },
        hasActiveHomeFocus = hasActiveHomeFocus,
        userHasNavigated = focusState.userHasNavigated,
        onInitialHomeFocusConsumed = { initialHomeFocusPending = false },
        onSnapToTopRow = ::snapToTopRowFirstItem,
    )

    val moveToHeaderWithTopScroll: (() -> Unit)? = onMoveToHeader?.let { move ->
        {
            shortcutScope.launch { runCatching { homeListState.animateScrollToItem(0) } }
            move()
        }
    }
    LaunchedEffect(panel) {
        onPanelOpenChanged(panel != null)
        if (panel != null) { if (panel?.isOverlay() == false) retainedPanel = panel; hadPanel = true }
        panelVisibility.targetState = panel != null && panel?.isOverlay() == false
    }
    de.faserf.designsystem.motion.rememberPredictiveBackScrubState(enabled = panel != null || reorderingChannelId != null || moving != null) {
        onUserActivity()
        when {
            panel != null -> { closePanel(); moving = null; lastBackPressMs = 0L }
            reorderingChannelId != null -> { reorderingChannelId = null; lastBackPressMs = 0L }
            moving != null -> { moving = null; lastBackPressMs = 0L }
        }
    }
    BackHandler(enabled = panel == null && reorderingChannelId == null && moving == null && focusState.canJumpToRowStart) {
        onUserActivity()
        val now = System.currentTimeMillis()
        if (now - lastBackPressMs <= 650L) {
            lastBackPressMs = 0L
            if (focusState.focusedIndexInRow > 0) {
                val jump = resolveHomeRowStartTarget(
                    focusState.activeRowKey, displayedApps, state.continueItems, smartFeed, state.previewChannels,
                    jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended,
                    feedScroll, appsScroll, continueScroll, jellyfinRecsScroll, seerrHomeScroll, videoSubsScroll, videoRecsScroll, channelScroll,
                    tvInputIds = tvInputIds, tvInputsScroll = tvInputsScroll, musicContinueScroll = musicContinueScroll,
                )
                shortcutScope.launch {
                    runCatching { jump.scrollState.animateScrollToItem(0) }
                    withFrameNanos { }; focusState.focusedIndexInRow = 0
                    jump.requesterKey?.let { key -> runCatching { requesters[key]?.requestFocus() } }
                }
            } else onStartScreensaver()
        } else lastBackPressMs = now
    }

    Box(Modifier.fillMaxSize().navigationFeedback().onPreviewKeyEvent { event ->
        handleFlickHomeKeyEvent(
            event = event, panel = panel, moving = moving, moveOrder = moveOrder, byPackageKeys = byPackage.keys,
            layoutDirection = layoutDirection, child = child, backgroundEnabled = backgroundEnabled,
            activeRowKey = focusState.activeRowKey, visibleRowKeys = visibleRowKeys, movePress = movePress,
            onUserActivity = onUserActivity, onOpenSettings = ::openSettings,
            onFocusUp = {
                val target = resolveUpwardRowFocusTarget(focusState.activeRowKey, visibleRowKeys, safeLastFocusedByRow(), ::rowStartKey)
                if (target != null) focusRowTarget(target) else false
            },
            onFocusDown = {
                val target = resolveDownwardRowFocusTarget(focusState.activeRowKey, visibleRowKeys, safeLastFocusedByRow(), ::rowStartKey)
                if (target != null) focusRowTarget(target) else false
            },
            onMoveToHeader = moveToHeaderWithTopScroll, onMoveOrderChange = { moveOrder = it },
            onCommitMove = { actions.reorderApps(profile.id, moveOrder.filter(byPackage::containsKey)); moving = null },
            suppressVerticalRowJump = gutterFocused || reorderingChannelId != null,
            verticalDpadPacer = verticalDpadPacer,
            suppressVerticalUp = mediaVerticalZone.first,
            suppressVerticalDown = mediaVerticalZone.second,
        )
    }) {
        val rowStartPad = TvLayout.SafeHorizontal + TvLayout.HomeRowPadding
        val headerHeightDp = 82.dp
        // Clip strictly below the header so no row (even row 0 under pivot scroll) can overlap Start or Clock.
        val rowCtx = FlickHomeRowContext(
            state = state, actions = actions, child = child, appsEmpty = apps.isEmpty(), displayedApps = displayedApps,
            moving = moving, moveOrder = moveOrder, lastTopAction = lastTopAction, focusState = focusState, isIdle = isIdle,
            fontScale = fontScale, backgroundEnabled = backgroundEnabled, rowStartPad = rowStartPad, smartFeed = smartFeed,
            smartFeedRotateSeconds = smartFeedRotateSeconds, smartFeedInlineQr = smartFeedInlineQr,
            jellyfinRecs = jellyfinRecs, seerrTrending = seerrTrending, videoSubscriptions = videoSubscriptions, videoRecommended = videoRecommended,
            tvInputs = resolvedTvInputs, appsScroll = appsScroll, tvInputsScroll = tvInputsScroll, continueScroll = continueScroll, jellyfinRecsScroll = jellyfinRecsScroll, seerrHomeScroll = seerrHomeScroll, videoSubsScroll = videoSubsScroll, videoRecsScroll = videoRecsScroll, musicContinueScroll = musicContinueScroll, channelScroll = channelScroll,
            homeListState = homeListState, headerBottomPx = 0, channels = effectiveChannels,
            reorderingChannelId = reorderingChannelId, heroBrowse = heroBrowse, customAppsByChannel = customAppsByChannel,
            homeFocus = homeFocus, onActiveRowChange = { if (verticalFocusJob?.isActive != true) focusState.commitActiveRow(it, visibleRowKeys) }, onOpenPanel = ::openPanel,
            onSaveMove = { actions.reorderApps(profile.id, moveOrder); moving = null },
            onSmartFeedClick = onSmartFeedClick, onSmartFeedLongPressQr = onSmartFeedLongPressQr, onSmartFeedQuickAction = onSmartFeedQuickAction,
            onContinueFocus = onContinueFocus, onJellyfinRecClick = onJellyfinRecClick, onSeerrItemClick = onSeerrItemClick,
            onVideoItemClick = onVideoItemClick, onOpenVideoHub = onOpenVideoHub,
            onOpenHeroDetail = onOpenHeroDetail,
            onStartReorder = { reorderingChannelId = it },
            onMoveChannelDelta = onMoveChannel,
            onFinishReorder = { reorderingChannelId = null },
            onOpenChannelManager = onOpenChannelManager,
            onHideChannel = { hiddenId ->
                focusedGutterIds.remove(hiddenId)
                if (reorderingChannelId == hiddenId) reorderingChannelId = null
                val remaining = visibleRowKeys.filterNot { it == hiddenId }
                val nextRowKey = remaining.getOrNull(visibleRowKeys.indexOf(hiddenId).coerceIn(0, (remaining.lastIndex).coerceAtLeast(0)))
                onHideChannel(hiddenId)
                if (nextRowKey != null) {
                    shortcutScope.launch {
                        withFrameNanos { }
                        val fk = safeLastFocusedByRow()[nextRowKey] ?: rowStartKey(nextRowKey)
                        if (fk != null) focusRowTarget(UpwardRowFocusTarget(nextRowKey, fk))
                    }
                }
            },
            onGutterFocusChanged = { id, f -> if (f) focusedGutterIds[id] = true else focusedGutterIds.remove(id) },
            pluginShelves = pluginShelves, onOpenPluginLink = onOpenPluginLink, pluginQuickBar = pluginQuickBar,
            rowFocusRestorer = { rk -> (safeLastFocusedByRow()[rk] ?: rowStartKey(rk))?.let { requesters[it] } ?: FocusRequester.Default },
            nowPlayingEnvelope = nowPlayingEnvelope, unifiedMediaActions = unifiedMediaActions,
            jellyfinColdLoading = jellyfinColdLoading, seerrColdLoading = seerrColdLoading, onFirstFilteredJellyfinId = { firstFilteredJfId = it },
            onMediaVerticalZoneChanged = { up, down -> mediaVerticalZone = up to down },
            onMusicTrackKeysChanged = { keys -> if (musicTrackKeys != keys) musicTrackKeys = keys },
        )
        LazyColumn(
            state = homeListState,
            modifier = Modifier
                .fillMaxSize()
                .padding(top = headerHeightDp)
                .clipToBounds()
                .focusGroup()
                .onPlaced { homePlaced = true }
                .then(homeSemantics),
            contentPadding = PaddingValues(top = 6.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            if (!homeText.isNullOrBlank()) item(key = "home-banner-text", contentType = "banner_text") { Text(homeText, style = messageStyle, color = FaserfDarkColors.Text, modifier = Modifier.padding(horizontal = rowStartPad)) }
            if (moving != null) item(key = "moving-hint", contentType = "moving_hint") { Text(stringResource(R.string.tv_moving_hint), style = MaterialTheme.typography.bodySmall, color = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.padding(horizontal = rowStartPad)) }
            renderFlickHomeRows(effectiveChannels, rowCtx)
        }

        FlickPanelAndOverlayLayer(
            panel = panel, retainedPanel = retainedPanel, panelVisibility = panelVisibility,
            layoutDirection = layoutDirection, state = state, actions = actions,
            settingsPage = settingsPage, onSettingsPageChange = { settingsPage = it },
            allAppsScroll = allAppsScroll, focusedAllApp = focusedAllApp, onFocusedApp = { focusedAllApp = it },
            favorites = favorites, byPackage = byPackage, displayedApps = displayedApps,
            onOpenPanel = ::openPanel, onClosePanel = ::closePanel,
            onStartMove = { rf, pkg, order -> focusState.returnFocus = rf; moving = pkg; moveOrder = order; closePanel() },
            onRemoveContinue = { rf, item -> focusState.returnFocus = rf; actions.removeContinue(item); closePanel() },
            onOpenUnifiedSettings = onOpenUnifiedSettings,
        )
        TvMessage(state.message, actions.dismissMessage)
    }
}
