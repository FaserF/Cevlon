// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.content.ContextCompat
import app.flick.tv.apps.AppEntry
import app.flick.tv.cast.GoogleCastNsdBridge
import app.flick.tv.cast.NsdCastDiscovery
import app.flick.tv.cast.UniversalHandoffCoordinator
import app.flick.tv.homeassistant.HaControl
import app.flick.tv.homeassistant.toHaControl
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.cast.crypto.JsonFileCastPairedPeerStore
import de.faserf.cast.discovery.CastDiscoverySource
import de.faserf.cast.discovery.CastServiceAnnouncement
import de.faserf.cast.model.CastCommand
import de.faserf.cast.protocol.CastProtocol
import de.faserf.cast.transport.CastClientSessionInfo
import de.faserf.cast.transport.CastPairingRequest
import de.faserf.cast.transport.CastReceiverHandler
import de.faserf.cast.transport.CastReceiverServer
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.TuningConfigStore
import de.faserf.mediahub.controller.openDeepLinkPreview
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.ecosystem.hermes.HermesDomainClient
import de.faserf.ecosystem.hermes.HermesHubClient
import de.faserf.ecosystem.hermes.HermesOfflineCache
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.launcherux.RemoteBackupSyncClient
import de.faserf.launcherux.VirtualApps
import de.faserf.mediahub.MediaTabRepository
import de.faserf.pluginstore.AndroidPluginSecretVault
import de.faserf.pluginstore.BundledOfficialPluginsLoader
import de.faserf.pluginstore.PluginStoreController
import de.faserf.videohub.VideoHubController
import de.faserf.virtualapps.VirtualAppRegistry
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Thin glue host isolating all Smart Home Launcher multi-module extensions from upstream `:app`.
 * Hosts centralized `CastReceiverServer` + `NsdCastDiscovery` alongside `TvCompanionServer`.
 */
class FaserfEcosystemHost(internal val context: Context) {
    val configStore = EcosystemConfigStore.get(context)
    val tuning = TuningConfigStore(context)
    val backupSync = RemoteBackupSyncClient(configStore)
    val haLiveRepo: HaLiveStateRepository by lazy {
        HaLiveStateRepository(
            cacheFile = File(context.applicationContext.filesDir, "ha_live_cache_v1.json"),
            context = context.applicationContext,
        )
    }
    private val _isMediaTabRepoInitialized = MutableStateFlow(false)
    val isMediaTabRepoInitialized: StateFlow<Boolean> = _isMediaTabRepoInitialized.asStateFlow()
    val mediaTabRepo: MediaTabRepository by lazy { _isMediaTabRepoInitialized.value = true; MediaTabRepository(context.applicationContext, configStore) }
    val hermesDomainClient: HermesDomainClient by lazy {
        HermesDomainClient(
            hub = HermesHubClient({ configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl } }, { configStore.current.hermesToken }),
            cache = HermesOfflineCache(File(context.applicationContext.filesDir, "hermes_domain_cache.json")),
        )
    }
    val prewarmer: LauncherPrewarmer by lazy { LauncherPrewarmer(this, context.applicationContext) }
    val cinemaSettingsStore: CinemaSettingsStore by lazy { CinemaSettingsStore(context.applicationContext) }
    val cinemaVaultManager: CinemaVaultManager by lazy { CinemaVaultManager(context.applicationContext) }
    val cinemaOfflineStore: CinemaOfflineStore by lazy { CinemaOfflineStore(context.applicationContext) }
    val cinemaCoordinator: CinemaSessionCoordinator by lazy {
        CinemaSessionCoordinator(context.applicationContext, cinemaVaultManager, cinemaSettingsStore, castPeerRegistry = castDiscovery.registry, pairedStore = castPeerStore)
    }
    val unifiedContinueRepo: de.faserf.cinema.state.UnifiedContinueRepository by lazy {
        de.faserf.cinema.state.UnifiedContinueRepository(context.applicationContext, cinemaCoordinator)
    }
    private val _isVideoHubInitialized = MutableStateFlow(false)
    val isVideoHubInitialized: StateFlow<Boolean> = _isVideoHubInitialized.asStateFlow()
    val videoHubController: VideoHubController by lazy {
        _isVideoHubInitialized.value = true
        VideoHubController(gateway = de.faserf.videohub.NativeVideoHubGateway(context.applicationContext, configStore, ComponentName(context.applicationContext, LauncherNotificationListenerService::class.java), { configStore.current.mediaHubUrl }, { configStore.current.mediaHubToken }), initialPreferredBackend = configStore.current.videoBackendPreference)
    }
    private val _isShortsInitialized = MutableStateFlow(false)
    val isShortsInitialized: StateFlow<Boolean> = _isShortsInitialized.asStateFlow()
    private val shortsInitializedFlag: Boolean get() = _isShortsInitialized.value
    val shortsHubController: de.faserf.shortshub.ShortsHubController by lazy {
        _isShortsInitialized.value = true
        val appCtx = context.applicationContext
        val vault = de.faserf.videoengine.auth.VideoAuthVault(de.faserf.videoengine.auth.SharedPrefsVideoKeyValueStore.createEncrypted(appCtx, "faserf_video_oauth_vault"))
        val library = de.faserf.videoengine.auth.LocalVideoLibraryStore(de.faserf.videoengine.auth.SharedPrefsVideoKeyValueStore.createEncrypted(appCtx, "faserf_video_library"))
        val innerTube = de.faserf.shortshub.createShortsInnerTubeClient(appCtx, { vault.currentSession()?.accessToken.orEmpty() }, { configStore.current.mediaHubUrl }, { configStore.current.mediaHubToken })
        de.faserf.shortshub.ShortsHubController(
            storageDir = File(appCtx.filesDir, "shorts_hub"),
            innerTube = innerTube,
            sessionVault = de.faserf.shortshub.providers.EncryptedProviderSessionVault(appCtx),
            hasYouTubeVaultAuth = { vault.currentSession()?.accessToken?.isNotBlank() == true },
            localVideoLibrary = library,
            hermesUrlProvider = { configStore.current.hermesHubUrl.ifBlank { configStore.current.hermesUrl } },
            hermesTokenProvider = { configStore.current.hermesToken },
            mediaHubUrlProvider = { configStore.current.mediaHubUrl },
            mediaHubTokenProvider = { configStore.current.mediaHubToken },
        )
    }

    internal val ioScope = CoroutineScope(SupervisorJob() + app.flick.tv.platform.TvBackgroundDispatcher.dispatcher)

    init {
        de.faserf.cinema.state.CinemaTrailerRouter.nativeTrailerLauncher = { videoId ->
            openVideoOrBridge(videoId, finishOnEnded = true, nativeOnly = true)
        }
        ioScope.launch {
            configStore.state.map { c ->
                listOf(c.virtualAndroidEnabled, c.virtualAndroidNotificationsEnabled, c.virtualAndroidUrl, c.virtualAndroidApiToken, c.virtualAndroidNotificationAllowlist, c.virtualAndroidPollIntervalSeconds)
            }.distinctUntilChanged().collect { de.faserf.integrations.virtualandroid.VirtualAndroidNotificationBridge.syncFromConfig(context.applicationContext, configStore) }
        }
        ioScope.launch { tuning.state.collect { t -> haLiveRepo.setExclusionConfig(app.flick.tv.home.HaEntityFilter.parseCsv(t.haHiddenEntities) + app.flick.tv.home.HaEntityFilter.parseCsv(t.haExcludedPatterns), includeHidden = t.haShowHidden) } }
        runCatching { app.flick.tv.cast.AndroidExternalCastHost.attachToHost(this, ioScope) }
    }
    val googleCastBridge: GoogleCastNsdBridge by lazy { GoogleCastNsdBridge(context.applicationContext) }
    val meshWsClient: de.faserf.hamqtt.HaRemoteSettingsWsClient by lazy {
        EcosystemDeviceMeshFactory.createMeshWsClient(context, configStore, tuning)
    }
    val deviceMeshBridge: app.flick.tv.cast.AndroidDeviceMeshBridge by lazy {
        EcosystemDeviceMeshFactory.createDeviceMeshBridge(
            context, configStore, playbackController, meshWsClient, universalHandoff,
        )
    }
    private val _isUniversalHandoffInitialized = MutableStateFlow(false)
    val isUniversalHandoffInitialized: StateFlow<Boolean> = _isUniversalHandoffInitialized.asStateFlow()
    val universalHandoff: UniversalHandoffCoordinator by lazy {
        _isUniversalHandoffInitialized.value = true
        UniversalHandoffCoordinator(
            context = context.applicationContext, configStore = configStore,
            faserfDiscovery = castDiscovery, googleCastBridge = googleCastBridge,
            haLiveRepo = haLiveRepo, peerStore = castPeerStore,
            onPauseLocalMedia = { if (playbackController.uiState.value.isPlaying) playbackController.togglePlayPause() },
        ).also { coord ->
            de.faserf.common.handoff.UniversalHandoffBridgeHost.instance = coord
            coord.onIncomingMediaHandoff = { p -> app.flick.tv.media.MusicHandoffResumeHelper.handleIncoming(this, p) }
            coord.exportLocalMediaPayload = { app.flick.tv.media.MusicHandoffResumeHelper.exportLocalMusicPayload(this) }
        }
    }
    val agyController: de.faserf.antigravity.AgyFeatureController by lazy {
        de.faserf.antigravity.AgyFeatureController(
            context = context.applicationContext,
            configProvider = { configStore.current },
            onPersistModes = { mode, relay ->
                configStore.update { cur -> cur.copy(agyDefaultMode = mode, agyRelayFallback = relay) }
            },
        )
    }
    internal val pluginRuntime: PluginRuntimeBinder by lazy {
        PluginRuntimeBinder(context = context.applicationContext, ecosystem = this)
    }

    private val bundledPluginsBootstrapped = java.util.concurrent.atomic.AtomicBoolean(false)

    @Volatile
    private var playbackInitializedFlag = false
    private val _isPlaybackInitialized = MutableStateFlow(false)
    val isPlaybackInitialized: StateFlow<Boolean> = _isPlaybackInitialized.asStateFlow()

    val playbackController: de.faserf.mediahub.controller.FaserfPlaybackController by lazy {
        playbackInitializedFlag = true; _isPlaybackInitialized.value = true
        val jfProvider = { cinemaVaultManager.activeServer ?: de.faserf.mediahub.controller.JellyfinMusicRepository.configFromRuntime(configStore.current) }
        de.faserf.mediahub.controller.FaserfPlaybackController.getOrCreate(context, configStore, serverConfigProvider = jfProvider, castDiscovery = castDiscovery, castPairedPeerStore = castPeerStore)
    }

    private val _isEyeCareInitialized = MutableStateFlow(false)
    val isEyeCareInitialized: StateFlow<Boolean> = _isEyeCareInitialized.asStateFlow()
    private val _launcherActivityForeground = MutableStateFlow(false)
    val launcherActivityForeground: StateFlow<Boolean> = _launcherActivityForeground.asStateFlow()
    val isLauncherActivityForeground: Boolean get() = _launcherActivityForeground.value
    fun setLauncherActivityForeground(foreground: Boolean) { _launcherActivityForeground.value = foreground; if (_isEyeCareInitialized.value) runCatching { eyeCare.setLauncherForeground(foreground) } }
    val eyeCare: app.flick.tv.eyecare.EyeCareEcosystemCoordinator by lazy {
        _isEyeCareInitialized.value = true
        app.flick.tv.eyecare.EyeCareEcosystemCoordinator(context = context.applicationContext, ecosystem = this)
    }

    val pluginStoreController: PluginStoreController by lazy {
        val plat = if (BuildConfig.TV_ONLY || de.faserf.common.DeviceModeHelper.isTvHardware(context)) de.faserf.plugin.PluginPlatform.ANDROID_TV else de.faserf.plugin.PluginPlatform.ANDROID_PHONE
        PluginStoreController(
            ecosystemConfigStore = configStore,
            storageDir = File(context.applicationContext.filesDir, "plugins_config"),
            secretVault = AndroidPluginSecretVault(context.applicationContext),
            autoSyncScope = ioScope,
            onPluginsSyncChanged = { devId, reason -> de.faserf.hamqtt.PluginRelayRouter.notifyPluginsSyncChanged(devId, reason) },
            currentPlatform = plat,
        )
    }

    fun isPluginActive(slug: String): Boolean = pluginRuntime.isPluginActive(slug)
    fun isPluginActiveFast(slug: String): Boolean =
        if (bundledPluginsBootstrapped.get()) pluginRuntime.isPluginActive(slug)
        else EcosystemGlueHelpers.isPluginActiveByConfig(slug, configStore.current, tuning.current.ambilightEnabled)

    /** Schedules bundled YAML plugin manifest loading on [Dispatchers.IO] without blocking the main thread. */
    fun bootstrapBundledPlugins() {
        if (!bundledPluginsBootstrapped.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        ioScope.launch {
            runCatching {
                BundledOfficialPluginsLoader.loadFromAssets(appContext.assets)?.let { pluginStoreController.bootstrapCatalog(it) }
                pluginRuntime.onCatalogBootstrapped()
            }.onFailure { err ->
                bundledPluginsBootstrapped.set(false)
                if (err is CancellationException) throw err
                FaserfLogger.w("EcosystemHost", "Failed loading bundled plugins: ${err.message}", err)
            }
        }
    }

    val castPeerStore: JsonFileCastPairedPeerStore by lazy { JsonFileCastPairedPeerStore(File(context.applicationContext.filesDir, "cast_paired_peers.json")) }
    val castDiscovery: NsdCastDiscovery by lazy { NsdCastDiscovery(context.applicationContext) }
    private val castHost: app.flick.tv.cast.EcosystemCastHost by lazy {
        app.flick.tv.cast.EcosystemCastHost(context, this, configStore, castPeerStore, castDiscovery, googleCastBridge)
    }
    val pairedCastPeers: StateFlow<List<CastPairedPeer>> get() = castHost.pairedCastPeers
    val castBoundPort: StateFlow<Int> get() = castHost.castBoundPort
    val pendingCastPairing: StateFlow<CastPairingRequest?> get() = castHost.pendingCastPairing

    @Volatile
    var ambilight: app.flick.tv.ambilight.AmbilightController? = null

    fun ensureAmbilight(): app.flick.tv.ambilight.AmbilightController =
        ambilight ?: synchronized(this) {
            ambilight ?: app.flick.tv.ambilight.AmbilightController(
                context = context.applicationContext,
                ecosystemStore = configStore,
                tuningStore = tuning, isLauncherForeground = { isLauncherActivityForeground }, activeEyeCareOverlayArgb = { if (_isEyeCareInitialized.value) eyeCare.activeSoftwareOverlayArgb else 0 },
            ).also { ambilight = it }
        }

    @Volatile
    var launchedStandalone: Boolean = false
        private set

    fun ambilightStatus(): JSONObject = ambilight?.status()
        ?: JSONObject().put("ok", true).put("running", false).put("mode", "uninitialized")

    fun triggerAmbilightCalibrate(): JSONObject {
        val ctrl = ensureAmbilight()
        ctrl.startCalibration()
        return JSONObject().put("ok", true).put("action", "calibrate_started")
    }

    fun triggerAmbilightRestore(): JSONObject {
        val ctrl = ambilight ?: return JSONObject().put("ok", false).put("error", "Ambilight not initialized")
        ctrl.restoreAndPause()
        return JSONObject().put("ok", true).put("action", "restore_queued")
    }

    private val _overlay = MutableStateFlow<EcosystemOverlay>(EcosystemOverlay.None)
    val overlay: StateFlow<EcosystemOverlay> = _overlay.asStateFlow()
    private val _previousOverlay = MutableStateFlow<EcosystemOverlay>(EcosystemOverlay.None)
    val previousOverlay: StateFlow<EcosystemOverlay> = _previousOverlay.asStateFlow()
    private val _setupSessionSkipped = MutableStateFlow(false)
    val setupSessionSkipped: StateFlow<Boolean> = _setupSessionSkipped.asStateFlow()
    private val _setupWizardStep = MutableStateFlow(app.flick.tv.home.SetupStep.WELCOME)
    val setupWizardStep: StateFlow<app.flick.tv.home.SetupStep> = _setupWizardStep.asStateFlow()
    private val _requestedTab = MutableStateFlow<app.flick.tv.home.LauncherTab?>(null)
    val requestedTab: StateFlow<app.flick.tv.home.LauncherTab?> = _requestedTab.asStateFlow()
    fun requestTab(tab: app.flick.tv.home.LauncherTab) { _requestedTab.value = tab; app.flick.tv.control.ControlTelemetryTracker.record("tab", tab.name) }
    fun clearRequestedTab() { _requestedTab.value = null }

    fun setSetupWizardStep(step: app.flick.tv.home.SetupStep) {
        _setupWizardStep.value = step
    }

    fun openSetupWizard(step: app.flick.tv.home.SetupStep = app.flick.tv.home.SetupStep.WELCOME) {
        _setupSessionSkipped.value = false
        _setupWizardStep.value = step
        openOverlay(EcosystemOverlay.SetupWizard)
    }

    /** Closes Initial Setup for the current session only; it will reappear on the next cold start. */
    fun skipSetupForSession() {
        _setupSessionSkipped.value = true
    }

    fun clearSetupSessionSkip() {
        _setupSessionSkipped.value = false
    }

    @Volatile private var bridgeStarted = false
    @Volatile private var meshStarted = false
    @Volatile private var lastContinueReturnRefreshMs = 0L

    fun startBridge() {
        FaserfLogger.minLevel = FaserfLogger.Level.INFO
        configStore.current.let { c -> c.hermesHubUrl.ifBlank { c.mediaHubUrl }.trim().takeIf { it.isNotBlank() }?.let { u -> FaserfLogger.configureCentralSink(u, c.hermesToken.ifBlank { c.mediaHubToken }.trim(), appVersion = BuildConfig.VERSION_NAME) } }
        runCatching { app.flick.tv.audio.OnnxAudioSeparationBinding.register() }
        de.faserf.common.handoff.UniversalHandoffBridgeHost.instance = universalHandoff
        de.faserf.hamqtt.RemoteSettingsSyncBridge.phonePrefsExporter = { app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).exportSyncJson() }
        de.faserf.hamqtt.RemoteSettingsSyncBridge.phonePrefsApplier = { patch -> app.flick.tv.phone.PhoneLauncherPrefsStore.get(context).applySyncPatch(patch) }
        de.faserf.hamqtt.FleetUpdateOrchestrator.globalJellyfinServersProvider = {
            cinemaVaultManager.vault.value.servers
                .filter { it.kind == de.faserf.cinemaproto.vault.MediaServerKind.JELLYFIN && it.isAuthenticated && it.primaryBaseUrl.isNotBlank() && !it.token.isNullOrBlank() }
                .map { de.faserf.updater.JellyfinServerEndpoint(it.id, it.name.ifBlank { "Jellyfin" }, it.primaryBaseUrl, it.token.orEmpty()) }
        }
        if (!bridgeStarted || !HaMqttBridgeService.isRunning()) {
            bridgeStarted = true
            FaserfLogger.i("EcosystemHost", "Starting HA MQTT bridge & centralized Cast receiver")
            runCatching { HaMqttBridgeService.start(context) }.onFailure { bridgeStarted = false; FaserfLogger.w("EcosystemHost", "Bridge start skipped: ${it.message}", it) }
            runCatching { de.faserf.hamqtt.AutomationRuntimeBridge.ensureInitialized(context) }.onFailure { FaserfLogger.w("EcosystemHost", "Automation bridge init skipped: ${it.message}", it) }
            val cfg = configStore.current
            if (cfg.streamingHubEnabled || cfg.messagingHubEnabled || cfg.appStoreEnabled || cfg.googleHomeEnabled) {
                ioScope.launch { app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 3_500L); runCatching { pluginRuntime.startSyncAndMonitors() } }
            }
        }
        startCastReceiver()
        runCatching { app.flick.tv.cast.HandoffLiveActivityPublisher.ensureStarted(context.applicationContext, this, ioScope) }
        runCatching { app.flick.tv.cast.CevlonMediaRoute2Binder.bind(this, ioScope) }
        if (!meshStarted) { meshStarted = true; EcosystemDeviceMeshFactory.bindAndStart(context, configStore, meshWsClient, deviceMeshBridge) }
    }

    private val virtualAppForegroundCount = java.util.concurrent.atomic.AtomicInteger(0)
    fun onVirtualAppForegroundChanged(foreground: Boolean) { virtualAppForegroundCount.updateAndGet { cur -> (cur + if (foreground) 1 else -1).coerceAtLeast(0) } }
    fun ensureBridgeRunning() { if (!HaMqttBridgeService.isRunning() && HaMqttBridgeService.shouldRunOnDevice(context)) runCatching { HaMqttBridgeService.start(context) }.onFailure { FaserfLogger.w("EcosystemHost", "Bridge retry skipped: ${it.message}", it) } }
    fun pauseLanDiscovery() { if (virtualAppForegroundCount.get() == 0 && castHost.isRunning) runCatching { castDiscovery.stop() } }
    fun resumeLanDiscovery() { runCatching { castDiscovery.start() }; runCatching { universalHandoff.startDiscovery() } }; fun startCastReceiver() { if (!castHost.isRunning && isPluginActive("cast-handoff")) castHost.start(); runCatching { castDiscovery.start() }; runCatching { universalHandoff.startDiscovery() } }

    /** Always refreshes Continue Watching on Home return (debounced 20s and deferred past Frame 1). */
    fun refreshContinueWatchingOnReturn() {
        val nowMs = System.currentTimeMillis()
        if (lastContinueReturnRefreshMs > 0L && (nowMs - lastContinueReturnRefreshMs) in 0L until 20_000L) return
        lastContinueReturnRefreshMs = nowMs
        ioScope.launch(app.flick.tv.platform.TvBackgroundDispatcher.dispatcher) {
            kotlinx.coroutines.delay(700L); app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(context, 1_200L)
            runCatching { unifiedContinueRepo.refresh() }.onFailure { FaserfLogger.d("EcosystemHost", "Continue refresh skipped: ${it.message}") }
        }
    }

    /** Converts live HA entities into [HaControl] items for phone Universal Search. */
    fun liveHaControls(): List<HaControl> = haLiveRepo.state.value.entities.map { it.toHaControl() }

    /** Interactive physical HA devices only (excludes automations, scenes, scripts, sensors, hidden & excluded). */
    fun liveHaDeviceEntities(): List<de.faserf.ecosystem.ha.HaLiveEntity> {
        val t = tuning.current
        val excluded = app.flick.tv.home.HaEntityFilter.parseCsv(t.haHiddenEntities) +
            app.flick.tv.home.HaEntityFilter.parseCsv(t.haExcludedPatterns)
        return haLiveRepo.state.value.entities.filter { entity ->
            entity.domain in de.faserf.ecosystem.ha.HaLiveStateRepository.INTERACTIVE_DEVICE_DOMAINS &&
                !entity.restored &&
                entity.disabledBy.isBlank() &&
                (t.haShowHidden || (entity.hiddenBy.isBlank() && !app.flick.tv.home.HaEntityFilter.matchesAnyPattern(entity.entityId, excluded)))
        }
    }

    fun answerCastPairing(accepted: Boolean) = castHost.answerPairing(accepted)
    fun unpairCastPeer(peerId: String) = castHost.unpairPeer(peerId)
    private val overlayBackStack = ArrayDeque<EcosystemOverlay>()

    fun openOverlay(target: EcosystemOverlay, standalone: Boolean = launchedStandalone, pushToBackStack: Boolean = false) {
        val isTv = BuildConfig.TV_ONLY || !de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride)
        if (tryRedirectTvFusedOverlay(target, isTv, standalone, pushToBackStack, { overlayBackStack.clear(); _previousOverlay.value = EcosystemOverlay.None; _overlay.value = EcosystemOverlay.None }, ::requestTab) { universalHandoff.reportActiveContext(it, it) }) return
        if (de.faserf.virtualapps.VirtualAppTaskLauncher.shouldLaunchStandaloneTask(isTv, configStore.current.tvStandaloneVirtualAppsEnabled, standalone)) {
            val spec = VirtualAppOverlayCodec.toLaunchSpec(target)
            if (spec != null && VirtualAppHostActivity.launch(context, spec.surfaceId, spec.sectionId, extras = spec.extras.takeIf { it.isNotEmpty() }?.let { spec.toBundle() })) {
                universalHandoff.reportActiveContext(target::class.simpleName.orEmpty(), target::class.simpleName.orEmpty())
                return
            }
        }
        val current = _overlay.value
        if (pushToBackStack && current != EcosystemOverlay.None && current != target) {
            if (overlayBackStack.size >= 8) overlayBackStack.removeFirst()
            overlayBackStack.addLast(current)
        } else if (!pushToBackStack && target == EcosystemOverlay.None) {
            overlayBackStack.clear()
        }
        launchedStandalone = standalone
        _previousOverlay.value = overlayBackStack.lastOrNull() ?: EcosystemOverlay.None
        _overlay.value = target
        app.flick.tv.control.ControlTelemetryTracker.record("overlay_open", target::class.simpleName.orEmpty())
        universalHandoff.reportActiveContext(target::class.simpleName.orEmpty(), target::class.simpleName.orEmpty())
    }

    fun closeOverlay() {
        if (shortsInitializedFlag) shortsHubController.pauseActivePlayback()
        val next = overlayBackStack.removeLastOrNull() ?: EcosystemOverlay.None
        _overlay.value = next; _previousOverlay.value = overlayBackStack.lastOrNull() ?: EcosystemOverlay.None
        app.flick.tv.control.ControlTelemetryTracker.record("overlay_close", next::class.simpleName.orEmpty())
    }

    fun openMusicWithPayload(trackIdOrQuery: String, standalone: Boolean = launchedStandalone) {
        val clean = trackIdOrQuery.trim()
        if (clean.isNotBlank()) {
            playbackController.connect()
            if (clean == "action:recognize") {
                playbackController.searchCatalog(clean)
            } else if (de.faserf.mediahub.deeplink.MusicDeepLinkParser.isSupportedMusicUrl(clean)) {
                // Always show resolved preview sheet without auto-starting audio (A2)
                playbackController.openDeepLinkPreview(clean)
            } else {
                playbackController.searchCatalog(clean)
            }
        }
        openOverlay(EcosystemOverlay.Music, standalone)
    }

    suspend fun syncCinemaVault() = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            de.faserf.common.UnifiedMediaCredentials.syncFromMediaHub(configStore)
            cinemaVaultManager.syncFromEcosystemConfig()
            cinemaVaultManager.ensureAllUserIdsResolved()
            unifiedContinueRepo.refresh()
        }.onFailure { FaserfLogger.w("EcosystemHost", "Cinema vault sync failed: ${it.message}", it) }
    }
    fun onForegroundChanged(active: Boolean) {
        app.flick.tv.media.InternalMediaCommandRegistrar.ensureRegistered(this)
        prewarmer.onForegroundChanged(active)
        if (active) {
            haLiveRepo.resume()
            if (playbackInitializedFlag) playbackController.resumeSocket()
            runCatching { universalHandoff.startDiscovery() }
            if (castHost.isRunning) {
                runCatching { castDiscovery.start() }
                if (configStore.current.castOnly.spotifyConnectEnabled) {
                    runCatching { de.faserf.mediahub.cast.SpotifyConnectReceiverManager.get(context) { configStore.current.deviceName }.start() }
                }
            }
        } else {
            haLiveRepo.pause()
            if (shortsInitializedFlag) shortsHubController.pauseActivePlayback()
            if (playbackInitializedFlag) playbackController.pauseSocket()
            runCatching { castDiscovery.stop() }
            if (configStore.current.agyPluginEnabled) runCatching { agyController.wsClient.close() }
        }
    }

    fun openVideoOrBridge(urlOrId: String? = null, finishOnEnded: Boolean = false, nativeOnly: Boolean = false): Boolean {
        if (EcosystemGlueHelpers.isNativeVideoEnabled(configStore.current)) {
            openOverlay(EcosystemOverlay.Video(initialVideoId = urlOrId?.takeIf { it.isNotBlank() }, finishOnEnded = finishOnEnded), standalone = false)
            return true
        }
        return if (nativeOnly) false else launchExternalYouTube(urlOrId)
    }

    fun launchExternalYouTube(urlOrId: String? = null): Boolean = EcosystemGlueHelpers.launchExternalYouTube(context, configStore.current.videoBackendPreference, urlOrId)

    fun openSurfaceById(rawId: String, standalone: Boolean = false): Boolean {
        val id = rawId.trim().lowercase()
        if (id == VirtualAppRegistry.CORE_VIDEO || id == "video" || id == "youtube") return openVideoOrBridge()
        val target = when (id) {
            "app_store", "app-store", "appstore" -> EcosystemOverlay.StoreAndPlugins(initialTab = "apps")
            "streaming_hub", "streaming-hub", "streaming" -> EcosystemOverlay.Media(initialTab = "streaming")
            "messaging-hub" -> EcosystemOverlay.MessagingHub()
            "google-home" -> EcosystemOverlay.GoogleHome()
            "dbf" -> EcosystemOverlay.DbfDepartures
            "team_agora", "agora" -> EcosystemOverlay.Agents()
            "integrations" -> EcosystemOverlay.IntegrationsHub
            else -> VirtualAppOverlayCodec.overlayForSurface(id, null, emptyMap()).let { mapped ->
                if (mapped is EcosystemOverlay.VirtualApp) EcosystemOverlay.VirtualApp(VirtualAppRegistry.findById(id)?.id ?: return false) else mapped
            }
        }
        openOverlay(target, standalone)
        return true
    }

    fun handleIncomingIntent(intent: Intent?): Boolean =
        EcosystemDeviceMeshFactory.handleIncomingIntent(context, intent, this, ::openOverlay, ::openSurfaceById, { launchedStandalone = it }, ::handleAuthCallback)

    fun virtualEntries(installed: List<AppEntry>): List<AppEntry> {
        val cfg = configStore.current
        val isPhone = !BuildConfig.TV_ONLY && de.faserf.common.DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride)
        val registryEntries = app.flick.tv.apps.VirtualAppCatalogueBuilder.buildAll(context, cfg, isTv = !isPhone, isPluginActive = ::isPluginActiveFast)
        return (registryEntries + SystemLauncherBridge.buildVirtualEntry(context) + PwaLauncherBridge.buildAppEntries(context)).distinctBy { it.packageName }
    }

    fun interceptLaunch(packageName: String): Boolean {
        if (packageName == SystemLauncherBridge.PKG_SYSTEM_LAUNCHER) return SystemLauncherBridge.launchOriginalOsLauncherOnce(context)
        if (PwaLauncherBridge.tryLaunch(context, packageName)) return true
        VirtualAppRegistry.allApps.firstOrNull { it.virtualPackage.equals(packageName, ignoreCase = true) }?.let { return openSurfaceById(it.id, standalone = false) }
        if (packageName == VirtualApps.VIDEO_PKG) return openVideoOrBridge()
        if (packageName == VirtualApps.PLAY_STORE_PKG) return EcosystemGlueHelpers.handlePlayStoreIntercept(context, configStore.current.appStoreEnabled) { openSurfaceById("app_store", standalone = false) }
        val surface = EcosystemGlueHelpers.resolveInterceptSurface(packageName) ?: return false
        return openSurfaceById(surface, standalone = false)
    }

    fun handleAuthCallback(uri: Uri?) = NativeAuthClaimClient.handleCallback(uri, configStore, ioScope) { pluginRuntime.triggerPluginSync() }
}
