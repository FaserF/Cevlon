// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.snap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.search.drawerSwipeDownDismiss
import app.flick.tv.phone.search.resolveDrawerSwipeDownAction
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import app.flick.tv.homeassistant.HaControl
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.hamqtt.PhoneNotificationBadge
import de.faserf.plugin.PluginSearchHit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 120Hz Pixel-style All Apps Drawer & Universal Search:
 * - Single permanently-mounted bottom search bar riding smoothly above the IME (never recreated!)
 * - Animated Browse <-> Search transition via `AnimatedContent` + `FaserfMotion`
 * - Scrollable Universal Search feed (apps, math, HA toggles, live cards, contacts, shortcuts, plugins)
 * - Swipeable Personal <-> Work `HorizontalPager` with sliding segment indicator
 * - Biometric / Device-Credential Private Space vault footer & Work quiet-mode banner
 */
@Composable
fun PhoneUniversalSearchDrawer(
    apps: List<AppEntry>,
    suggestedApps: List<AppEntry>,
    homeControls: List<HaControl>,
    badges: Map<String, PhoneNotificationBadge>,
    config: PhoneLauncherConfig,
    motion: PhoneDrawerMotion,
    searchQuery: String,
    focusSearchTrigger: Int,
    onSearchChange: (String) -> Unit,
    onLaunchApp: (AppEntry, Rect?) -> Unit,
    onLongPressApp: (AppEntry, Rect?) -> Unit,
    onToggleHaControl: (HaControl) -> Unit,
    onAskAi: (String) -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = false,
    pluginSearchProvider: (suspend (String) -> List<PluginSearchHit>)? = null,
    onOpenPluginHit: ((PluginSearchHit) -> Unit)? = null,
    ecoCfg: de.faserf.common.FaserfRuntimeConfig = de.faserf.common.FaserfRuntimeConfig(),
    onOpenCinemaItem: ((String) -> Unit)? = null,
    onOpenMusicHub: (() -> Unit)? = null,
    onDragAppToHome: ((AppEntry) -> Unit)? = null,
    onDragStartDismissPopup: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val keyboard = LocalSoftwareKeyboardController.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    val autoKeyboardEnabled by rememberUpdatedState(config.drawerAutoKeyboard)
    val personalGridState = rememberLazyGridState(); val workGridState = rememberLazyGridState(); val searchGridState = rememberLazyGridState()
    val appsByPkg = remember(apps) { apps.associateBy { it.packageName } }

    var selectedCategory by remember { mutableStateOf(PhoneAppCategory.ALL) }
    var privateUnlocked by remember { mutableStateOf(false) }
    var configurePrompt by remember { mutableStateOf<de.faserf.common.FeatureAvailability?>(null) }
    var profiles by remember { mutableStateOf<List<AndroidUserProfileInfo>>(emptyList()) }
    var contactMatches by remember { mutableStateOf<List<PhoneContactMatch>>(emptyList()) }
    var shortcutIndex by remember { mutableStateOf<List<PhoneShortcutMatch>>(emptyList()) }
    var shortcutMatches by remember { mutableStateOf<List<PhoneShortcutMatch>>(emptyList()) }
    var appSearchHits by remember { mutableStateOf<List<IndexedSearchHit>>(emptyList()) }
    var pluginHits by remember { mutableStateOf<List<PluginSearchHit>>(emptyList()) }
    var activeChipScope by remember { mutableStateOf(de.faserf.search.SearchScope.ALL) }

    val capabilities by PhoneAppCategorizer.capabilities.collectAsState()
    val aiOverrides by PhoneAppAiCategorizer.overrides.collectAsState()
    val storeCategories by PhoneAppStoreCategoryCache.categories.collectAsState()

    val workProfile = remember(profiles) { profiles.firstOrNull { it.kind == UserProfileKind.WORK } }
    val privateProfile = remember(profiles) { profiles.firstOrNull { it.kind == UserProfileKind.PRIVATE_SPACE } }
    val partitions = remember(apps, workProfile, config.workProfileMode) {
        partitionDrawerApps(apps, workProfile != null, config.workProfileMode)
    }
    val personalApps = partitions.primaryApps
    val workApps = partitions.workApps
    val privateApps = partitions.privateApps
    val hasWorkTab = partitions.hasWorkTab
    val pagerState = rememberPagerState(initialPage = 0, pageCount = { if (hasWorkTab) 2 else 1 })
    val onWorkPage = hasWorkTab && pagerState.currentPage == 1

    LaunchedEffect(apps.size) { profiles = withContext(Dispatchers.IO) { PhoneProfileSupport.listProfiles(context) } }
    LaunchedEffect(apps, config.drawerAiCategorization) {
        val snap = withContext(Dispatchers.IO) { if (capabilities.isEmpty()) PhoneAppCategorizer.refreshCapabilities(context) else capabilities }
        val storeMap = PhoneAppStoreCategoryCache.loadCache(context)
        withContext(Dispatchers.IO) { PhoneAppStoreCategoryCache.syncAndResolveMissing(context, apps) }
        PhoneAppAiCategorizer.refreshIfNeeded(context, apps, PhoneAppCategorizer.resolveAll(apps, snap, storeCategories = storeMap), config.drawerAiCategorization)
    }
    LaunchedEffect(personalApps.size) {
        shortcutIndex = withContext(Dispatchers.IO) {
            personalApps.flatMap { app ->
                PhoneShortcuts.loadForPackage(context, app.packageName, 3).map {
                    PhoneShortcutMatch(app.packageName, it.id, it.shortLabel.ifBlank { it.longLabel }, it.intentUri)
                }
            }.filter { it.label.isNotBlank() }
        }
    }
    LaunchedEffect(searchQuery, pluginSearchProvider) {
        val provider = pluginSearchProvider ?: run { pluginHits = emptyList(); return@LaunchedEffect }
        val q = searchQuery.trim()
        val isCmd = q.startsWith("/")
        val minLen = if (isCmd) 2 else 4
        if (q.length < minLen) { pluginHits = emptyList(); return@LaunchedEffect }
        delay(if (isCmd) 200L else 280L)
        pluginHits = try {
            provider(q).take(6)
        } catch (ex: kotlinx.coroutines.CancellationException) {
            throw ex
        } catch (_: Exception) {
            emptyList()
        }
    }
    LaunchedEffect(searchQuery, shortcutIndex) {
        val q = searchQuery.trim()
        if (q.length < 2) {
            contactMatches = emptyList()
            shortcutMatches = emptyList()
            appSearchHits = emptyList()
            return@LaunchedEffect
        }
        delay(90L)
        val ql = q.lowercase()
        shortcutMatches = shortcutIndex.filter { it.label.lowercase().contains(ql) }.take(4)
        contactMatches = LocalCalendarAndContactsProvider.searchContacts(context, q)
        appSearchHits = PhoneAppSearchIndexer.search(context, q, limit = 6)
    }
    var lastKeyboardReqMs by remember { mutableStateOf(0L) }
    suspend fun requestDrawerSearchKeyboard() {
        val now = android.os.SystemClock.elapsedRealtime()
        if (now - lastKeyboardReqMs < 350L) return
        lastKeyboardReqMs = now
        var focused = false
        for (attempt in 0 until 4) { withFrameNanos {}; focused = runCatching { focusRequester.requestFocus() }.isSuccess; if (focused) break }
        delay(60L)
        if (!shouldRequestSearchFocus(motion.currentFraction())) return
        keyboard?.show()
        val act = generateSequence(context) { (it as? android.content.ContextWrapper)?.baseContext }.filterIsInstance<Activity>().firstOrNull()
        val imm = context.getSystemService(android.content.Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager
        view.post { val t = view.findFocus() ?: view; act?.window?.let { androidx.core.view.WindowInsetsControllerCompat(it, t).show(androidx.core.view.WindowInsetsCompat.Type.ime()) }; runCatching { imm?.showSoftInput(t, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT) } }
    }
    LaunchedEffect(focusSearchTrigger) {
        if (focusSearchTrigger > 0 && (withTimeoutOrNull(2_500L) { snapshotFlow { motion.isSettledOpen }.first { it } } == true) && shouldRequestSearchFocus(motion.currentFraction())) {
            requestDrawerSearchKeyboard()
        }
    }
    val currentSearchQuery by rememberUpdatedState(searchQuery)
    val currentOnSearchChange by rememberUpdatedState(onSearchChange)
    LaunchedEffect(motion) {
        var wasOpen = motion.isSettledOpen
        var wasClosed = motion.isClosedForHomeGestures()
        var pendingAutoKeyboard = false
        snapshotFlow { listOf(motion.isSettledOpen, motion.isDragging, autoKeyboardEnabled, motion.isClosedForHomeGestures()) }.distinctUntilChanged().collect { stateList ->
            val nowOpen = stateList[0]
            val dragging = stateList[1]
            val kbEnabled = stateList[2]
            val nowClosed = stateList[3]
            if (shouldStartAutoKeyboardOnDrawerTransition(wasOpen, nowOpen, kbEnabled)) pendingAutoKeyboard = true
            if (pendingAutoKeyboard && shouldAutoOpenDrawerKeyboard(kbEnabled, nowOpen, dragging)) { pendingAutoKeyboard = false; scope.launch { requestDrawerSearchKeyboard() } }
            if (dragging) pendingAutoKeyboard = false
            if (!wasClosed && nowClosed) {
                pendingAutoKeyboard = false; selectedCategory = PhoneAppCategory.ALL; activeChipScope = de.faserf.search.SearchScope.ALL
                if (currentSearchQuery.isNotBlank()) currentOnSearchChange(""); scope.resetLazyGridToTopIfScrolled(personalGridState); scope.resetLazyGridToTopIfScrolled(workGridState); scope.resetLazyGridToTopIfScrolled(searchGridState)
            }
            wasOpen = nowOpen
            wasClosed = nowClosed
        }
    }
    LaunchedEffect(motion) {
        snapshotFlow { motion.currentFraction() }.distinctUntilChanged().collect { frac ->
            if (shouldClearSearchFocusOnClose(frac)) {
                focusManager.clearFocus(); keyboard?.hide()
                if (selectedCategory != PhoneAppCategory.ALL) selectedCategory = PhoneAppCategory.ALL
            }
        }
    }
    DisposableEffect(Unit) { onDispose { PhoneAppSearchIndexer.closeSession() } }

    val unlockLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        if (res.resultCode == Activity.RESULT_OK) {
            privateUnlocked = true
            privateProfile?.let { PhoneProfileSupport.setProfileQuietMode(context, it.userHandle, false) }
        }
    }
    val liveEcoCfg by rememberUpdatedState(ecoCfg)
    val assistCoord = remember(context, scope) { app.flick.tv.phone.search.PhoneContextAndAssistCoordinator(context, scope) { liveEcoCfg } }
    val currentConfig = androidx.compose.ui.platform.LocalConfiguration.current
    val voiceIsDe = remember(currentConfig) { (currentConfig.locales.get(0) ?: java.util.Locale.ENGLISH).language.startsWith("de") }
    val drawerVoiceController = de.faserf.designsystem.search.rememberFaserfVoiceSearchController(
        german = voiceIsDe,
        onResult = { spoken ->
            if (spoken.isNotBlank()) {
                onSearchChange(spoken)
                if (liveEcoCfg.haConfigured && spoken.trim().startsWith("/ha")) assistCoord.runHaAssist(spoken, voiceIsDe)
            }
        },
    )
    LaunchedEffect(drawerVoiceController.state.errorMessage) {
        drawerVoiceController.state.errorMessage?.takeIf(String::isNotBlank)?.let { err ->
            android.widget.Toast.makeText(context, err, android.widget.Toast.LENGTH_SHORT).show(); drawerVoiceController.clearError()
        }
    }
    val startDrawerVoiceSearch: () -> Unit = { drawerVoiceController.startListening() }

    val effectiveOverrides = if (config.drawerAiCategorization) aiOverrides else emptyMap()
    val excludedPkgs = config.excludedPackages
    val resolvedPersonalMulti = remember(personalApps, capabilities, effectiveOverrides, storeCategories) { PhoneAppCategorizer.resolveAllMulti(personalApps, capabilities, effectiveOverrides, storeCategories) }
    val resolvedWorkMulti = remember(workApps, capabilities, effectiveOverrides, storeCategories) { PhoneAppCategorizer.resolveAllMulti(workApps, capabilities, effectiveOverrides, storeCategories) }
    val resolvedPersonal = remember(resolvedPersonalMulti) { resolvedPersonalMulti.mapValues { it.value.first() } }
    val resolvedWork = remember(resolvedWorkMulti) { resolvedWorkMulti.mapValues { it.value.first() } }
    val personalCategories = remember(personalApps, resolvedPersonalMulti, excludedPkgs) { PhoneAppCategorizer.availableCategoriesMulti(personalApps.filter { it.packageName !in excludedPkgs }, resolvedPersonalMulti) }
    val workCategories = remember(workApps, resolvedWorkMulti, excludedPkgs) { PhoneAppCategorizer.availableCategoriesMulti(workApps.filter { it.packageName !in excludedPkgs }, resolvedWorkMulti) }
    val activeCategories = if (onWorkPage) workCategories else personalCategories
    LaunchedEffect(activeCategories) { if (selectedCategory != PhoneAppCategory.ALL && selectedCategory !in activeCategories) selectedCategory = PhoneAppCategory.ALL }
    val personalFiltered = remember(personalApps, selectedCategory, excludedPkgs, resolvedPersonal, resolvedPersonalMulti) { PhoneSearchEngine.filterByCategory(personalApps, selectedCategory, excludedPkgs, resolvedPersonal, resolvedPersonalMulti) }
    val workFiltered = remember(workApps, selectedCategory, excludedPkgs, resolvedWork, resolvedWorkMulti) { PhoneSearchEngine.filterByCategory(workApps, selectedCategory, excludedPkgs, resolvedWork, resolvedWorkMulti) }
    val searchPool = if (onWorkPage) workApps else personalApps
    val searchIndex = remember(searchPool) { PhoneSearchIndex(searchPool) }
    val ecosystem = remember(context) { (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem }
    val prefsStore = remember(context) { PhoneLauncherPrefsStore.get(context) }
    val usSession = app.flick.tv.phone.search.rememberUniversalSearchSession(
        context = context, scope = scope, ecosystem = ecosystem, prefsStore = prefsStore,
        ecoCfg = ecoCfg, searchQuery = searchQuery, activeChipScope = activeChipScope,
        excludedPkgs = excludedPkgs, searchPool = searchPool, searchIndex = searchIndex,
        contactMatches = contactMatches, shortcutMatches = shortcutMatches,
        pluginHits = pluginHits, appSearchHits = appSearchHits,
        onLaunchApp = { entry -> onLaunchApp(entry, null) },
        onOpenCinemaItem = { id -> onSearchChange(""); onClose(); onOpenCinemaItem?.invoke(id) },
        onOpenMusicHub = { onSearchChange(""); onClose(); onOpenMusicHub?.invoke() },
        onOpenPluginHit = onOpenPluginHit,
        onCloseDrawer = { keyboard?.hide(); focusManager.clearFocus(); onSearchChange(""); onClose() },
    )
    val personalizer = usSession.personalizer
    val universalState = usSession.state
    val german = usSession.german
    val recentQueries = usSession.recentQueries
    val isSearchMode = searchQuery.isNotBlank() || activeChipScope != de.faserf.search.SearchScope.ALL
    val activeGridState = when {
        isSearchMode -> searchGridState
        onWorkPage -> workGridState
        else -> personalGridState
    }
    val nestedScroll = remember(motion, activeGridState, config.drawerBottomUpGrid, isSearchMode) {
        motion.createDrawerNestedScroll {
            if (config.drawerBottomUpGrid && !isSearchMode) !activeGridState.canScrollForward
            else !activeGridState.canScrollBackward
        }
    }

    val baseAlpha = config.drawerOpacity.coerceIn(0.45f, 1.0f)
    val backdropTop = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = (baseAlpha * 0.94f).coerceIn(0.42f, 0.98f))
    val backdropBottom = MaterialTheme.colorScheme.surface.copy(alpha = baseAlpha)
    val togglePrivateVault: () -> Unit = {
        handleTogglePrivateVault(context, privateProfile, privateUnlocked, { unlockLauncher.launch(it) }) { privateUnlocked = it }
    }
    val vaultAllApps = remember(personalApps, workApps) { personalApps + workApps }
    val (hiddenVaultCount, lockedVaultCount) = remember(vaultAllApps, config.hiddenPackages, config.lockedPackages) {
        computeVaultCounts(vaultAllApps, config.hiddenPackages, config.lockedPackages)
    }
    val vaultAuth = rememberVaultAuthRequester()
    var openVaultKind by remember { mutableStateOf<de.faserf.designsystem.launcher.AppVaultKind?>(null) }
    val hiddenAuthTitle = stringResource(R.string.vault_hidden_title)
    val lockedAuthTitle = stringResource(R.string.vault_locked_title)
    val vaultAuthDesc = stringResource(R.string.vault_auth_prompt_desc)

    val toggleWorkPause: (() -> Unit)? = workProfile?.let { wp ->
        {
            PhoneProfileSupport.setProfileQuietMode(context, wp.userHandle, !wp.isQuietModeEnabled)
            scope.launch { profiles = withContext(Dispatchers.IO) { PhoneProfileSupport.listProfiles(context) } }
        }
    }

    val searchBarAtTop = config.drawerSearchPosition == PhoneSearchBarPosition.TOP
    val imeVisible = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val swipeDownDismissMod = Modifier.drawerSwipeDownDismiss(
        motion = motion,
        isSearchOrKeyboardActive = { resolveDrawerSwipeDownAction(imeVisible, searchQuery, activeChipScope != de.faserf.search.SearchScope.ALL) == app.flick.tv.phone.search.DrawerSwipeDownAction.DISMISS_KEYBOARD_AND_SEARCH },
        onDismissKeyboardAndSearch = { keyboard?.hide(); focusManager.clearFocus(); if (activeChipScope != de.faserf.search.SearchScope.ALL) activeChipScope = de.faserf.search.SearchScope.ALL; if (searchQuery.isNotBlank()) onSearchChange("") },
    )
    val searchBarSlot: @Composable () -> Unit = {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(swipeDownDismissMod)
                .padding(horizontal = 16.dp)
                .graphicsLayer {
                    val frac = motion.currentFraction().coerceIn(0f, 1f)
                    if (!reducedMotion) {
                        val inv = 1f - frac
                        translationY = inv * 18f
                        scaleX = 0.97f + 0.03f * frac
                        scaleY = 0.97f + 0.03f * frac
                        alpha = 0.55f + 0.45f * frac
                    }
                },
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            PhoneDrawerUniversalSearchBar(
                query = searchQuery, focusRequester = focusRequester,
                onQueryChange = { next -> if (next.isEmpty() && searchQuery.isNotEmpty()) activeChipScope = de.faserf.search.SearchScope.ALL; onSearchChange(next) },
                onSubmit = {
                    app.flick.tv.phone.search.handleUniversalSearchSubmit(
                        context = context, searchQuery = searchQuery, universalState = universalState,
                        topApp = universalState.sections.firstOrNull { it.scope == de.faserf.search.SearchScope.APPS }?.items?.firstOrNull()?.payload as? AppEntry,
                        personalizer = personalizer, onRecentsUpdated = usSession.onRecentsUpdated,
                        onHideKeyboard = { keyboard?.hide() }, onLaunchApp = { onLaunchApp(it, null) },
                        searchPool = searchPool, excludedPackages = excludedPkgs, searchIndex = searchIndex,
                    )
                },
                onVoiceClick = startDrawerVoiceSearch,
                onClose = { activeChipScope = de.faserf.search.SearchScope.ALL; keyboard?.hide(); focusManager.clearFocus(); onClose() },
                isLiveSearching = universalState.isLoadingLive, reducedMotion = reducedMotion,
            )
        }
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .statusBarsPadding()
            .clip(LauncherShapeTokens.SheetTop)
            .background(Brush.verticalGradient(listOf(backdropTop, backdropBottom)))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.22f),
                shape = LauncherShapeTokens.SheetTop,
            )
            .nestedScroll(nestedScroll)
            .displayCutoutPadding()
            .navigationBarsPadding()
            .imePadding(),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(top = 10.dp, bottom = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            app.flick.tv.phone.search.PhoneDrawerDragHandle(
                motion = motion,
                onDismissKeyboard = { keyboard?.hide(); focusManager.clearFocus() },
            )
            if (searchBarAtTop) searchBarSlot()
            PhoneDrawerHandoffPill(ecosystem = ecosystem, modifier = swipeDownDismissMod.padding(horizontal = 16.dp))

            if (!isSearchMode && hasWorkTab) {
                PhoneDrawerProfileSegmentBar(
                    pagerState = pagerState,
                    personalLabel = stringResource(R.string.phone_tab_personal),
                    workLabel = stringResource(R.string.phone_tab_work),
                    onSelectPage = { idx -> scope.launch { pagerState.animateScrollToPage(idx) } },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }

            AnimatedContent(
                targetState = isSearchMode,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(snap()) togetherWith fadeOut(snap())
                    } else {
                        (fadeIn(FaserfMotion.fastTween()) + slideInVertically(FaserfMotion.spatialSnappy()) { it / 16 }) togetherWith
                            fadeOut(FaserfMotion.fastTween())
                    }
                },
                label = "drawer_browse_search_mode",
                modifier = Modifier.fillMaxWidth().weight(1f),
            ) { searching ->
                if (searching) {
                    app.flick.tv.phone.search.PhoneIntelligentSearchFeed(
                        context = context,
                        gridState = searchGridState,
                        rawQuery = searchQuery,
                        activeChipScope = activeChipScope,
                        searchState = universalState,
                        recentQueries = recentQueries,
                        badges = badges,
                        config = config,
                        german = german,
                        reducedMotion = reducedMotion,
                        onSelectScope = { activeChipScope = it },
                        onPickQuery = { q -> onSearchChange(q) },
                        onClearRecents = { personalizer.clearRecentQueries(); usSession.onRecentsUpdated(emptyList()) },
                        onSelectItem = { item -> app.flick.tv.phone.search.recordSearchChoiceWithSkip(personalizer, universalState, item, searchQuery, usSession.onRecentsUpdated); item.onPrimaryAction() },
                        onLaunchAppTile = { entry, rect ->
                            app.flick.tv.phone.search.recordAppChoiceWithSkip(personalizer, universalState, entry, searchQuery, usSession.onRecentsUpdated)
                            onLaunchApp(entry, rect)
                        },
                        onLongPressApp = onLongPressApp,
                        onContinueGemini = { q -> PhoneSystemActions.openAskGemini(context, q) },
                        onContinueHermes = { onSearchChange(""); onClose(); onAskAi(searchQuery) },
                        onHideKeyboard = { keyboard?.hide() },
                        appsByPkg = appsByPkg, onDragAppToHome = onDragAppToHome, onDragStartDismissPopup = onDragStartDismissPopup,
                    )
                } else {
                    HorizontalPager(
                        state = pagerState,
                        modifier = Modifier.fillMaxSize().testTag("drawer/browse_pager"),
                    ) { page ->
                        val pageIsWork = hasWorkTab && page == 1
                        PhoneDrawerGridPage(
                            gridState = if (pageIsWork) workGridState else personalGridState,
                            apps = if (pageIsWork) workFiltered else personalFiltered,
                            allProfileApps = if (pageIsWork) workApps else personalApps,
                            suggestedApps = if (pageIsWork) emptyList() else suggestedApps,
                            availableCategories = if (pageIsWork) workCategories else personalCategories,
                            selectedCategory = selectedCategory,
                            badges = badges,
                            config = config,
                            isWorkPage = pageIsWork,
                            isSearchMode = false,
                            hasPrivateVault = !pageIsWork && (privateProfile != null || privateApps.isNotEmpty()),
                            privateApps = privateApps,
                            privateUnlocked = privateUnlocked,
                            workProfile = if (pageIsWork) workProfile else null,
                            reducedMotion = reducedMotion,
                            onSelectCategory = { selectedCategory = it },
                            onLaunchApp = onLaunchApp, onLongPressApp = onLongPressApp,
                            onDragAppToHome = onDragAppToHome, onDragStartDismissPopup = onDragStartDismissPopup,
                            onTogglePrivateVault = togglePrivateVault,
                            onToggleWorkPause = if (pageIsWork) toggleWorkPause else null,
                            onHideKeyboard = { keyboard?.hide() },
                            ecoCfg = ecoCfg,
                            onUnavailableAppClick = { configurePrompt = it },
                            hiddenCount = hiddenVaultCount, lockedCount = lockedVaultCount,
                            onOpenHiddenVault = {
                                if (config.hiddenAppsAuthRequired) vaultAuth.verify(hiddenAuthTitle, vaultAuthDesc) { if (it) openVaultKind = de.faserf.designsystem.launcher.AppVaultKind.HIDDEN }
                                else openVaultKind = de.faserf.designsystem.launcher.AppVaultKind.HIDDEN
                            },
                            onOpenLockedVault = { vaultAuth.verify(lockedAuthTitle, vaultAuthDesc) { if (it) openVaultKind = de.faserf.designsystem.launcher.AppVaultKind.LOCKED } },
                            swipeDownModifier = swipeDownDismissMod,
                        )
                    }
                }
            }
            app.flick.tv.phone.search.PhoneSearchAssistAndActionHost(
                context = context, scope = scope, ecoCfg = ecoCfg,
                searchQuery = searchQuery, universalState = universalState,
                activeChipScope = activeChipScope, german = german, reducedMotion = reducedMotion,
                onGoogleAi = { q -> PhoneSystemActions.openGoogleAiSearch(context, q) },
                onGoogleWeb = { q -> PhoneSystemActions.openWebSearch(context, q) },
                onGemini = { q -> PhoneSystemActions.openAskGemini(context, q) },
                onHermesChat = { q -> onSearchChange(""); onClose(); onAskAi(q) },
                onHideKeyboard = { keyboard?.hide() },
                assistCoord = assistCoord,
            )
            if (!searchBarAtTop) searchBarSlot()
        }

        app.flick.tv.phone.search.PhoneDrawerVaultHost(openVaultKind = openVaultKind, allApps = vaultAllApps, config = config, prefsStore = prefsStore, onLaunchApp = onLaunchApp, onDismiss = { openVaultKind = null })
        configurePrompt?.let { target ->
            val eco = (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem
            app.flick.tv.ui.components.ConfigureFeaturePromptDialog(
                availability = target, isGerman = (androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0) ?: java.util.Locale.ENGLISH).language.equals("de", ignoreCase = true), isTv = false,
                onConfigureNow = { sec -> onClose(); eco?.openOverlay(app.flick.tv.EcosystemOverlay.LauncherSettings(initialSectionId = sec)) },
                onToggleHideUnavailable = { eco?.configStore?.update { it.copy(hideUnavailableFeatures = true) }; eco?.configStore?.markLocalOverride("hide_unavailable_features") },
                onDismiss = { configurePrompt = null },
            )
        }
    }
}
