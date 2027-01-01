package de.faserf.hamqtt

import android.app.Notification
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.view.KeyEvent
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import de.faserf.common.MutualDiscoveryClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Persistent foreground service publishing complete Home Assistant MQTT Auto-Discovery
 * for `notify`, `media_player`, `remote`, 4 actionable `update` entities, `select`,
 * `button`, `text`, `sensor`, and `binary_sensor`. Replaces HA `androidtv` + `androidtv_remote`.
 */
class HaMqttBridgeService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var configStore: EcosystemConfigStore
    private lateinit var mqtt: MqttClientManager
    private lateinit var discovery: MutualDiscoveryClient
    private lateinit var adb: LoopbackAdbClient
    private lateinit var dualNotify: DualNotificationEngine
    private lateinit var synergyBus: CrossDeviceSynergyBus
    private lateinit var updater: MultiTargetUpdateOrchestrator
    private lateinit var mediaTelemetry: HaMqttMediaTelemetryHelper
    private lateinit var unifiedControl: HaMqttUnifiedControlHelper
    lateinit var fleetUpdater: FleetUpdateOrchestrator
        private set
    lateinit var remoteSettings: RemoteSettingsSyncBridge
        private set
    private lateinit var audio: AudioManager
    lateinit var companionServer: de.faserf.hamqtt.companion.TvCompanionServer
        private set
    private var networkCallback: android.net.ConnectivityManager.NetworkCallback? = null
    private var deviceEventReceiver: android.content.BroadcastReceiver? = null
    @Volatile private var cachedAppPackages: List<String> = emptyList()
    @Volatile private var cachedAppPackagesAtMs: Long = 0L

    override fun onCreate() {
        super.onCreate()
        if (!promoteForeground()) {
            stopSelf()
            return
        }
        instance = this
        // Offload heavy bootstrap work off the main thread to avoid ANRs on low-RAM TVs.
        scope.launch {
            runCatching { initializeBridgeRuntime() }
                .onFailure { de.faserf.common.FaserfLogger.e("BridgeService", "Async bridge init failed: ${it.message}", it) }
        }
    }

    private fun initializeBridgeRuntime() {
        configStore = EcosystemConfigStore.get(this)
        audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        adb = LoopbackAdbClient(File(filesDir, "adb_keys"))
        val isTv = packageManager.hasSystemFeature("android.software.leanback")
        mqtt = MqttClientManager(
            configStore = configStore,
            scope = scope,
            onConnected = { onMqttConnected() },
            context = this,
            cellularSleepPolicy = { isCellular, isCharging ->
                !isTv && isCellular && !isCharging &&
                    (HaMqttUnifiedControlHelper.unifiedPushRegisteredProvider?.invoke(this) == true)
            },
        )
        unifiedControl = HaMqttUnifiedControlHelper(this, configStore, mqtt, scope)
        discovery = MutualDiscoveryClient(this, configStore, mqtt)
        dualNotify = DualNotificationEngine(
            context = this,
            scope = scope,
            onActionCallback = { noticeId, actionId -> dispatchNotifyAction(noticeId, actionId) },
            hubBaseUrlProvider = { configStore.current.mediaHubUrl },
            hubAuthTokenProvider = { configStore.current.mediaHubToken },
        )
        synergyBus = CrossDeviceSynergyBus(
            configStore = configStore,
            mqtt = mqtt,
            scope = scope,
            isTvDevice = isTv,
            pauseLocalMedia = { LauncherNotificationListenerService.sendTransportCommand(this, "pause") },
            resumeLocalMedia = { LauncherNotificationListenerService.sendTransportCommand(this, "play") },
            dispatchHud = { payload -> dualNotify.dispatch(payload) },
            dismissHud = { id -> dualNotify.dismissById(id) },
            launchHandoff = { pkg, _ -> launchPackage(pkg) },
        )
        CrossDeviceSynergyBus.bindStatic(mqtt, configStore.current.topicPrefix, configStore.current.deviceId, configStore.current.deviceName)
        CallSynergyDetector.onCallEvent = { ev -> synergyBus.publishCallEvent(ev) }
        LauncherAccessibilityService.onInputFocusChanged = { focused, hint -> synergyBus.onLocalInputFocusChanged(focused, hint) }
        updater = MultiTargetUpdateOrchestrator(this, configStore, adb) { st ->
            val cfg = configStore.current
            val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
            mqtt.publish("$base/update/${st.target}/state", st.toJson().toString(), retained = true)
        }
        fleetUpdater = FleetUpdateOrchestrator(this, configStore, adb, mqtt, scope)
        remoteSettings = RemoteSettingsSyncBridge(
            configStore = configStore,
            mqtt = mqtt,
            onExportPhonePrefs = { RemoteSettingsSyncBridge.phonePrefsExporter?.invoke() },
            onApplyPhonePrefs = { RemoteSettingsSyncBridge.phonePrefsApplier?.invoke(it) },
        )

        registerMqttHandlers()
        val companionAuth = de.faserf.hamqtt.companion.CompanionAuthStore(this)
        val companionActions = de.faserf.hamqtt.companion.TvCompanionActions(this, configStore, adb, companionAuth)
        companionServer = de.faserf.hamqtt.companion.TvCompanionServer(this, scope, companionAuth, companionActions)
        de.faserf.hamqtt.companion.CompanionUpdateBridge.bind(this, scope, companionServer, configStore, fleetUpdater, remoteSettings) { registerMqttHandlers() }
        if (shouldRunOnDevice(this)) {
            companionServer.start()
            scope.launch { safeCheck("fleet update") { fleetUpdater.checkAll() } }
        }
        discovery.start()
        mqtt.start()
        unifiedControl.startEventForwarder()
        AutomationRuntimeBridge.init(this, configStore, adb, mqtt, scope)
        GoogleClockAlarmMonitor.register(this)
        DistinctChimePlayer.ensureDoorbellChannel(this)
        registerSystemEventObservers()
        mediaTelemetry = HaMqttMediaTelemetryHelper(
            context = this,
            configStore = configStore,
            mqtt = mqtt,
            audio = audio,
            scope = scope,
            foregroundPackageProvider = ::currentForegroundPackage,
            appPackagesProvider = ::getInstalledAppPackages,
            adbConnectedProvider = { adb.connected },
            launchPackage = ::launchPackage,
            openDeepLink = { uri -> runCatching { val i = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(uri)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK); if (uri.startsWith("faserf-app://")) i.setPackage(packageName); startActivity(i) } },
            onMediaChanged = { if (::synergyBus.isInitialized) synergyBus.publishLocalPeerState() },
        )
        mediaTelemetry.startReactiveObserver()
        HomePresenceMonitor.evaluateCurrentState(this, configStore.current, scope)
        startTelemetryLoop()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (!promoteForeground()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (::configStore.isInitialized) {
            intent?.getStringExtra("config_patch_json")?.let { raw ->
                runCatching {
                    configStore.applyJsonPatch(JSONObject(raw))
                    registerMqttHandlers()
                }
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        if (instance === this) instance = null
        CallSynergyDetector.onCallEvent = null
        LauncherAccessibilityService.onInputFocusChanged = null
        CrossDeviceSynergyBus.unbindStatic()
        GoogleClockAlarmMonitor.unregister(this)
        unregisterSystemEventObservers()
        if (::companionServer.isInitialized) companionServer.stop()
        if (::dualNotify.isInitialized) dualNotify.dismissOverlay()
        if (::discovery.isInitialized) discovery.stop(); if (::unifiedControl.isInitialized) unifiedControl.stop(); if (::mqtt.isInitialized) mqtt.stop(); if (::adb.isInitialized) adb.disconnect()
        scope.cancel(); super.onDestroy()
    }

    private fun promoteForeground(): Boolean {
        val isDe = NotificationUxHelpers.isGermanLocale()
        val host = if (::configStore.isInitialized) configStore.current.mqttHost else ""
        val notif: Notification = HaMqttBridgeNotificationHelper.buildNotification(
            context = this,
            state = BridgeConnectionState.RECONNECTING,
            brokerHost = host,
            entityCount = 0,
            companionConnected = false,
            isDe = isDe,
        )
        return try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) else startForeground(NOTIF_ID, notif)
            true
        } catch (t: Throwable) {
            de.faserf.common.FaserfLogger.w("BridgeService", "startForeground deferred/denied on API ${Build.VERSION.SDK_INT}: ${t.message}", t); false
        }
    }

    private fun refreshBridgeNotification(overrideState: BridgeConnectionState? = null) {
        if (!::configStore.isInitialized) return
        val cfg = configStore.current
        HaMqttBridgeNotificationHelper.refresh(
            context = this,
            mqttConnected = ::mqtt.isInitialized && mqtt.isConnected(),
            companionConnected = ::companionServer.isInitialized && companionServer.nativeHaConnected,
            mqttHost = cfg.mqttHost, haUrl = cfg.haUrl, overrideState = overrideState,
        )
    }

    private suspend fun onMqttConnected() {
        registerMqttHandlers()
        val cfg = configStore.current
        if (cfg.wolMac.isBlank() && cfg.localAdbEnabled) {
            val mac = adb.discoverMacAddress(cfg.localAdbHost, cfg.localAdbPort)
            if (mac.isNotBlank()) configStore.update { it.copy(wolMac = mac) }
        }
        publishDiscoveryPayloads()
        safeCheck("launcher update") { updater.checkAll() }
        scope.launch { safeCheck("fleet update") { fleetUpdater.checkAll() } }
        val platform = if (packageManager.hasSystemFeature("android.software.leanback")) "android-tv" else "android"
        remoteSettings.publishLocalSnapshot(platform)
        publishTelemetry()
        refreshBridgeNotification(BridgeConnectionState.CONNECTED)
    }

    private fun registerMqttHandlers() {
        val cfg = configStore.current
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val prefix = cfg.topicPrefix.trim('/').ifEmpty { "cevlon" }
        mqtt.registerHandler("$base/notify/command") { _, payload ->
            runCatching { dualNotify.dispatch(JSONObject(payload)) }
        }
        mqtt.registerHandler("$prefix/broadcast/notify/command") { _, payload ->
            runCatching { dualNotify.dispatch(JSONObject(payload)) }
        }
        if (::synergyBus.isInitialized) {
            CrossDeviceSynergyBus.bindStatic(mqtt, prefix, cfg.deviceId, cfg.deviceName)
            synergyBus.registerMqttHandlers()
        }
        mqtt.registerHandler("$base/media_player/command") { _, payload ->
            scope.launch { handleMediaCommand(payload) }
        }
        mqtt.registerHandler("$base/remote/command") { _, payload ->
            scope.launch { handleRemoteCommand(payload) }
        }
        mqtt.registerHandler("$base/update/+/install") { topic, _ ->
            val target = topic.split('/').dropLast(1).lastOrNull() ?: return@registerHandler
            scope.launch {
                when (target) {
                    "os" -> updater.installOsUpdate()
                    "launcher" -> updater.installLauncherUpdate()
                    "smarttube" -> updater.installSmartTubeUpdate()
                    "play_store" -> updater.installPlayStoreUpdates()
                    else -> if (::fleetUpdater.isInitialized) {
                        fleetUpdater.localItemsSnapshot().firstOrNull { it.id == target }?.let { fleetUpdater.runUpdate(it) }
                    }
                }
            }
        }
        mqtt.registerHandler("$base/button/+/press") { topic, _ ->
            val key = topic.split('/').dropLast(1).lastOrNull() ?: return@registerHandler
            scope.launch { handleButtonPress(key) }
        }
        mqtt.registerHandler("$base/text/home_banner/set") { _, payload ->
            sendBroadcast(Intent(ACTION_SET_BANNER).setPackage(packageName).putExtra("text", payload))
            mqtt.publish("$base/text/home_banner/state", payload, retained = true)
        }
        if (::fleetUpdater.isInitialized) fleetUpdater.registerMqttSync()
        if (::remoteSettings.isInitialized) remoteSettings.registerMqttHandlers()
        if (::unifiedControl.isInitialized) unifiedControl.registerHandlers()
        de.faserf.hamqtt.dnd.HaMqttDndBridge.register(this, configStore, mqtt)
    }

    private fun publishDiscoveryPayloads() {
        if (::companionServer.isInitialized && companionServer.nativeHaConnected) return
        HaMqttDiscoveryPublisher.publish(this, configStore.current, mqtt)
    }

    private fun handleMediaCommand(raw: String) {
        if (::mediaTelemetry.isInitialized) mediaTelemetry.handleMediaCommand(raw)
    }

    private suspend fun handleRemoteCommand(raw: String) {
        HaMqttRemoteCommandHandler(this, configStore, adb, ::handleMediaCommand, ::launchPackage).handle(raw)
    }

    private suspend fun safeCheck(label: String, block: suspend () -> Unit) {
        runCatching { block() }.onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "$label check failed: ${it.message}", it) }
    }

    private suspend fun handleButtonPress(key: String) {
        when (key) {
            "check_updates" -> {
                safeCheck("manual update") { updater.checkAll() }
                safeCheck("fleet update") { fleetUpdater.checkAll() }
            }
            "screensaver" -> runCatching { startActivity(Intent(Intent.ACTION_MAIN).setClassName("com.android.systemui", "com.android.systemui.Somnambulator").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            "backup" -> sendBroadcast(Intent(ACTION_BACKUP_REQUEST).setPackage(packageName))
            "restore" -> sendBroadcast(Intent(ACTION_RESTORE_REQUEST).setPackage(packageName))
        }
    }

    private fun launchPackage(pkg: String) {
        if (pkg.isBlank()) return
        val intent = packageManager.getLeanbackLaunchIntentForPackage(pkg) ?: packageManager.getLaunchIntentForPackage(pkg)
        if (intent != null) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            runCatching { startActivity(intent) }
        }
    }

    private fun currentForegroundPackage(): String {
        LauncherAccessibilityService.foregroundPackage.takeIf { it.isNotBlank() }?.let { return it }
        if (!packageManager.hasSystemFeature("android.software.leanback")) return ""
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as? UsageStatsManager ?: return ""
        val now = System.currentTimeMillis()
        return runCatching {
            usm.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, now - 60_000L, now)
                ?.maxByOrNull { it.lastTimeUsed }?.packageName.orEmpty()
        }.getOrDefault("")
    }

    private fun publishTelemetry() {
        if (::mediaTelemetry.isInitialized) mediaTelemetry.publishTelemetry()
        if (::synergyBus.isInitialized) synergyBus.publishLocalPeerState()
        refreshBridgeNotification()
    }

    fun invalidateAppPackagesCache() {
        cachedAppPackagesAtMs = 0L
    }

    private fun getInstalledAppPackages(): List<String> {
        val now = System.currentTimeMillis()
        val cached = cachedAppPackages
        if (cached.isNotEmpty() && now - cachedAppPackagesAtMs < APP_PACKAGES_CACHE_TTL_MS) {
            return cached
        }
        val refreshed = runCatching {
            val leanback = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LEANBACK_LAUNCHER)
            packageManager.queryIntentActivities(leanback, 0).map { it.activityInfo.packageName }.distinct().take(60)
        }.onFailure {
            de.faserf.common.FaserfLogger.w("BridgeService", "PackageManager source_list query failed", it)
        }.getOrDefault(cached)
        cachedAppPackages = refreshed
        cachedAppPackagesAtMs = now
        return refreshed
    }

    private var batteryReceiver: android.content.BroadcastReceiver? = null

    private fun startTelemetryLoop() {
        val isTv = packageManager.hasSystemFeature("android.software.leanback")
        val intervalMs = if (isTv) 60_000L else 5 * 60_000L
        scope.launch {
            while (true) {
                if ((getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive) {
                    publishTelemetry()
                }
                delay(intervalMs)
            }
        }
    }

    private fun registerBatteryReceiver() {
        if (batteryReceiver != null) return
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                val level = intent.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1)
                val scale = intent.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
                val status = intent.getIntExtra(android.os.BatteryManager.EXTRA_STATUS, -1)
                val charging = status == android.os.BatteryManager.BATTERY_STATUS_CHARGING ||
                    status == android.os.BatteryManager.BATTERY_STATUS_FULL
                if (level >= 0) AutomationRuntimeBridge.dispatchBatteryState((level * 100) / scale, charging)
            }
        }
        batteryReceiver = rx
        runCatching { registerReceiver(rx, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED)) }
            .onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "Battery receiver registration failed", it) }
    }

    private fun unregisterBatteryReceiver() {
        batteryReceiver?.let { rx -> runCatching { unregisterReceiver(rx) } }
        batteryReceiver = null
    }

    private fun registerSystemEventObservers() {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        val cb = object : android.net.ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: android.net.Network) = HomePresenceMonitor.onNetworkChanged(this@HaMqttBridgeService, cm, network, configStore.current, scope)
            override fun onLost(network: android.net.Network) = HomePresenceMonitor.onNetworkChanged(this@HaMqttBridgeService, cm, cm?.activeNetwork, configStore.current, scope)
        }
        networkCallback = cb
        runCatching { cm?.registerDefaultNetworkCallback(cb) }.onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "NetworkCallback registration failed", it) }
        val rx = object : android.content.BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        AutomationRuntimeBridge.dispatchScreenState(true); AutomationRuntimeBridge.dispatchBootOrWake("wake")
                        registerBatteryReceiver(); scope.launch { publishTelemetry() }
                        AutomationSystemMonitors.checkWatchedHaNumericRules(this@HaMqttBridgeService, configStore.current, scope)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        AutomationRuntimeBridge.dispatchScreenState(false); AutomationRuntimeBridge.notifyUserInteraction("screen_off")
                        unregisterBatteryReceiver()
                    }
                }
            }
        }
        deviceEventReceiver = rx
        val filter = android.content.IntentFilter().apply { addAction(Intent.ACTION_SCREEN_ON); addAction(Intent.ACTION_SCREEN_OFF) }
        runCatching { registerReceiver(rx, filter) }.onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "Device event receiver registration failed", it) }
        if ((getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isInteractive == true) registerBatteryReceiver()
    }

    private fun unregisterSystemEventObservers() {
        unregisterBatteryReceiver()
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        networkCallback?.let { cb -> runCatching { cm?.unregisterNetworkCallback(cb) }.onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "NetworkCallback unregister warning", it) } }
        networkCallback = null
        deviceEventReceiver?.let { rx -> runCatching { unregisterReceiver(rx) }.onFailure { de.faserf.common.FaserfLogger.w("BridgeService", "Device event receiver unregister warning", it) } }
        deviceEventReceiver = null
    }

    companion object {
        @Volatile
        private var instance: HaMqttBridgeService? = null

        fun isMqttConnected(): Boolean = instance?.takeIf { it::mqtt.isInitialized }?.mqtt?.isConnected() == true
        fun publishPlain(subTopic: String, payload: String, qos: Int = 0): Boolean {
            val s = instance?.takeIf { it::mqtt.isInitialized && it.mqtt.isConnected() } ?: return false
            return s.mqtt.publish("${HaMqttDiscovery.baseTopic(s.configStore.current.topicPrefix, s.configStore.current.deviceId)}/$subTopic", payload, qos = qos, retained = false)
        }
        fun publishEncrypted(subTopic: String, payloadJson: String, targetDeviceId: String? = null): Boolean {
            val s = instance?.takeIf { it::unifiedControl.isInitialized && it.mqtt.isConnected() } ?: return false
            val cfg = s.configStore.current
            return s.unifiedControl.publishEncrypted("${HaMqttDiscovery.baseTopic(cfg.topicPrefix, targetDeviceId?.ifBlank { null } ?: cfg.deviceId)}/$subTopic", payloadJson)
        }
        fun requestWakeBurst(context: Context, durationMs: Long = MqttClientManager.DEFAULT_WAKE_BURST_MS) =
            instance?.takeIf { it::mqtt.isInitialized }?.mqtt?.requestWakeBurst(durationMs) ?: start(context, force = true)
        fun requestImmediateSync(): Boolean = instance?.let { s ->
            s.scope.launch { s.publishDiscoveryPayloads(); s.publishTelemetry(); s.refreshBridgeNotification() }; true
        } ?: false
        fun publishToTarget(targetDeviceId: String?, subTopic: String, payload: String): Boolean {
            val s = instance?.takeIf { it::mqtt.isInitialized && it.mqtt.isConnected() } ?: return false
            val targetId = targetDeviceId?.trim()?.ifBlank { null } ?: s.configStore.current.pairedTvDeviceId.trim().ifBlank { return false }
            return s.mqtt.publish("${HaMqttDiscovery.baseTopic(s.configStore.current.topicPrefix, targetId)}/$subTopic", payload, qos = 1, retained = false)
        }
        fun publishToPairedTv(subTopic: String, payload: String): Boolean = publishToTarget(null, subTopic, payload)
        fun dispatchLocalRemoteCommand(raw: String): Boolean { val s = instance ?: return false; s.scope.launch { s.handleRemoteCommand(raw) }; return true }
        fun dispatchLocalMediaCommand(raw: String): Boolean { val s = instance ?: return false; s.handleMediaCommand(raw); return true }
        fun dispatchNotifyAction(noticeId: String, actionId: String): Boolean = instance?.let { s ->
            if (actionId == "resume_now") LauncherNotificationListenerService.sendTransportCommand(s, "play")
            val cfg = s.configStore.current
            if (s::mqtt.isInitialized) s.mqtt.publish("${HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)}/notify/action", JSONObject().put("id", noticeId).put("action", actionId).toString())
            if (s::dualNotify.isInitialized) s.dualNotify.dismissById(noticeId)
            true
        } ?: false
        fun companionPairingJson(): JSONObject? = instance?.takeIf { it::companionServer.isInitialized }?.companionServer?.pairingSummaryJson()
        fun rotateCompanionPin(): JSONObject? = instance?.takeIf { it::companionServer.isInitialized }?.let { it.companionServer.auth.rotatePairingSession(); it.companionServer.pairingSummaryJson() }
        fun fleetUpdaterOrNull(): FleetUpdateOrchestrator? = instance?.takeIf { it::fleetUpdater.isInitialized }?.fleetUpdater
        fun remoteSettingsOrNull(): RemoteSettingsSyncBridge? = instance?.takeIf { it::remoteSettings.isInitialized }?.remoteSettings
        private const val NOTIF_ID = HaMqttBridgeNotificationHelper.NOTIF_ID
        private const val APP_PACKAGES_CACHE_TTL_MS = 5 * 60_000L
        const val ACTION_SET_BANNER = "de.faserf.launcher.SET_BANNER"
        const val ACTION_BACKUP_REQUEST = "de.faserf.launcher.BACKUP_REQUEST"
        const val ACTION_RESTORE_REQUEST = "de.faserf.launcher.RESTORE_REQUEST"
        fun isRunning(): Boolean = instance != null
        fun shouldRunOnDevice(context: Context): Boolean {
            if (context.packageManager.hasSystemFeature("android.software.leanback")) return true
            if (EcosystemConfigStore.readFastBootstrap(context).alwaysOnFleetBridge) return true
            val pairedCount = runCatching { de.faserf.hamqtt.companion.CompanionAuthStore(context).deviceCount() }.getOrDefault(0)
            if (pairedCount > 0) return true
            val cfg = runCatching { EcosystemConfigStore.get(context).current }.getOrNull() ?: return false
            return cfg.mqttHost.isNotBlank() || cfg.haUrl.isNotBlank()
        }

        fun start(context: Context, configPatchJson: String? = null, force: Boolean = false) {
            if (!force && !shouldRunOnDevice(context)) return
            if (instance != null && configPatchJson.isNullOrBlank()) return
            val intent = Intent(context, HaMqttBridgeService::class.java).apply {
                if (!configPatchJson.isNullOrBlank()) putExtra("config_patch_json", configPatchJson)
            }
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (err: Exception) {
                if (err is IllegalStateException || err is SecurityException || err is RuntimeException) {
                    de.faserf.common.FaserfLogger.w("BridgeService", "Deferred HaMqttBridgeService start: ${err.message}", err)
                } else throw err
            }
        }
    }
}
