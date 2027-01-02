// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.flick.tv.home.LauncherTab
import app.flick.tv.phone.PhoneSmartHomeSheet
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.TuningConfig
import de.faserf.designsystem.components.FaserfOverlayContainer
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import de.faserf.designsystem.tv.TvPipController
import de.faserf.designsystem.tv.TvPipMode
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import kotlinx.coroutines.launch

/**
 * Extracted overlay router keeping `MainActivity.kt` compact and routing all Settings,
 * Core-6 Virtual Apps, Store & Plugins, Updates, Integrations, and Cast pairing prompts
 * with spring container transitions and continuous Predictive Back scrubbing.
 */
@Composable
internal fun FaserfOverlayHost(
    activity: Activity,
    ecoOverlay: EcosystemOverlay,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    tuning: TuningConfig,
    djHandler: app.flick.tv.home.HermesDjHandler,
    openAndroid: (Intent) -> Unit,
    onSelectTab: (LauncherTab) -> Unit,
    onResetDefaultLayout: () -> Unit,
    onTriggerBackup: () -> Unit,
    onTriggerRestore: () -> Unit,
    onMessage: (String) -> Unit,
    updateController: app.flick.tv.updates.UpdateController? = null,
    onOpenUpdatesFromSheet: (() -> Unit)? = null,
    pendingMusicAiMood: String = "",
    onMusicAiMoodConsumed: () -> Unit = {},
    allApps: List<app.flick.tv.apps.AppEntry> = emptyList(),
    previewChannels: List<app.flick.tv.apps.PreviewChannel> = emptyList(),
    wallpaperSettings: app.flick.tv.wallpaper.WallpaperSettings = app.flick.tv.wallpaper.WallpaperSettings(),
    currentWallpaperUri: String? = null,
    onSaveWallpaperSettings: (app.flick.tv.wallpaper.WallpaperSettings, app.flick.tv.wallpaper.WallpaperSettings) -> Unit = { _, _ -> },
    onNextWallpaper: () -> Unit = {},
    onChooseWallpaperPhotos: () -> Unit = {},
    onChooseWallpaperFolder: () -> Unit = {},
    isPeekUnderlay: Boolean = false,
    onDismissLocalOverlay: (() -> Boolean)? = null,
    onOpenLocalOverlay: ((EcosystemOverlay) -> Unit)? = null,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cinemaSettings by ecosystem.cinemaSettingsStore.settings.collectAsStateWithLifecycle()
    val updateState by (updateController?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(app.flick.tv.updates.UpdateState()) }).collectAsStateWithLifecycle()
    val castBoundPort by ecosystem.castBoundPort.collectAsStateWithLifecycle()
    val pairedCastPeers by ecosystem.pairedCastPeers.collectAsStateWithLifecycle()
    val pendingPairing by ecosystem.pendingCastPairing.collectAsStateWithLifecycle()
    val isTv = BuildConfig.TV_ONLY || !DeviceModeHelper.isPhoneMode(context, ecoCfg.formFactorOverride)
    val glassTier = LocalFaserfGlassTier.current
    val tvTier = rememberTvGraphicsCapabilityTier()
    val tvPipMode = remember(context) { TvPipController.detectMode(context) }

    val dismissOverlay: () -> Unit = {
        if (onDismissLocalOverlay?.invoke() == true) {
            // Popped in-place modal overlay inside VirtualAppHostActivity
        } else {
            val standalone = ecosystem.launchedStandalone || activity is VirtualAppHostActivity
            ecosystem.closeOverlay()
            if (standalone && ecosystem.overlay.value == EcosystemOverlay.None) activity.finish()
        }
    }
    val openChildOverlay: (EcosystemOverlay, Boolean) -> Unit = { next, push ->
        if (onOpenLocalOverlay != null) onOpenLocalOverlay(next) else ecosystem.openOverlay(next, pushToBackStack = push)
    }
    val openDocsUrl: (String) -> Unit = { url ->
        if (url.startsWith("faserf-app://", ignoreCase = true)) {
            EcosystemDeepLinkRouter.dispatch(context, Uri.parse(url), ecosystem, standalone = false)
        } else {
            runCatching {
                activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }.onFailure { FaserfLogger.w("OverlayHost", "Failed opening docs URL $url", it) }
        }
    }

    val renderSettingsHost: @Composable (String?, String?) -> Unit = { initialSectionId, initialEntryId ->
        FaserfSettingsOverlayRoute(
            ecosystem = ecosystem,
            tuning = tuning,
            cinemaSettings = cinemaSettings,
            updateState = updateState,
            castBoundPort = castBoundPort,
            pairedCastPeers = pairedCastPeers,
            openAndroid = openAndroid,
            onSelectTab = onSelectTab,
            onResetDefaultLayout = onResetDefaultLayout,
            onTriggerBackup = onTriggerBackup,
            onTriggerRestore = onTriggerRestore,
            openDocsUrl = openDocsUrl,
            onMessage = onMessage,
            dismissOverlay = dismissOverlay,
            initialSectionId = initialSectionId,
            initialEntryId = initialEntryId,
            onOpenLocalOverlay = onOpenLocalOverlay,
        )
    }

    val showFloatingMiniPlayer = activity !is VirtualAppHostActivity &&
        ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubMiniPlayerEnabled &&
        ecoOverlay.showsFloatingMiniPlayer
    androidx.compose.runtime.CompositionLocalProvider(
        LocalFaserfTvGraphicsTier provides tvTier,
        de.faserf.designsystem.shell.LocalFaserfAutoHideBottomBarEnabled provides ecoCfg.autoHideBottomBarEnabled,
        de.faserf.designsystem.components.LocalBottomBarInsetDp provides if (showFloatingMiniPlayer) (if (isTv) 116.dp else 104.dp) else 0.dp,
    ) {
    ProvideFaserfTvPivotScroll(anchorFraction = 0.35f) {
    FaserfOverlayContainer(
        applySafeInsets = !isTv,
        applyImePadding = true,
    ) {
        val overlayOnBg = androidx.compose.material3.MaterialTheme.colorScheme.onBackground
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.material3.LocalContentColor provides overlayOnBg,
            androidx.tv.material3.LocalContentColor provides overlayOnBg,
            app.flick.tv.ui.components.LocalLauncherSoundSurface provides app.flick.tv.ui.components.LauncherSoundscapeHost.surfaceForOverlay(ecoOverlay),
        ) {
        androidx.compose.foundation.layout.Box(
            modifier = androidx.compose.ui.Modifier.fillMaxSize().then(
                if (!isTv) androidx.compose.ui.Modifier.consumeWindowInsets(WindowInsets.safeDrawing) else androidx.compose.ui.Modifier,
            ),
        ) {
        AnimatedContent(
            targetState = ecoOverlay,
            transitionSpec = {
                if (initialState == EcosystemOverlay.None || targetState == EcosystemOverlay.None) {
                    androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
                } else {
                    (fadeIn(androidx.compose.animation.core.tween(220, easing = FaserfMotion.EaseEmphasized)) + scaleIn(FaserfMotion.spatialStandard(), initialScale = 0.96f)) togetherWith
                        fadeOut(androidx.compose.animation.core.tween(160))
                }
            },
            label = "faserf_overlay_route_transition",
        ) { target ->
            when (target) {
                EcosystemOverlay.LauncherThreeWay -> {
                    if (!isTv && !BuildConfig.TV_ONLY) {
                        val haSnap by ecosystem.haLiveRepo.state.collectAsStateWithLifecycle()
                        PhoneSmartHomeSheet(
                            cfg = ecoCfg,
                            entities = haSnap.entities,
                            onToggleEntity = { entity -> scope.launch { ecosystem.haLiveRepo.toggle(entity.entityId) } },
                            onOpenFullHa = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                            onOpenHermes = { ecosystem.openOverlay(EcosystemOverlay.HermesAgent) },
                            onOpenMedia = { ecosystem.openOverlay(EcosystemOverlay.Music) },
                            onDismiss = dismissOverlay,
                        )
                    } else {
                        renderSettingsHost(null, null)
                    }
                }
                is EcosystemOverlay.LauncherSettings -> renderSettingsHost(target.initialSectionId, target.initialEntryId)
                is EcosystemOverlay.HomeChannelsManager -> app.flick.tv.home.HomeChannelsManagerOverlay(
                    configStore = ecosystem.configStore,
                    allApps = allApps,
                    previewChannels = previewChannels,
                    initialChannelId = target.initialChannelId,
                    onDismiss = dismissOverlay,
                )
                EcosystemOverlay.WallpaperAndStyle -> {
                    app.flick.tv.style.WallpaperAndStyleScreen(
                        isTv = isTv,
                        configStore = ecosystem.configStore,
                        wallpaperSettings = wallpaperSettings,
                        currentWallpaperUri = currentWallpaperUri,
                        onSaveWallpaperSettings = onSaveWallpaperSettings,
                        onNextWallpaper = onNextWallpaper,
                        onChoosePhotos = onChooseWallpaperPhotos,
                        onChooseFolder = onChooseWallpaperFolder,
                        onOpenHomeSettings = {
                            openChildOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = de.faserf.settingsui.SettingsSchema.SECTION_LAUNCHER), true)
                        },
                        onMessage = onMessage,
                        onBack = dismissOverlay,
                    )
                }
                is EcosystemOverlay.Media, is EcosystemOverlay.Cinema, EcosystemOverlay.MediaHub -> {
                    val initTab = when (target) {
                        is EcosystemOverlay.Media -> target.initialTab
                        is EcosystemOverlay.Cinema -> "cinema"
                        else -> "discover"
                    }
                    val itemId = (target as? EcosystemOverlay.Media)?.initialItemId ?: (target as? EcosystemOverlay.Cinema)?.initialItemId
                    val srvId = (target as? EcosystemOverlay.Media)?.serverId ?: (target as? EcosystemOverlay.Cinema)?.serverId
                    app.flick.tv.media.UnifiedMediaVirtualAppScreen(
                        ecosystem = ecosystem, isTv = isTv, initialTab = initTab, initialItemId = itemId,
                        initialServerId = srvId, initialVideoId = (target as? EcosystemOverlay.Media)?.initialVideoId,
                        onBack = dismissOverlay, onOpenSettings = { openChildOverlay(EcosystemOverlay.LauncherSettings(), true) },
                    )
                }
                EcosystemOverlay.Music -> {
                    val openMusicCastPicker: () -> Unit = { val p = app.flick.tv.media.MusicHandoffResumeHelper.exportLocalMusicPayload(ecosystem) ?: de.faserf.cast.handoff.UniversalHandoffPayload(kind = de.faserf.cast.handoff.HandoffContentKind.MUSIC_AUDIO, title = "Music Queue"); ecosystem.universalHandoff.openPicker(p, titleOverride = "Cast Music Queue") }
                    if (isTv || BuildConfig.TV_ONLY) {
                        de.faserf.mediahub.tv.MusicAudioTvScreen(
                            controller = ecosystem.playbackController, onBackHome = dismissOverlay,
                            onOpenQrLogin = { openChildOverlay(EcosystemOverlay.QrSsoLogin, true) },
                            configStore = ecosystem.configStore, initialAiMood = pendingMusicAiMood,
                            onAiMoodConsumed = onMusicAiMoodConsumed, onOpenCastPicker = openMusicCastPicker,
                        )
                    } else {
                        de.faserf.mediahub.phone.MusicPhoneScreen(
                            controller = ecosystem.playbackController, tier = glassTier, configStore = ecosystem.configStore,
                            isTv = isTv, onBack = dismissOverlay, onOpenSettings = { openChildOverlay(EcosystemOverlay.LauncherSettings(), true) },
                            onConfigureSection = { sectionId -> openChildOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = sectionId), true) }, onOpenCastPicker = openMusicCastPicker,
                        )
                    }
                }
                is EcosystemOverlay.Shorts -> {
                    val pauseDecision = remember(target.initialUrlOrId) {
                        de.faserf.hamqtt.dnd.CevlonDndCoordinator.evaluateMindfulPause("shorts")
                    }
                    var passGranted by remember(target.initialUrlOrId) { mutableStateOf(!pauseDecision.shouldPause) }
                    if (!passGranted) {
                        app.flick.tv.dnd.FocusMindfulPauseDialog(
                            targetId = "shorts",
                            targetLabel = "Shorts",
                            pauseSeconds = pauseDecision.pauseSeconds,
                            onDismiss = dismissOverlay,
                            onProceed = { passGranted = true },
                        )
                    } else {
                        de.faserf.shortshub.ui.ShortsVirtualAppScreen(
                            ecosystem.shortsHubController, isTv, target.initialUrlOrId, target.initialProvider, target.initialTab, dismissOverlay,
                            onOpenInMedia = { vid -> openChildOverlay(EcosystemOverlay.Media(initialTab = "video", initialVideoId = vid), true) },
                            onOpenInMusic = { vid, title, url -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(ecosystem, vid, title, url) },
                        )
                    }
                }
                is EcosystemOverlay.Video -> {
                    if (!EcosystemGlueHelpers.isNativeVideoEnabled(ecoCfg)) {
                        LaunchedEffect(target.initialVideoId) { ecosystem.launchExternalYouTube(target.initialVideoId); dismissOverlay() }
                    } else {
                        var showYtWebLogin by remember { mutableStateOf(false) }
                        de.faserf.videohub.ui.NativeVideoHubScreen(
                            controller = ecosystem.videoHubController,
                            configStore = ecosystem.configStore,
                            isTv = isTv,
                            onBack = {
                                if (isTv && tvPipMode == TvPipMode.IN_APP_CORNER_DOCK && !target.initialVideoId.isNullOrBlank()) {
                                    TvRemoteSessionCoordinator.dockVideoPip(
                                        videoId = target.initialVideoId,
                                        title = ecosystem.videoHubController.uiState.value.activePlayingItem?.title.orEmpty().ifBlank { "Video Hub" },
                                        subtitle = "In-App PiP",
                                        isPlaying = ecosystem.videoHubController.uiState.value.nowPlayingSnapshot?.isPlaying ?: true,
                                    )
                                }
                                dismissOverlay()
                            },
                            onOpenSettings = { openChildOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = "section_video_bridge"), true) },
                            onPlayAudioOnly = { vid, title, url -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(ecosystem, vid, title, url) },
                            initialVideoId = target.initialVideoId, initialStartMs = target.startMs,
                            finishOnEnded = target.finishOnEnded,
                            onVideoEnded = if (target.finishOnEnded) dismissOverlay else null,
                            onOpenWebViewSignIn = if (!isTv) ({ showYtWebLogin = true }) else null,
                        )
                        if (showYtWebLogin) {
                            de.faserf.mediahub.accounts.ProviderWebViewLoginDialog(
                                provider = "youtube",
                                onCaptured = { _ -> showYtWebLogin = false; ecosystem.videoHubController.setAuthModalVisible(false); scope.launch { ecosystem.videoHubController.syncYouTubeAuthFromHub() } },
                                onDismiss = { showYtWebLogin = false },
                            )
                        }
                    }
                }
                is EcosystemOverlay.Agents -> AgyControlCenterOverlay(
                    ecosystem = ecosystem,
                    ecoCfg = ecoCfg,
                    isTv = isTv,
                    onBack = dismissOverlay,
                    initialEntryId = target.entryId,
                    initialSessionId = target.sessionId,
                )
                is EcosystemOverlay.StoreAndPlugins -> FaserfStoreAndPluginsOverlayRoute(
                    target = target,
                    ecosystem = ecosystem,
                    ecoCfg = ecoCfg,
                    isTv = isTv,
                    scope = scope,
                    openDocsUrl = openDocsUrl,
                    onMessage = onMessage,
                    dismissOverlay = dismissOverlay,
                )
                EcosystemOverlay.StreamingHub, is EcosystemOverlay.MessagingHub, is EcosystemOverlay.GoogleHome ->
                    PluginOverlayScreenRouter(
                        target = target,
                        ecosystem = ecosystem,
                        ecoCfg = ecoCfg,
                        isTv = isTv,
                        onBack = dismissOverlay,
                        onMessage = onMessage,
                    )
                EcosystemOverlay.HermesAgent,
                is EcosystemOverlay.VirtualApp -> {
                    val normalizedId = (target as? EcosystemOverlay.VirtualApp)?.appId?.lowercase()
                    when (normalizedId) {
                        in setOf("agy", "agy_headless", "coding_fleet", "agents", "antigravity") ->
                            AgyControlCenterOverlay(ecosystem = ecosystem, ecoCfg = ecoCfg, isTv = isTv, onBack = dismissOverlay)
                        "finance", "wealth_finance", "finance_hub" ->
                            app.flick.tv.phone.HaHybridAppScreen(appId = "finance_hub", onClose = dismissOverlay)
                        "monitor", "control_center", "komodo_pwa" ->
                            app.flick.tv.phone.HaHybridAppScreen(appId = "komodo_pwa", onClose = dismissOverlay)
                        "knowledge_memory", "memory", "wikijs_pwa" ->
                            app.flick.tv.phone.HaHybridAppScreen(appId = "wikijs_pwa", onClose = dismissOverlay)
                        else -> {
                            val haPanelSlot: @Composable (String, String) -> Unit = { panelPath, title ->
                                val spec = remember(panelPath, title, ecoCfg.haUrl, ecoCfg.haPublicUrl, ecoCfg.haToken) {
                                    de.faserf.integration.HaPanelAuthBridge(
                                        haBaseUrlProvider = { ecoCfg.haUrl.ifBlank { ecoCfg.haPublicUrl } },
                                        haTokenProvider = { ecoCfg.haToken },
                                    ).buildPanelLaunchSpec(panelPath, title)
                                }
                                if (spec != null) {
                                    de.faserf.integrations.HaAuthenticatedPwaView(
                                        spec = spec,
                                        modifier = androidx.compose.ui.Modifier.fillMaxSize(),
                                        onClose = dismissOverlay,
                                        interceptClose = false,
                                    )
                                }
                            }
                            val externalAppSlot: @Composable (String, String) -> Unit = { appId, _ ->
                                app.flick.tv.phone.HaHybridAppScreen(appId = appId, onClose = dismissOverlay)
                            }
                            de.faserf.hermesjarvis.suite.HermesSuperAppScreen(
                                configStore = ecosystem.configStore,
                                onOpenSettings = { openChildOverlay(EcosystemOverlay.LauncherSettings(), true) },
                                onConfigureSection = { sectionId -> openChildOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = sectionId), true) },
                                initialVirtualAppId = (target as? EcosystemOverlay.VirtualApp)?.appId,
                                isFullFleet = BuildConfig.FULL_FLEET,
                                onOpenCoreSurface = { id -> ecosystem.openSurfaceById(id, standalone = false) },
                                onOpenHaHybridApp = { id -> openChildOverlay(EcosystemOverlay.HaHybridApp(id), true) },
                                haPanelSlot = haPanelSlot,
                                externalAppSlot = externalAppSlot,
                                onExitHost = dismissOverlay,
                                sharedDomainClient = ecosystem.hermesDomainClient,
                            )
                        }
                    }
                }
                EcosystemOverlay.QrSsoLogin -> app.flick.tv.home.QrSsoLoginDialog(
                    configStore = ecosystem.configStore,
                    onAuthenticated = { user -> onMessage("Signed in as $user") },
                    onDismiss = dismissOverlay,
                )
                EcosystemOverlay.SetupWizard -> {
                    val showQrState = remember { mutableStateOf(false) }
                    var restoringBackup by remember { mutableStateOf(false) }
                    val wizardStep by ecosystem.setupWizardStep.collectAsStateWithLifecycle()
                    if (showQrState.value) {
                        app.flick.tv.home.QrSsoLoginDialog(
                            configStore = ecosystem.configStore,
                            onAuthenticated = { user ->
                                onMessage("Signed in as $user")
                                if (wizardStep == app.flick.tv.home.SetupStep.PAIR_HUB) {
                                    ecosystem.setSetupWizardStep(
                                        app.flick.tv.home.resolveNextSetupStep(wizardStep, includeTvModeChoice = isTv),
                                    )
                                }
                                showQrState.value = false
                            },
                            onDismiss = { showQrState.value = false },
                        )
                    } else {
                        app.flick.tv.home.SetupWizardDialog(
                            configStore = ecosystem.configStore,
                            onOpenQrLogin = { showQrState.value = true },
                            onRestoreBackup = {
                                if (!restoringBackup) {
                                    restoringBackup = true
                                    scope.launch {
                                        try {
                                            val res = EcosystemGlueHelpers.downloadAndRestorePhoneBackup(context, ecosystem)
                                            onMessage(res.fold({ it }, { "Restore failed: ${it.message}" }))
                                            if (res.isSuccess) {
                                                ecosystem.configStore.update { it.copy(setupCompleted = true) }
                                                dismissOverlay()
                                            }
                                        } finally {
                                            restoringBackup = false
                                        }
                                    }
                                }
                            },
                            onFinish = dismissOverlay,
                            onSkipSession = {
                                ecosystem.skipSetupForSession()
                                dismissOverlay()
                            },
                            initialStep = wizardStep,
                            onStepChanged = { next -> ecosystem.setSetupWizardStep(next) },
                            tuningStore = ecosystem.tuning,
                        )
                    }
                }
                EcosystemOverlay.TvRemote -> de.faserf.launcherux.TvRemoteScreen(
                    configStore = ecosystem.configStore,
                    onSendRemote = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("remote/command", payload.toString()) },
                    onSendMedia = { payload -> de.faserf.hamqtt.HaMqttBridgeService.publishToPairedTv("media_player/command", payload.toString()) },
                    onBack = dismissOverlay,
                )
                is EcosystemOverlay.PcRemote -> de.faserf.tvremote.pc.WindowsPcRemoteScreen(
                    isTv = isTv,
                    initialHost = target.host,
                    onBack = dismissOverlay,
                )
                is EcosystemOverlay.NexScore -> {
                    val nsController = ecosystem.pluginRuntime.nexScoreController
                    LaunchedEffect(target.initialGameId, target.initialRoomCode) {
                        nsController.refreshPluginGate()
                        nsController.applyPluginOptions()
                        target.initialRoomCode?.takeIf { it.isNotBlank() }?.let { nsController.joinRoom(it) }
                        target.initialGameId?.takeIf { it.isNotBlank() }?.let { nsController.openGame(it) }
                    }
                    de.faserf.nexscoreui.NexScoreScreen(
                        controller = nsController,
                        isTv = isTv,
                        onBack = dismissOverlay,
                        onOpenPluginSettings = { openChildOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "plugins"), true) },
                    )
                }
                is EcosystemOverlay.SwitchCraft -> SwitchCraftPhoneHostScreen(
                    context = context, ecoCfg = ecoCfg, isTv = isTv,
                    initialQuery = target.initialQuery, initialRoute = target.initialRoute,
                    onBack = dismissOverlay, onOpenSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings()) },
                )
                EcosystemOverlay.None -> if (isTv && ecoCfg.setupCompleted && ecoCfg.castOnly.castOnlyMode) {
                    app.flick.tv.cast.TvCastOnlyHostOverlay(
                        config = ecoCfg, isMediaPlaying = false, backdropUrl = currentWallpaperUri,
                        onRequestSettings = { ecosystem.openOverlay(EcosystemOverlay.LauncherSettings(initialSectionId = "sub_spotify_connect")) },
                    )
                }
                else -> FaserfUtilityOverlayRoute(
                    context = context, target = target, ecosystem = ecosystem, ecoCfg = ecoCfg, isTv = isTv,
                    updateController = updateController, updateState = updateState, scope = scope,
                    dismissOverlay = dismissOverlay, openAndroid = openAndroid, openDocsUrl = openDocsUrl, onMessage = onMessage,
                )
            }
        }
        if (!isPeekUnderlay) {
            FaserfOverlayMiniPlayerAndPip(
                isTv = isTv, ecoCfg = ecoCfg, ecoOverlay = ecoOverlay, ecosystem = ecosystem, tvTier = tvTier,
                dockedVideoPip = null, dockedVideoId = null,
                onUpdatePip = { TvRemoteSessionCoordinator.updateDockedPip(it) },
                onDismissPip = { TvRemoteSessionCoordinator.dismissDockedPip() },
                modifier = androidx.compose.ui.Modifier.align(androidx.compose.ui.Alignment.BottomCenter),
            )
        } } } } } }
    if (!isPeekUnderlay) {
        FaserfOverlayChromeDialogs(
            pendingPairing = pendingPairing,
            ecosystem = ecosystem,
            ecoCfg = ecoCfg,
            isTv = isTv,
        )
    }
}
