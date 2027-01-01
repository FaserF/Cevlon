package app.flick.tv

import android.app.ActivityManager
import android.app.Application
import android.content.ComponentCallbacks2
import coil.ImageLoader
import coil.ImageLoaderFactory
import coil.disk.DiskCache
import coil.imageLoader
import coil.memory.MemoryCache
import app.flick.tv.updates.UpdateForegroundCoordinator
import de.faserf.cinema.watchnext.CinemaWatchNextSyncWorker
import de.faserf.ecosystem.hermes.sendDuplexVoiceQuery
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.ecosystem.platform.FaserfMemoryPressureGovernor
import de.faserf.ecosystem.platform.MemoryTrimSeverity
import de.faserf.feature.pixelai.LauncherAppFunctionHost
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge
import de.faserf.feature.privatedns.PrivateDnsTileController
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.notify.snooze.SnoozePreset
import de.faserf.privatedns.PrivateDnsApplyResult
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode
import de.faserf.updater.AutoUpdatePolicy
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

class FlickApplication : Application(), ImageLoaderFactory, androidx.work.Configuration.Provider {
    override val workManagerConfiguration: androidx.work.Configuration
        get() = androidx.work.Configuration.Builder()
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()

    val runtime: FlickRuntime by lazy { FlickRuntime(this) }
    val ecosystem: FaserfEcosystemHost by lazy { FaserfEcosystemHost(this) }
    private val appScope = CoroutineScope(SupervisorJob() + app.flick.tv.platform.TvBackgroundDispatcher.dispatcher)

    private val _trimMemoryEvents = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    val trimMemoryEvents: SharedFlow<Int> = _trimMemoryEvents.asSharedFlow()

    val isLowRamDevice: Boolean by lazy {
        app.flick.tv.platform.PerformanceModeStore.isLowEndEffective(this)
    }

    override fun onCreate() {
        super.onCreate()
        val procName = if (android.os.Build.VERSION.SDK_INT >= 28) getProcessName() else packageName
        runCatching { rikka.shizuku.ShizukuProvider.enableMultiProcessSupport(procName == packageName) }
        if (procName.endsWith(":dream") || procName.endsWith(":ambilight")) {
            if (procName.endsWith(":dream") && android.os.Build.VERSION.SDK_INT >= 28) {
                runCatching { android.webkit.WebView.setDataDirectorySuffix("dream") }
            }
            CevlonIdentityDefaults.apply()
            return
        }
        CevlonIdentityDefaults.apply()
        UpdateForegroundCoordinator.install(this)
        app.flick.tv.diagnostics.LauncherIssueReporterBridge.install(this)
        FaserfMemoryPressureGovernor.install(this)
        FaserfMemoryPressureGovernor.registerEvictor("tv_artwork_cache", priority = 85) { severity ->
            runCatching { app.flick.tv.apps.TvAndPhoneDiskArtworkCache.trim(severity) }
        }
        FaserfMemoryPressureGovernor.registerEvictor("phone_icon_cache", priority = 80) { severity ->
            val level = when (severity) {
                MemoryTrimSeverity.CRITICAL -> ComponentCallbacks2.TRIM_MEMORY_BACKGROUND
                MemoryTrimSeverity.MODERATE -> ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW
                MemoryTrimSeverity.SOFT_BACKGROUND -> ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE
            }
            runCatching { app.flick.tv.phone.PhoneIconCache.trim(level) }
        }
        FaserfMemoryPressureGovernor.registerEvictor("coil_image_cache", priority = 70) { severity ->
            val memCache = runCatching { imageLoader.memoryCache }.getOrNull() ?: return@registerEvictor
            when (severity) {
                MemoryTrimSeverity.CRITICAL -> memCache.clear()
                MemoryTrimSeverity.MODERATE -> memCache.trimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
                MemoryTrimSeverity.SOFT_BACKGROUND -> Unit // Keep pinned Home icons & active backdrop hot on app switches.
            }
        }
        // Defer non-critical background initialization past the first rendered frame.
        // Foreground services (HaMqttBridgeService) are started strictly from MainActivity.onStart()
        // so Android 12-16 background starts never crash with ForegroundServiceStartNotAllowedException.
        if (procName != packageName) {
            return
        }
        runCatching { de.faserf.hermesjarvis.DreamIpcBridge.installMainProcess(this, appScope) }
        val isTv = BuildConfig.TV_ONLY || packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        appScope.launch {
            delay(if (isTv) 6_000L else 1_200L)
            if (isTv) {
                app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(this@FlickApplication, 2_500L)
            }
            if (ecosystem.tuning.current.ambilightEnabled && ecosystem.isPluginActiveFast("ambilight-spatial")) {
                runCatching { ecosystem.ensureAmbilight() }
            }
            if (ecosystem.isPluginActiveFast("eye-care-wellbeing")) {
                runCatching { ecosystem.eyeCare.start() }
            }
            runCatching { de.faserf.hamqtt.dnd.CevlonDndCoordinator.init(this@FlickApplication, ecosystem.configStore) }
            de.faserf.common.handoff.UniversalHandoffBridgeHost.instance = ecosystem.universalHandoff
            runCatching { ecosystem.universalHandoff.startDiscovery() }
            runCatching { app.flick.tv.cast.HandoffLiveActivityPublisher.ensureStarted(this@FlickApplication, ecosystem, appScope) }
            runCatching { CinemaWatchNextSyncWorker.schedulePeriodic(this@FlickApplication) }
            runCatching { app.flick.tv.backup.AutoBackupScheduler.syncWithConfig(this@FlickApplication) }
            runCatching { app.flick.tv.diagnostics.LauncherIssueReporterBridge.processPendingAsync(this@FlickApplication) }
            runCatching { PwaLauncherBridge.startMediaBridge(appScope) }
            runCatching {
                if (!isTv) app.flick.tv.style.DynamicLockscreenWallpaperController.start(this@FlickApplication)
            }
            runCatching { bindAppFunctionsHost() }
            runCatching { LauncherAppFunctionsBridge.publishDynamicShortcuts(this@FlickApplication) }
            if (!isTv && android.os.Build.VERSION.SDK_INT >= 35) {
                runCatching { app.flick.tv.widgets.glance.GlanceWidgetPreviewWorker.scheduleStartup(this@FlickApplication) }
            }
            if (BuildConfig.FULL_FLEET && !BuildConfig.TV_ONLY) {
                runCatching {
                    val cls = Class.forName("app.flick.tv.audio.OnnxAudioSeparationBinding")
                    val instance = cls.getField("INSTANCE").get(null)
                    cls.getMethod("register", android.content.Context::class.java)
                        .invoke(instance, this@FlickApplication)
                }
            }
            if (!BuildConfig.TV_ONLY) {
                runCatching {
                    val eco = ecosystem.configStore.current
                    val plCfg = de.faserf.hamqtt.phonelink.PhoneLinkConfigStore(this@FlickApplication)
                    plCfg.syncFromEcosystem(
                        eco.hermesHubUrl.ifBlank { eco.hermesUrl }.ifBlank { eco.mediaHubUrl },
                        eco.hermesToken.ifBlank { eco.mediaHubToken },
                    )
                    if (plCfg.enabled && !eco.mqttConfigured) {
                        de.faserf.hamqtt.phonelink.PhoneLinkService.start(this@FlickApplication)
                    }
                }
            }
            runCatching {
                de.faserf.hamqtt.HaMqttUnifiedControlHelper.unifiedPushRegisteredProvider = { ctx ->
                    app.flick.tv.notifications.LauncherNtfyWakeReceiver.isUnifiedPushRegistered(ctx)
                }
                de.faserf.hamqtt.HaMqttUnifiedControlHelper.onIncomingControlEvent = { eventType, payloadJson ->
                    ecosystem.universalHandoff.serverClient.ingestMqttRawEvent(eventType, payloadJson)
                }
                de.faserf.hamqtt.LauncherAccessibilityService.onButtonActionRequested = { action ->
                    appScope.launch {
                        when (action.kind) {
                            de.faserf.hamqtt.ButtonActionKind.REMAP_KEY -> {
                                val count = action.burstCount.coerceIn(1, 10)
                                val delayMs = action.burstDelayMs.coerceIn(0L, 500L)
                                val keyName = android.view.KeyEvent.keyCodeToString(action.targetKeyCode)
                                    .removePrefix("KEYCODE_")
                                repeat(count) { i ->
                                    TvRemoteSessionCoordinator.sendRemoteKey(keyName)
                                    if (delayMs > 0L && i + 1 < count) kotlinx.coroutines.delay(delayMs)
                                }
                            }
                            de.faserf.hamqtt.ButtonActionKind.HA_SERVICE -> {
                                val parts = action.haService.trim().split('.')
                                if (parts.size == 2) {
                                    runCatching { ecosystem.haLiveRepo.callService(parts[0], parts[1], "") }
                                }
                            }
                            else -> Unit
                        }
                    }
                }
            }
            runCatching {
                ForegroundSocketGate(
                    scope = appScope,
                    onEnterForeground = {
                        runCatching { runtime.homeAssistant.resume() }
                        runCatching { runtime.bridge.resume() }
                        runCatching { ecosystem.universalHandoff.serverClient.connectWebSocket() }
                        runCatching {
                            val cfg = ecosystem.configStore.current
                            if (cfg.haUrl.isNotBlank() && cfg.haToken.isNotBlank()) {
                                ecosystem.meshWsClient.connect(cfg.haUrl, cfg.haToken, cfg.deviceId, cfg.mediaHubToken)
                            }
                        }
                    },
                    onEnterBackground = {
                        runCatching { runtime.homeAssistant.pause() }
                        runCatching { runtime.bridge.pause() }
                        runCatching { ecosystem.meshWsClient.disconnect() }
                        if (!app.flick.tv.media.InternalMediaCommandRegistrar.shouldKeepHandoffSocketAlive(ecosystem)) runCatching { ecosystem.universalHandoff.serverClient.disconnectWebSocket() }
                    },
                ).register(this@FlickApplication)
            }
            runCatching {
                val isDe = de.faserf.common.FaserfLocaleManager.resolveLocale(
                    de.faserf.common.FaserfLocaleManager.readPersistedMode(this@FlickApplication),
                ).language.equals("de", ignoreCase = true)
                de.faserf.notify.android.FaserfNotificationChannelRegistry.registerAll(this@FlickApplication, isGerman = isDe)
                de.faserf.notify.android.FaserfNotificationChannelRegistry.pruneLegacyChannels(this@FlickApplication)
            }
            runCatching {
                val updatePrefs = UpdatePreferencesStore(this@FlickApplication)
                val otaSettings = app.flick.tv.updates.LauncherOtaSettings(this@FlickApplication)
                updatePrefs.persistDevChannelIfNeeded(BuildConfig.VERSION_NAME)
                if (UpdatePreferencesStore.isPrereleaseVersion(BuildConfig.VERSION_NAME) && otaSettings.channel == UpdateChannel.STABLE) {
                    otaSettings.setChannel(UpdateChannel.DEV)
                }
                if (updatePrefs.backgroundNotificationsEnabled && otaSettings.checkIntervalHours > 0) {
                    app.flick.tv.updates.LauncherOtaScheduler.reschedule(this@FlickApplication)
                    app.flick.tv.updates.LauncherOtaScheduler.scheduleStartupCheck(this@FlickApplication, delaySeconds = 30L)
                } else {
                    app.flick.tv.updates.LauncherOtaScheduler.cancelAll(this@FlickApplication)
                }
            }
        }
    }

    private fun bindAppFunctionsHost() {
        LauncherAppFunctionsBridge.bindHost(object : LauncherAppFunctionHost {
            override suspend fun toggleHaEntity(entityId: String): Result<String> = runCatching {
                val ok = ecosystem.haLiveRepo.toggle(entityId)
                check(ok) { "Failed to toggle $entityId" }
                "toggled:$entityId"
            }

            override suspend fun activateHaScene(sceneId: String): Result<String> = runCatching {
                runtime.homeAssistant.runScene(sceneId)
                "scene:$sceneId"
            }

            override suspend fun executeRoutine(routineId: String): Result<String> = runCatching {
                val engine = AutomationRuntimeBridge.ensureInitialized(this@FlickApplication)
                val record = engine.testRun(routineId) ?: error("Routine not found: $routineId")
                if (record.allSucceeded) "routine_ok:$routineId" else "routine_partial:$routineId"
            }

            override suspend fun mediaControl(action: String): Result<String> = runCatching {
                val ctl = ecosystem.playbackController
                when (action.lowercase()) {
                    "play" -> if (!ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                    "pause" -> if (ctl.uiState.value.isPlaying) ctl.togglePlayPause()
                    "next" -> ctl.skipNext()
                    "prev", "previous" -> ctl.skipPrevious()
                    else -> ctl.togglePlayPause()
                }
                "media:$action"
            }

            override suspend fun mediaSearch(query: String): Result<String> = runCatching {
                val q = query.trim()
                if (q.isNotBlank()) ecosystem.playbackController.searchCatalog(q)
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"))
                "media_search:$q"
            }

            override suspend fun tvRemoteAction(action: String): Result<String> = runCatching {
                val cmd = action.trim()
                val normalized = cmd.uppercase()
                val pairedReady = de.faserf.hamqtt.HaMqttBridgeService.companionPairingJson() != null ||
                    ecosystem.universalHandoff.activeRemoteSession.value != null
                if (cmd.isBlank() || normalized == "OPEN") {
                    ecosystem.openOverlay(EcosystemOverlay.TvRemote)
                    return@runCatching "tv_remote:open"
                }
                if (pairedReady) {
                    val sent = when (normalized) {
                        "PLAY", "PAUSE", "PLAY_PAUSE", "NEXT", "PREV", "PREVIOUS", "MUTE", "VOLUME_UP", "VOLUME_DOWN" ->
                            TvRemoteSessionCoordinator.sendMediaCommand(normalized.lowercase())
                        else -> TvRemoteSessionCoordinator.sendRemoteKey(normalized)
                    }
                    if (sent) return@runCatching "tv_remote_sent:$normalized"
                }
                ecosystem.openOverlay(EcosystemOverlay.TvRemote)
                "tv_remote:$normalized"
            }

            override suspend fun haGetStatus(): Result<String> = runCatching {
                val entities = ecosystem.haLiveRepo.state.value.entities
                val lightsOn = entities.count { it.domain == "light" && it.state.equals("on", true) }
                val climateEntities = entities.filter { it.domain == "climate" }
                val climateSummary = org.json.JSONArray().apply {
                    climateEntities.take(8).forEach { c ->
                        put(org.json.JSONObject()
                            .put("entity_id", c.entityId)
                            .put("name", c.name)
                            .put("state", c.state))
                    }
                }
                val activeSensors = entities.count {
                    it.domain in setOf("sensor", "binary_sensor") &&
                        it.state.isNotBlank() &&
                        !it.state.equals("unavailable", true) &&
                        !it.state.equals("unknown", true)
                }
                org.json.JSONObject()
                    .put("total", entities.size)
                    .put("lights_on", lightsOn)
                    .put("climate_count", climateEntities.size)
                    .put("climate", climateSummary)
                    .put("active_sensors", activeSensors)
                    .toString()
            }

            override suspend fun haSetClimate(entityId: String, temperatureC: Double): Result<String> = runCatching {
                val ok = ecosystem.haLiveRepo.setClimateTemperature(entityId, temperatureC)
                check(ok) { "Failed to set climate temperature on $entityId" }
                org.json.JSONObject()
                    .put("entity_id", entityId)
                    .put("temperature_c", temperatureC)
                    .put("status", "updated")
                    .toString()
            }

            override suspend fun askHermes(prompt: String): Result<String> = runCatching {
                val clean = prompt.trim()
                if (clean.isNotBlank()) {
                    val reply = ecosystem.hermesDomainClient.sendDuplexVoiceQuery(clean, surface = "app_function")
                    if (reply != null && reply.replyText.isNotBlank()) {
                        return@runCatching reply.replyText
                    }
                }
                ecosystem.openOverlay(EcosystemOverlay.Agents())
                "hermes:$clean"
            }

            override suspend fun manageWellbeing(action: String, minutes: Int): Result<String> = runCatching {
                val norm = action.trim().lowercase()
                when (norm) {
                    "pause", "cinema_pause", "cinema_pause_2h" -> {
                        val paused = ecosystem.eyeCare.toggleCinemaPause2h()
                        "wellbeing:cinema_pause=${if (paused) "on" else "off"}"
                    }
                    "snooze" -> {
                        val preset = if (minutes >= 1440) {
                            SnoozePreset.ONE_WEEK
                        } else {
                            SnoozePreset.REST_OF_DAY
                        }
                        ecosystem.eyeCare.snoozeTopic("wellbeing", preset)
                        "wellbeing:snoozed:${minutes.coerceIn(1, 10080)}"
                    }
                    "break", "test_break", "remind" -> {
                        ecosystem.eyeCare.triggerTestBreakReminder()
                        "wellbeing:break_triggered"
                    }
                    "dismiss", "ack" -> {
                        ecosystem.eyeCare.handleMindfulDismiss()
                        "wellbeing:dismissed"
                    }
                    "enable", "on" -> {
                        ecosystem.tuning.setByKey("eye_care_enabled", "true")
                        ecosystem.eyeCare.evaluateAndApplyFilter()
                        "wellbeing:enabled"
                    }
                    "disable", "off" -> {
                        ecosystem.tuning.setByKey("eye_care_enabled", "false")
                        ecosystem.eyeCare.evaluateAndApplyFilter()
                        "wellbeing:disabled"
                    }
                    else -> {
                        val t = ecosystem.tuning.current
                        org.json.JSONObject()
                            .put("enabled", t.eyeCareEnabled)
                            .put("profile", t.eyeCareProfile)
                            .put("cinema_pause_until_min", t.eyeCareCinemaPauseUntilMin)
                            .put("break_reminders", t.eyeCareBreakReminders)
                            .toString()
                    }
                }
            }

            override suspend fun togglePrivateDns(mode: String): Result<String> = runCatching {
                val norm = mode.trim().lowercase()
                val ctrl = PrivateDnsController.create(this@FlickApplication)
                val tileCtrl = PrivateDnsTileController.create(this@FlickApplication)
                val result = when (norm) {
                    "off", "disable", "disabled" -> ctrl.setMode(PrivateDnsMode.OFF)
                    "auto", "opportunistic" -> ctrl.setMode(PrivateDnsMode.OPPORTUNISTIC)
                    "strict", "hostname", "on" -> {
                        val host = ecosystem.configStore.current.shieldDnsDotHost.trim()
                        if (host.isNotBlank()) ctrl.setMode(PrivateDnsMode.HOSTNAME, host) else tileCtrl.toggleNext()
                    }
                    else -> tileCtrl.toggleNext()
                }
                when (result) {
                    is PrivateDnsApplyResult.Success -> "dns:${result.state.mode.name.lowercase()}"
                    is PrivateDnsApplyResult.ElevationRequired -> {
                        ecosystem.openOverlay(EcosystemOverlay.PrivateDns)
                        "dns:elevation_required"
                    }
                    is PrivateDnsApplyResult.Failure -> {
                        ecosystem.openOverlay(EcosystemOverlay.PrivateDns)
                        "dns:opened_overlay"
                    }
                }
            }

            override suspend fun openSurface(surface: String): Result<String> = runCatching {
                val path = surface.substringBefore('?').trim().lowercase()
                val params = surface.substringAfter('?', "")
                    .split('&')
                    .filter { '=' in it }
                    .associate { it.substringBefore('=').trim().lowercase() to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8").trim() }
                when (path) {
                    "private_dns", "privatedns", "dns" -> ecosystem.openOverlay(EcosystemOverlay.PrivateDns)
                    "nexscore", "games" -> ecosystem.openOverlay(
                        EcosystemOverlay.NexScore(
                            initialGameId = params["game"]?.takeIf { it.isNotBlank() },
                            initialRoomCode = params["room"]?.takeIf { it.isNotBlank() },
                        ),
                    )
                    "routines", "routine_studio", "automations" -> ecosystem.openOverlay(EcosystemOverlay.RoutineStudio)
                    "settings", "launcher_settings" -> ecosystem.openOverlay(
                        EcosystemOverlay.LauncherSettings(
                            initialSectionId = params["section"]?.takeIf { it.isNotBlank() },
                            initialEntryId = params["entry"]?.takeIf { it.isNotBlank() },
                        ),
                    )
                    "search" -> {
                        val q = params["q"] ?: params["query"].orEmpty()
                        if (q.isNotBlank()) ecosystem.playbackController.searchCatalog(q)
                        ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"))
                    }
                    "music" -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "music"))
                    "cinema" -> ecosystem.openOverlay(
                        EcosystemOverlay.Media(
                            initialTab = "cinema",
                            initialItemId = params["item"]?.takeIf { it.isNotBlank() },
                            serverId = params["server"]?.takeIf { it.isNotBlank() },
                        ),
                    )
                    "video" -> ecosystem.openOverlay(
                        EcosystemOverlay.Media(
                            initialTab = "video",
                            initialVideoId = (params["v"] ?: params["id"])?.takeIf { it.isNotBlank() },
                        ),
                    )
                    "tv_remote", "remote" -> ecosystem.openOverlay(EcosystemOverlay.TvRemote)
                    "hermes" -> ecosystem.openOverlay(EcosystemOverlay.HermesAgent)
                    "agents" -> ecosystem.openOverlay(EcosystemOverlay.Agents())
                    else -> ecosystem.openOverlay(EcosystemOverlay.LauncherThreeWay)
                }
                "surface:$path"
            }

            override suspend fun searchApps(query: String): Result<String> = runCatching {
                val q = query.trim()
                if (q.isNotBlank()) ecosystem.playbackController.searchCatalog(q)
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"))
                "search:$q"
            }
        })
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        val isTv = BuildConfig.TV_ONLY || packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
        if (TvWarmReturnPolicy.shouldClearActiveBackdropOnTrim(isTv, level, ComponentCallbacks2.TRIM_MEMORY_COMPLETE)) {
            app.flick.tv.wallpaper.ActiveHomeBackdropHolder.clear()
        }
        FaserfMemoryPressureGovernor.dispatchTrim(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND) {
            _trimMemoryEvents.tryEmit(level)
        }
    }

    override fun newImageLoader(): ImageLoader {
        val lowRam = isLowRamDevice
        return ImageLoader.Builder(this)
            .okHttpClient { FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 12_000) }
            .respectCacheHeaders(false)
            .allowRgb565(true)
            .crossfade(false)
            .bitmapFactoryMaxParallelism(app.flick.tv.platform.PerformanceModePolicy.recommendedCoilParallelism(lowRam))
            .memoryCache {
                MemoryCache.Builder(this)
                    .maxSizePercent(app.flick.tv.platform.PerformanceModePolicy.recommendedCoilCachePercent(lowRam))
                    .build()
            }
            .diskCache {
                DiskCache.Builder()
                    .directory(cacheDir.resolve("image_cache"))
                    .maxSizeBytes(if (lowRam) 48L * 1024L * 1024L else 128L * 1024L * 1024L)
                    .build()
            }
            .build()
    }
}
