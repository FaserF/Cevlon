// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.home.HermesDjHandler
import app.flick.tv.home.HomePolicy
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.PixelPhoneShell
import app.flick.tv.home.rememberHeroWallpaperController
import app.flick.tv.homeassistant.HaCameraPipBus
import app.flick.tv.phone.PhoneWorkspaceStore
import app.flick.tv.ui.components.LocalNavigationFeedback
import app.flick.tv.ui.theme.FlickTheme
import de.faserf.common.DeviceModeHelper
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.UnifiedWallpaperStore
import de.faserf.common.WallpaperSourceMode
import de.faserf.common.withAppLocale
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.AttachFrameTimeGovernor
import de.faserf.designsystem.glass.FaserfSkeletonClockProvider
import de.faserf.designsystem.glass.FrameTimeGovernor
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.glass.rememberAdaptiveGlassTier
import de.faserf.designsystem.motion.FaserfSharedTransitionHost
import de.faserf.designsystem.motion.LocalFaserfSpatialDepthMode
import de.faserf.designsystem.motion.LocalMorphOriginRegistry
import de.faserf.designsystem.motion.MorphOriginRegistry
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.SharedContainerMorphHost
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.settingsui.SettingsSchema
import de.faserf.tokens.SpatialDepthMode
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

private val CAMERA_PIP_IDENT_RE = Regex("^[a-z0-9_]+$")
private val CAMERA_PIP_ENTITY_RE = Regex("^[a-z0-9_]+\\.[a-z0-9_]+$")

@OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class) @Composable
internal fun MainActivityRootContent(
    activity: ComponentActivity,
    model: LauncherViewModel,
    runtime: FlickRuntime,
    ecosystem: FaserfEcosystemHost,
    homeShortcutVersion: StateFlow<Int>,
    searchShortcutVersion: StateFlow<Int> = kotlinx.coroutines.flow.MutableStateFlow(0),
    pendingSelectTab: kotlinx.coroutines.flow.MutableStateFlow<String?> = kotlinx.coroutines.flow.MutableStateFlow(null),
    launchers: MainActivityLaunchers,
    openAndroid: (Intent) -> Unit,
    openHomeCamera: (String) -> Unit,
    configureWindowMode: (Boolean) -> Unit,
) {
    val sounds = runtime.navigationSounds
    CompositionLocalProvider(LocalActivityResultRegistryOwner provides activity) {
        val state by model.state.collectAsStateWithLifecycle()
        val ecoOverlay by ecosystem.overlay.collectAsStateWithLifecycle()
        val previousOverlay by ecosystem.previousOverlay.collectAsStateWithLifecycle()
        val tuning by ecosystem.tuning.state.collectAsStateWithLifecycle()
        val ecoCfg by ecosystem.configStore.state.collectAsStateWithLifecycle()
        val djScope = rememberCoroutineScope()
        val inFlightCameraPipIds = remember { mutableSetOf<String>() }
        var selectedTab by androidx.compose.runtime.saveable.rememberSaveable(
            stateSaver = androidx.compose.runtime.saveable.Saver(
                save = { it.name },
                restore = { name -> runCatching { LauncherTab.valueOf(name) }.getOrDefault(LauncherTab.ForYou) },
            ),
        ) { mutableStateOf(LauncherTab.ForYou) }
        var showNowPlaying by remember { mutableStateOf(false) }
        var showNotificationsDrawer by remember { mutableStateOf(false) }
        var pendingMusicAiMood by remember { mutableStateOf("") }
        val incomingTab by pendingSelectTab.collectAsStateWithLifecycle()
        LaunchedEffect(incomingTab) {
            val raw = incomingTab ?: return@LaunchedEffect
            runCatching { LauncherTab.valueOf(raw) }.getOrNull()?.let { selectedTab = it }
            pendingSelectTab.value = null
        }
        val musicEnabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubTabEnabled
        val isTvIdle by app.flick.tv.platform.TvIdlePowerController.isIdle.collectAsStateWithLifecycle()
        val playbackReady by ecosystem.isPlaybackInitialized.collectAsStateWithLifecycle()
        val isPlayingForLifecycleFlow = remember(ecosystem, playbackReady) {
            if (playbackReady) ecosystem.playbackController.uiState.map { it.isPlaying }.distinctUntilChanged()
            else kotlinx.coroutines.flow.flowOf(false)
        }
        val isPlayingMediaOnTv by isPlayingForLifecycleFlow.collectAsStateWithLifecycle(initialValue = false)
        val activeEnvelope = if (playbackReady) app.flick.tv.media.rememberUnifiedNowPlayingState(ecosystem).activeEnvelope else de.faserf.designsystem.media.NowPlayingEnvelope.Empty
        val djHandler = remember(ecosystem, model, djScope) {
            HermesDjHandler(djScope, ecosystem.configStore, ecosystem.tuning, { ecosystem.playbackController }, { selectedTab = it }, model::message)
        }
        val actions = remember(model, sounds) { createMainActivityActions(activity, model, runtime, launchers) }
        val feedback = remember(model, sounds) { { sounds.play(model.state.value.settings.navigationSound) } }
        val baseDensity = LocalDensity.current
        val eyeCareReady by ecosystem.isEyeCareInitialized.collectAsStateWithLifecycle()
        val mediaTabReady by ecosystem.isMediaTabRepoInitialized.collectAsStateWithLifecycle()
        val zeroEyeCareFlow = remember { kotlinx.coroutines.flow.MutableStateFlow(0) }
        val readingScale = if (eyeCareReady) ecosystem.eyeCare.targetState.collectAsStateWithLifecycle().value.readingScaleMultiplier else 1.0f
        val localizedContext = remember(activity, ecoCfg.appLanguage) { activity.withAppLocale(ecoCfg.appLanguage) }
        val isPhoneDevice = remember(activity, ecoCfg.formFactorOverride) {
            DeviceModeHelper.isPhoneMode(activity, ecoCfg.formFactorOverride)
        }
        MainActivityLocusAndSyncEffects(
            activity = activity, ecosystem = ecosystem, ecoCfg = ecoCfg, ecoOverlay = ecoOverlay,
            selectedTab = selectedTab, onSelectTab = { selectedTab = it }, musicEnabled = musicEnabled,
            isPhoneDevice = isPhoneDevice, isTvIdle = isTvIdle, playbackReady = playbackReady,
            isPlayingMediaOnTv = isPlayingMediaOnTv,
            activeEnvelope = activeEnvelope, navigationSound = state.settings.navigationSound,
            sounds = sounds, wallpapers = runtime.wallpapers, updateController = runtime.updates,
        )
        // Apply TV viewing-distance text scaling only on TV; Phone keeps native 1.0x M3 Expressive scale.
        val baseTextScale = if (isPhoneDevice) 1.0f else tuning.uiTextScale
        val effectiveTextScale = (baseTextScale * readingScale).coerceIn(0.8f, 1.75f)
        val scaledDensity = remember(baseDensity, effectiveTextScale) {
            Density(baseDensity.density, baseDensity.fontScale * effectiveTextScale)
        }
        val perfMode by app.flick.tv.platform.PerformanceModeStore.mode.collectAsStateWithLifecycle()
        val lowEndPerf = remember(activity, perfMode) {
            app.flick.tv.platform.PerformanceModeStore.isLowEndEffective(activity)
        }
        val detectedGlassTier = when {
            lowEndPerf -> de.faserf.designsystem.tv.TvGraphicsCapabilityTier.TIER_1_STICK_60FPS.toGlassTier()
            isPhoneDevice -> rememberAdaptiveGlassTier()
            else -> remember(activity, ecoCfg.oledBlackoutEnabled) {
                de.faserf.designsystem.tv.detectTvGraphicsTier(activity, isOledMode = ecoCfg.oledBlackoutEnabled).toGlassTier()
            }
        }
        var activeGlassTier by remember(detectedGlassTier) { mutableStateOf(detectedGlassTier) }
        val resolvedTvTier = remember(activeGlassTier, lowEndPerf) {
            if (lowEndPerf) de.faserf.designsystem.tv.TvGraphicsCapabilityTier.TIER_1_STICK_60FPS
            else de.faserf.designsystem.tv.TvGraphicsCapabilityTier.fromGlassTier(activeGlassTier)
        }
        val frameGovernor = remember(detectedGlassTier) { FrameTimeGovernor(initialTier = detectedGlassTier) }
        val morphOrigins = remember { MorphOriginRegistry() }
        val reducedMotion = rememberIsReducedMotion()
        val overlayBackScrub = rememberPredictiveBackScrubState(enabled = ecoOverlay != EcosystemOverlay.None) {
            val standalone = ecosystem.launchedStandalone
            ecosystem.closeOverlay()
            if (standalone && ecosystem.overlay.value == EcosystemOverlay.None) activity.finish()
        }
        // On TV, only accept monotonic downgrades (higher ordinal = lighter tier) so root tree never ping-pongs.
        AttachFrameTimeGovernor(governor = frameGovernor, window = activity.window) { next ->
            if (isPhoneDevice || next.ordinal > activeGlassTier.ordinal) {
                activeGlassTier = next
            }
        }
        CompositionLocalProvider(
            LocalNavigationFeedback provides feedback,
            app.flick.tv.ui.components.LocalLauncherSoundSurface provides de.faserf.settingsui.sound.LauncherSoundSurface.LAUNCHER_HOME,
            LocalDensity provides scaledDensity,
            LocalContext provides localizedContext,
            LocalConfiguration provides localizedContext.resources.configuration,
            LocalFaserfGlassTier provides activeGlassTier,
            de.faserf.designsystem.shell.LocalFaserfAutoHideBottomBarEnabled provides ecoCfg.autoHideBottomBarEnabled,
            de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier provides resolvedTvTier,
            LocalFaserfSpatialDepthMode provides if (lowEndPerf) SpatialDepthMode.OFF else SpatialDepthMode.fromWire(ecoCfg.spatialDepthMode),
            de.faserf.designsystem.motion.LocalFaserfMotionMode provides if (lowEndPerf) de.faserf.tokens.FaserfMotionMode.REDUCED else de.faserf.tokens.FaserfMotionMode.fromWire(ecoCfg.motionMode),
            LocalMorphOriginRegistry provides morphOrigins,
        ) {
            FaserfSkeletonClockProvider {
                FlickTheme(state.settings.largeText, state.settings.appearance, ecosystem.configStore.current.dynamicColorEnabled) {
                    val rootHost: @Composable (@Composable () -> Unit) -> Unit = { inner ->
                        if (isPhoneDevice) FaserfSharedTransitionHost(modifier = Modifier.fillMaxSize()) { inner() }
                        else inner()
                    }
                    rootHost { Box(Modifier.fillMaxSize()) {
                        val backPeekP = if (ecoOverlay != EcosystemOverlay.None && previousOverlay == EcosystemOverlay.None) overlayBackScrub.progress else 0f
                        Box(Modifier.fillMaxSize().focusProperties { canFocus = ecoOverlay == EcosystemOverlay.None; enter = { if (ecoOverlay != EcosystemOverlay.None) androidx.compose.ui.focus.FocusRequester.Cancel else androidx.compose.ui.focus.FocusRequester.Default } }.graphicsLayer { if (backPeekP > 0.005f) { val s = 0.94f + 0.06f * backPeekP; scaleX = s; scaleY = s } }) {
                            val activeProf = HomePolicy.profile(state.settings)
                            val context = LocalContext.current
                            val isPhoneMode = remember(ecoCfg.formFactorOverride) { DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride) }
                            val unifiedWall by UnifiedWallpaperStore.state.collectAsStateWithLifecycle()
                            val jfRecsForHero = if (mediaTabReady) ecosystem.mediaTabRepo.state.collectAsStateWithLifecycle().value.jfRecs else emptyList()
                            val heroBrowse = rememberHeroWallpaperController(
                                ecoCfg = ecoCfg,
                                sourceMode = unifiedWall.sourceMode,
                                intervalSeconds = unifiedWall.intervalSeconds,
                                onFallbackAdvance = { UnifiedWallpaperStore.advanceFallback(context) },
                                currentFallbackUrl = unifiedWall.currentUrl,
                                currentFallbackTitle = unifiedWall.currentTitle,
                                currentFallbackCredit = unifiedWall.currentCredit,
                                jellyfinRecs = jfRecsForHero,
                                isIdle = !isPhoneMode && isTvIdle,
                                isOverlayOpen = ecoOverlay != EcosystemOverlay.None,
                            )
                            val backdropFocus = remember { TvBackdropFocusState() }
                            // Draw-phase providers updated once on mount so 120Hz drags never recompose MainActivity.
                            var phoneBackdropProvider by remember { mutableStateOf<() -> Float>({ 0f }) }
                            var phoneParallaxProvider by remember { mutableStateOf<() -> Float>({ 0f }) }
                            LaunchedEffect(isPhoneMode) { configureWindowMode(isPhoneMode) }
                            val bgUrl = when (unifiedWall.sourceMode) {
                                WallpaperSourceMode.Local -> state.displayedWallpaperUri ?: unifiedWall.currentUrl
                                WallpaperSourceMode.Url -> unifiedWall.customUrl.ifBlank { state.displayedWallpaperUri ?: unifiedWall.currentUrl }
                                else -> unifiedWall.currentUrl.ifBlank { state.displayedWallpaperUri }
                            }
                            TvBackdropSlot(
                                backdropFocus = backdropFocus,
                                heroBrowse = heroBrowse,
                                bgUrl = bgUrl,
                                isPhoneMode = isPhoneMode,
                                showHeroMetaForTab = selectedTab == LauncherTab.ForYou,
                                backdropProgress = { phoneBackdropProvider() },
                                dimAmount = state.wallpaperSettings.dimAmount,
                                blurAmount = state.wallpaperSettings.blurAmount,
                                parallaxFraction = { phoneParallaxProvider() },
                                activeNowPlayingArtworkUrl = activeEnvelope.artworkUrl.takeIf { activeEnvelope.isActive && activeEnvelope.isPlaying },
                            )
                            if (isPhoneMode) {
                                val phoneHomeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
                                val haLiveSnap by ecosystem.haLiveRepo.state.collectAsStateWithLifecycle()
                                val phoneHaControls = remember(state.homeControls, haLiveSnap.entities) {
                                    val liveDevices = ecosystem.liveHaControls().filter {
                                        it.id.substringBefore('.') in de.faserf.ecosystem.ha.HaLiveStateRepository.INTERACTIVE_DEVICE_DOMAINS
                                    }
                                    liveDevices.ifEmpty { state.homeControls }
                                }
                                PixelPhoneShell(
                                    apps = state.apps, configStore = ecosystem.configStore,
                                    playbackController = ecosystem.playbackController, homeShortcutVersion = phoneHomeShortcut,
                                    weather = state.weather, homeControls = phoneHaControls,
                                    onToggleHomeControl = { ctrl ->
                                        val inLive = ecosystem.haLiveRepo.state.value.entities.any { it.entityId == ctrl.id }
                                        if (inLive) {
                                            djScope.launch { ecosystem.haLiveRepo.toggle(ctrl.id) }
                                        } else {
                                            model.setHomePower(ctrl, ctrl.state != "on")
                                        }
                                    },
                                    onOpenWallpaperPicker = { ecosystem.openOverlay(EcosystemOverlay.WallpaperAndStyle) },
                                    onOpenHomeSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = SettingsSchema.SECTION_LAUNCHER)) },
                                    onBindBackdropProgressProvider = { phoneBackdropProvider = it },
                                    onBindParallaxProvider = { phoneParallaxProvider = it },
                                    onLaunchApp = actions.launchApp,
                                    onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
                                    onOpenMediaHub = { ecosystem.openOverlay(EcosystemOverlay.Music) },
                                    onOpenCinemaItem = { itemId -> ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = itemId)) },
                                    onOpenQrLogin = { ecosystem.openOverlay(EcosystemOverlay.QrSsoLogin) },
                                    onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                                    heroBrowse = heroBrowse,
                                )
                            } else {
                                val tvHomeShortcut by homeShortcutVersion.collectAsStateWithLifecycle()
                                val tvSearchShortcut by searchShortcutVersion.collectAsStateWithLifecycle()
                                TvShellCoordinator(
                                    application = activity.application, state = state, actions = actions, ecosystem = ecosystem,
                                    ecoCfg = ecoCfg, tuning = tuning, activeProfile = activeProf, selectedTab = selectedTab,
                                    musicEnabled = musicEnabled, heroMetaVisible = backdropFocus.heroMetaVisible,
                                    showNowPlaying = showNowPlaying, showNotificationsDrawer = showNotificationsDrawer,
                                    pendingMusicAiMood = pendingMusicAiMood, homeShortcutVersion = tvHomeShortcut,
                                    searchShortcutVersion = tvSearchShortcut,
                                    djHandler = djHandler, onSelectTab = { selectedTab = it },
                                    onShowNowPlaying = { showNowPlaying = it },
                                    onShowNotificationsDrawer = { showNotificationsDrawer = it },
                                    onMusicAiMoodChange = { pendingMusicAiMood = it },
                                    onContinueFocus = {
                                        backdropFocus.focusedContinue = it
                                        heroBrowse.isFocusedContinue = it != null
                                    },
                                    onHeroMetaVisible = { backdropFocus.heroMetaVisible = it },
                                    onMessage = model::message, onOpenHomeCamera = openHomeCamera,
                                    cameraPipFlow = HaCameraPipBus.alert,
                                    onDismissCameraPip = { HaCameraPipBus.dismiss() },
                                    onRunCameraPipAction = { alert ->
                                        if (!inFlightCameraPipIds.add(alert.id)) return@TvShellCoordinator
                                        val raw = alert.confirmActionService?.trim().orEmpty()
                                        val sepIdx = raw.indexOfAny(charArrayOf(':', '|'))
                                        val svcSpec = (if (sepIdx >= 0) raw.substring(0, sepIdx) else raw).trim()
                                        val explicitEntity = (if (sepIdx >= 0) raw.substring(sepIdx + 1) else "").trim()
                                        val svcParts = svcSpec.split('.')
                                        val domain = svcParts.getOrNull(0).orEmpty()
                                        val service = svcParts.getOrNull(1).orEmpty()
                                        val validSvc = svcParts.size == 2 && CAMERA_PIP_IDENT_RE.matches(domain) && CAMERA_PIP_IDENT_RE.matches(service)
                                        val validEntity = explicitEntity.isEmpty() || CAMERA_PIP_ENTITY_RE.matches(explicitEntity)
                                        if (!validSvc || !validEntity) {
                                            inFlightCameraPipIds.remove(alert.id)
                                            model.message("Invalid camera action")
                                            if (HaCameraPipBus.alert.value?.id == alert.id) HaCameraPipBus.dismiss()
                                        } else {
                                            val entityId = explicitEntity.ifBlank { if (domain == "camera") alert.cameraEntityId else "" }
                                            djScope.launch {
                                                try {
                                                    val ok = ecosystem.haLiveRepo.callService(domain, service, entityId)
                                                    val label = alert.confirmActionLabel?.takeIf { it.isNotBlank() } ?: "Action"
                                                    model.message(if (ok) "$label triggered" else "$label failed")
                                                } finally {
                                                    inFlightCameraPipIds.remove(alert.id)
                                                    if (HaCameraPipBus.alert.value?.id == alert.id) HaCameraPipBus.dismiss()
                                                }
                                            }
                                        }
                                    },
                                    heroBrowse = heroBrowse,
                                    activeEnvelope = activeEnvelope,
                                )
                            }
                        }
                        SharedContainerMorphHost(
                            visible = ecoOverlay != EcosystemOverlay.None,
                            originRectInRoot = morphOrigins.lastOrigin,
                            predictiveBackProgress = { if (previousOverlay == EcosystemOverlay.None) overlayBackScrub.progress else 0f },
                            maxScrimAlpha = 0.45f,
                            onDismissComplete = { if (ecoOverlay == EcosystemOverlay.None) morphOrigins.clearLast() },
                        ) {
                            val renderOverlay: @Composable (EcosystemOverlay, Boolean) -> Unit = { targetOverlay, isUnderlay ->
                                FaserfOverlayHost(
                                    activity = activity, ecoOverlay = targetOverlay, ecosystem = ecosystem,
                                    ecoCfg = ecoCfg, tuning = tuning, djHandler = djHandler,
                                    openAndroid = openAndroid, onSelectTab = { selectedTab = it },
                                    allApps = state.apps, previewChannels = state.previewChannels,
                                    onResetDefaultLayout = {
                                        PhoneWorkspaceStore.clearDisk(activity)
                                        model.updateSettings(state.settings, state.settings.copy(favorites = null))
                                        model.message("Home layout reset to default")
                                    },
                                    onTriggerBackup = {
                                        model.prepareBackup()
                                        djScope.launch {
                                            val res = EcosystemGlueHelpers.exportAndUploadPhoneBackup(activity, ecosystem)
                                            model.message(res.fold({ "Backup uploaded ($it)" }, { "Backup failed: ${it.message}" }))
                                        }
                                    },
                                    onTriggerRestore = {
                                        djScope.launch {
                                            val res = EcosystemGlueHelpers.downloadAndRestorePhoneBackup(activity, ecosystem)
                                            model.message(res.fold({ it }, { "Restore failed: ${it.message}" }))
                                        }
                                    },
                                    onMessage = model::message, updateController = runtime.updates,
                                    pendingMusicAiMood = pendingMusicAiMood, onMusicAiMoodConsumed = { pendingMusicAiMood = "" },
                                    wallpaperSettings = state.wallpaperSettings, currentWallpaperUri = state.displayedWallpaperUri,
                                    onSaveWallpaperSettings = { b, n -> model.saveWallpaperSettings(b, n) {} },
                                    onNextWallpaper = model::rotateWallpaper,
                                    onChooseWallpaperPhotos = actions.chooseWallpaperPhotos,
                                    onChooseWallpaperFolder = actions.chooseWallpaperFolder,
                                    isPeekUnderlay = isUnderlay,
                                )
                            }
                            if (previousOverlay != EcosystemOverlay.None) {
                                PredictiveLayerPeekContainer(
                                    progress = overlayBackScrub.progress,
                                    swipeEdge = overlayBackScrub.swipeEdge,
                                    reducedMotion = reducedMotion,
                                    underneathContent = {
                                        Box(Modifier.fillMaxSize().background(Color(0xFF060913)).focusProperties { canFocus = false }) {
                                            renderOverlay(previousOverlay, true)
                                        }
                                    },
                                    foregroundContent = {
                                        Box(Modifier.fillMaxSize().background(Color(0xFF060913))) {
                                            renderOverlay(ecoOverlay, false)
                                        }
                                    },
                                )
                            } else {
                                Box(Modifier.fillMaxSize().background(Color(0xFF060913))) { renderOverlay(ecoOverlay, false) }
                            }
                        }
                        FaserfHoistedPipAndRemoteCluster(!isPhoneDevice, ecoOverlay, ecosystem)
                        if (!isPhoneDevice) {
                            TvInWindowFilterAndIdleDimOverlay(
                                eyeCareArgbFlow = if (eyeCareReady) ecosystem.eyeCare.inWindowOverlayArgb else zeroEyeCareFlow,
                                isIdle = isTvIdle && ecoOverlay == EcosystemOverlay.None && !isPlayingMediaOnTv,
                            )
                        }
                    }
                    }
                }
            }
        }
    }
}

/**
 * Single-pass draw-phase overlay for Android TV:
 * 1. Renders EyeCare warm-tint / extra-dim inside the launcher window (detaches
 *    separate `WindowManager` overlay so SurfaceFlinger uses HWC direct scanout).
 * 2. Renders gentle Pre-Screensaver Smart Idle dim (34% black, 900ms fade-in,
 *    150ms instant wake on D-Pad input, 0 GPU frames once settled).
 */
@androidx.compose.runtime.Stable
private class TvBackdropFocusState {
    var focusedContinue by mutableStateOf<SeerrWallpaperItem?>(null)
    var heroMetaVisible by mutableStateOf(true)
}

@Composable
private fun TvBackdropSlot(
    backdropFocus: TvBackdropFocusState,
    heroBrowse: app.flick.tv.home.HeroWallpaperController,
    bgUrl: String?,
    isPhoneMode: Boolean,
    showHeroMetaForTab: Boolean,
    backdropProgress: () -> Float,
    dimAmount: Float,
    blurAmount: Float,
    parallaxFraction: () -> Float,
    activeNowPlayingArtworkUrl: String? = null,
) {
    val focusedContinue = backdropFocus.focusedContinue
    val activeSeerr = heroBrowse.activeItem
    val dynamicBackdrop = if (de.faserf.wallpaperstyle.MediaWallpaperPolicy.shouldShowMediaBackdropOnHome(isPhoneMode)) {
        focusedContinue ?: activeSeerr
    } else {
        null
    }
    val prefetchUrls = remember(heroBrowse.items, heroBrowse.browse.index) {
        val list = heroBrowse.items
        if (list.size <= 1) emptyList()
        else {
            val idx = heroBrowse.browse.index.coerceIn(0, list.lastIndex)
            listOf(
                list[(idx + 1) % list.size].backdropUrl,
                list[(idx - 1 + list.size) % list.size].backdropUrl,
            ).filter { it.isNotBlank() }.distinct()
        }
    }
    LauncherBackdropHost(
        dynamicBackdrop = dynamicBackdrop,
        staticBgUrl = bgUrl,
        isPhoneMode = isPhoneMode,
        isFocusedContinue = focusedContinue != null && !isPhoneMode,
        showHeroMeta = showHeroMetaForTab && (backdropFocus.heroMetaVisible || heroBrowse.isHeroHighlighted),
        backdropProgress = backdropProgress,
        browseDirection = heroBrowse.browse.direction,
        dimAmount = dimAmount,
        blurAmount = blurAmount,
        parallaxFraction = parallaxFraction,
        prefetchUrls = prefetchUrls,
        suppressHeroMetaOverlay = !isPhoneMode,
        activeNowPlayingArtworkUrl = activeNowPlayingArtworkUrl,
    )
}

@Composable
private fun TvInWindowFilterAndIdleDimOverlay(
    eyeCareArgbFlow: StateFlow<Int>,
    isIdle: Boolean,
) {
    val eyeCareArgb by eyeCareArgbFlow.collectAsStateWithLifecycle()
    val deepDimAlpha by app.flick.tv.platform.LauncherIdleDimmer.currentScrimAlpha.collectAsStateWithLifecycle()
    // Pre-screensaver gentle dim yields cleanly as LauncherIdleDimmer ramps deeper (no double-compounding).
    val targetAlpha = if (isIdle) (0.34f - deepDimAlpha).coerceAtLeast(0f) else 0f
    val idleDimAlpha by androidx.compose.animation.core.animateFloatAsState(
        targetValue = targetAlpha,
        animationSpec = androidx.compose.animation.core.tween(durationMillis = if (isIdle) 1200 else 150),
        label = "tvSmartIdleDim",
    )
    if (eyeCareArgb == 0 && idleDimAlpha <= 0.002f) return
    Box(
        modifier = Modifier
            .fillMaxSize()
            .drawBehind {
                if (eyeCareArgb != 0) {
                    drawRect(Color(eyeCareArgb))
                }
                if (idleDimAlpha > 0.002f) {
                    drawRect(Color.Black.copy(alpha = idleDimAlpha))
                }
            },
    )
}
