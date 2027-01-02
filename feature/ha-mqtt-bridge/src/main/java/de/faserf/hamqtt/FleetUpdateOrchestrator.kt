// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.MqttClientManager
import de.faserf.hamqtt.updates.AndroidSystemUpdateProvider
import de.faserf.hamqtt.updates.AppsUpdateProvider
import de.faserf.hamqtt.updates.HomeAssistantNativeUpdateProvider
import de.faserf.hamqtt.updates.HomeAssistantUpdaterOptions
import de.faserf.hamqtt.updates.JellyfinNativeUpdateProvider
import de.faserf.hamqtt.updates.JellyfinUpdaterOptions
import de.faserf.hamqtt.updates.MorpheUpdateProvider
import de.faserf.plugin.LauncherPlugin
import de.faserf.plugin.PluginConfigStore
import de.faserf.plugin.PluginRegistry
import de.faserf.plugin.PluginUpdateActionResult
import de.faserf.updater.CustomUpdateSource
import de.faserf.updater.FleetUpdateSnapshot
import de.faserf.updater.ForgejoReleaseSource
import de.faserf.updater.HomeAssistantUpdateProvider
import de.faserf.updater.HybridStoreSource
import de.faserf.updater.InstalledAppSummary
import de.faserf.updater.InstalledPluginSnapshot
import de.faserf.updater.JellyfinServerEndpoint
import de.faserf.updater.LauncherSelfOtaProvider
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.MorpheBuildRunStatus
import de.faserf.updater.MorphePortalSource
import de.faserf.updater.PluginCatalogUpdateProvider
import de.faserf.updater.SelfOtaSnapshot
import de.faserf.updater.UpdateCacheStore
import de.faserf.updater.UpdateCategoryMeta
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateCheckContext
import de.faserf.updater.UpdateEngine
import de.faserf.updater.UpdateRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Centralized fleet-wide update orchestrator powered by repo-template's modular [UpdateEngine]
 * with 6 native `update-source-*` providers plus sandboxed JS plugin support and strict HA loop guards.
 */
class FleetUpdateOrchestrator(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val mqtt: MqttClientManager? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val http = BridgeHttpClient.newBuilder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val isTvDevice: Boolean
        get() = context.packageManager.hasSystemFeature("android.software.leanback")

    private val engine = UpdateEngine(scope)
    private val morpheSource by lazy { MorphePortalSource(http) }
    private val storeSource by lazy {
        HybridStoreSource(
            client = http,
            auroraDetailsResolver = { pkg -> auroraDetailsResolver?.invoke(pkg) },
        )
    }
    private val installedAppScanner by lazy { InstalledAppUpdateScanner(context, configStore, storeSource) }
    private val sysUpdater by lazy { SystemAndPlayUpdater(context, configStore, adb, http) { engine.upsertItem(it) } }
    private val apkInstaller by lazy {
        FleetApkInstaller(context, configStore, adb, http) {
            engine.upsertItem(it)
            publishLocalSnapshot()
        }
    }
    private val checkers by lazy {
        val ver = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "0.0.0" }.getOrDefault("0.0.0")
        FleetUpdateCheckers(
            context = context,
            configStore = configStore,
            updateRepo = UpdateRepository(UpdateCacheStore(context), http, context.packageName, ver),
            forgejoSource = ForgejoReleaseSource(http),
            morpheSource = morpheSource,
            storeSource = storeSource,
            isTvDevice = isTvDevice,
            http = http,
        )
    }

    val haClient by lazy { HaFleetUpdateClient(configStore, http) }

    private val remoteSnapshots = ConcurrentHashMap<String, FleetUpdateSnapshot>()
    private val _morpheLastRun = MutableStateFlow<MorpheBuildRunStatus?>(null)
    val morpheLastRun: StateFlow<MorpheBuildRunStatus?> = _morpheLastRun.asStateFlow()

    var haOptionsProvider: () -> HomeAssistantUpdaterOptions = { HomeAssistantUpdaterOptions() }
    var jellyfinOptionsProvider: () -> JellyfinUpdaterOptions = { JellyfinUpdaterOptions() }
    var jellyfinServersProvider: () -> List<JellyfinServerEndpoint> = { emptyList() }

    val allItems: StateFlow<List<ManagedUpdateItem>> get() = engine.allItems
    val categories: StateFlow<List<UpdateCategoryMeta>> get() = engine.categories
    val isChecking: StateFlow<Boolean> get() = engine.isChecking

    var onLocalItemChanged: ((ManagedUpdateItem) -> Unit)?
        get() = engine.onItemChanged
        set(value) { engine.onItemChanged = value }

    init {
        engine.registerProvider(
            LauncherSelfOtaProvider(
                title = "Smart Home Launcher",
                subtitle = "Self-update from GitHub Releases",
                checkSelfOta = { ctx ->
                    val item = checkers.checkLauncherSelf(ctx.channel)
                    val effectiveChannel = if (de.faserf.updater.UpdatePreferencesStore.isPrereleaseVersion(item.installedVersion)) {
                        UpdateChannel.DEV
                    } else {
                        ctx.channel
                    }
                    SelfOtaSnapshot(
                        installedVersion = item.installedVersion,
                        latestVersion = item.latestVersion,
                        channel = effectiveChannel,
                        releaseNotes = item.changelogMarkdown,
                        releaseUrl = item.releaseUrl,
                        downloadUrl = item.downloadUrl,
                        sha256 = item.sha256,
                        assetSizeBytes = item.assetSizeBytes,
                        skippedVersion = item.skippedVersion,
                        hasUpdate = item.hasUpdate,
                        phase = item.phase,
                        progressPct = item.progressPct,
                        error = item.error,
                        sourceLabel = item.sourceLabel.ifBlank { "GitHub Releases" },
                        sourceRef = configStore.current.launcherRepo,
                    )
                },
                onInstall = { item, _, _ ->
                    if (item.downloadUrl.isBlank()) {
                        PluginUpdateActionResult(ok = false, error = "No download URL available")
                    } else {
                        apkInstaller.downloadAndInstall(item)
                        PluginUpdateActionResult(ok = true, message = "Started launcher OTA install")
                    }
                },
                onSkip = { item ->
                    engine.skip(item)
                    PluginUpdateActionResult(ok = true, message = "Skipped ${item.latestVersion}")
                },
                onClearSkip = { item ->
                    engine.clearSkip(item)
                    PluginUpdateActionResult(ok = true, message = "Cleared skip for ${item.title}")
                },
            ),
        )
        engine.registerProvider(
            PluginCatalogUpdateProvider(
                checkCatalog = { ctx ->
                    val reg = globalPluginRegistryProvider?.invoke()
                    val cfgStore = globalPluginConfigStoreProvider?.invoke()
                    if (reg != null && cfgStore != null) {
                        val lookup = globalPluginLatestLookup
                        reg.list()
                            .filter { cfgStore.load(it.manifest).installed }
                            .map { plugin ->
                                val m = plugin.manifest
                                val remote = lookup?.invoke(m.slug, ctx)
                                InstalledPluginSnapshot(
                                    slug = m.slug,
                                    name = m.name,
                                    installedVersion = m.version,
                                    latestVersion = remote?.latestVersion,
                                    subtitle = remote?.subtitle?.ifBlank { m.description } ?: m.description,
                                    releaseUrl = remote?.releaseUrl?.ifBlank { m.url } ?: m.url,
                                    downloadUrl = remote?.downloadUrl.orEmpty(),
                                    sha256 = remote?.sha256.orEmpty(),
                                    changelogMarkdown = remote?.changelogMarkdown.orEmpty(),
                                    iconUrl = remote?.iconUrl.orEmpty(),
                                    isBuiltin = m.builtin,
                                    metadata = remote?.metadata.orEmpty(),
                                )
                            }
                    } else {
                        val hubItem = sysUpdater.checkLauncherPlugins()
                        if (hubItem.error.isBlank() && hubItem.installedVersion.isNotBlank()) {
                            listOf(
                                InstalledPluginSnapshot(
                                    slug = "media_hub_plugins",
                                    name = hubItem.title,
                                    installedVersion = hubItem.installedVersion,
                                    latestVersion = if (hubItem.hasUpdate) hubItem.latestVersion else null,
                                    subtitle = hubItem.subtitle,
                                ),
                            )
                        } else emptyList()
                    }
                },
                onInstall = { item, backup, version ->
                    val cb = globalPluginInstallCallback
                    if (cb != null) cb(item, backup, version)
                    else {
                        sysUpdater.triggerLauncherPluginsUpdate(item)
                        PluginUpdateActionResult(ok = true, message = "Triggered launcher plugins sync")
                    }
                },
            ),
        )
        engine.registerProvider(
            AppsUpdateProvider(configStore, checkers, apkInstaller, installedAppScanner) { installedAppSummaries() },
        )
        engine.registerProvider(
            MorpheUpdateProvider(
                configStore = configStore,
                checkers = checkers,
                morpheSource = morpheSource,
                apkInstaller = apkInstaller,
                installedAppsProvider = { installedAppSummaries() },
                onRunStatus = { _morpheLastRun.value = it },
            ),
        )
        engine.registerProvider(
            HomeAssistantNativeUpdateProvider.create(
                configStore = configStore,
                http = http,
                excludedDeviceIdsProvider = { remoteSnapshots.keys + configStore.current.deviceId },
                optionsProvider = { haOptionsProvider() },
            ),
        )
        engine.registerProvider(
            JellyfinNativeUpdateProvider.create(
                configStore = configStore,
                http = http,
                serversProvider = { jellyfinServersProvider().ifEmpty { globalJellyfinServersProvider() } },
                optionsProvider = { jellyfinOptionsProvider() },
            ),
        )
    }

    /** Exposes the underlying [UpdateEngine] for embedding inside [de.faserf.pluginhub.UnifiedPluginAndUpdateHub]. */
    fun updateEngine(): UpdateEngine = engine

    /** Registers a live [PluginCatalogUpdateProvider] backed by the host's [PluginRegistry] and [PluginConfigStore]. */
    fun bindPluginCatalog(
        registry: PluginRegistry,
        configStore: PluginConfigStore,
        latestLookup: suspend (slug: String, context: UpdateCheckContext) -> InstalledPluginSnapshot? = { _, _ -> null },
        onInstall: suspend (ManagedUpdateItem, Boolean?, String?) -> PluginUpdateActionResult = { item, _, _ ->
            sysUpdater.triggerLauncherPluginsUpdate(item)
            PluginUpdateActionResult(ok = true, message = "Triggered plugin update for ${item.title}")
        },
    ) {
        engine.registerProvider(
            PluginCatalogUpdateProvider.fromRegistry(
                registry = registry,
                configStore = configStore,
                latestLookup = latestLookup,
                onInstall = onInstall,
            ),
        )
    }

    /** Registers any external/sandboxed JS [LauncherPlugin] declaring the `update_source` facet. */
    fun registerPlugin(plugin: LauncherPlugin, enabled: Boolean = true): Boolean =
        engine.registerPluginProvider(plugin, enabled = enabled)

    fun setProviderEnabled(providerId: String, enabled: Boolean) =
        engine.setProviderEnabled(providerId, enabled)

    /** Loop-safe snapshot of local non-HA update items for Companion/MQTT/HA export. */
    fun localItemsSnapshot(): List<ManagedUpdateItem> = engine.exportableItemsSnapshot()

    fun installedAppSummaries(): List<InstalledAppSummary> = runCatching {
        val pm = context.packageManager
        pm.getInstalledPackages(0).mapNotNull { info ->
            val appInfo = info.applicationInfo ?: return@mapNotNull null
            val vCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
            InstalledAppSummary(info.packageName, pm.getApplicationLabel(appInfo).toString(), info.versionName.orEmpty(), vCode)
        }
    }.getOrDefault(emptyList())

    fun registerMqttSync() {
        val mqttClient = mqtt ?: return
        val cfg = configStore.current
        val prefix = cfg.topicPrefix.trim('/')
        mqttClient.registerHandler("$prefix/+/updates/snapshot") { topic, payload ->
            val senderId = topic.removePrefix("$prefix/").substringBefore('/')
            if (senderId.isBlank() || senderId == configStore.current.deviceId) return@registerHandler
            runCatching {
                val snap = FleetUpdateSnapshot.fromJson(JSONObject(payload))
                remoteSnapshots[snap.deviceId] = snap
                snap.morpheLastRun?.let { if (_morpheLastRun.value == null) _morpheLastRun.value = it }
                engine.setExternalItems("mqtt:${snap.deviceId}", snap.items.filterNot { it.isHomeAssistantOrigin() })
            }
        }
        mqttClient.registerHandler("$prefix/fleet/updates/custom_sources") { _, payload ->
            val decoded = CustomUpdateSource.decodeList(payload)
            if (decoded.isNotEmpty() || payload.trim() == "[]") {
                configStore.update { it.copy(customUpdateSourcesJson = CustomUpdateSource.encodeList(decoded)) }
            }
        }
        mqttClient.registerHandler("$prefix/${cfg.deviceId}/update/+/cmd") { topic, payload ->
            val targetId = topic.split('/').dropLast(1).lastOrNull() ?: return@registerHandler
            val cmd = runCatching { JSONObject(payload).optString("action", payload) }.getOrDefault(payload).uppercase()
            scope.launch {
                when (cmd) {
                    "CHECK", "CHECK_ALL" -> checkAll()
                    "MORPHE_REBUILD" -> triggerMorpheRebuild()
                    "UPDATE_ALL" -> localItemsSnapshot().filter { it.isDetected() && it.hasUpdate }.forEach { runUpdate(it) }
                    "INSTALL", "UPDATE" -> localItemsSnapshot().firstOrNull { it.id == targetId }?.let { runUpdate(it) }
                    else -> Unit
                }
            }
        }
    }

    suspend fun checkAll(): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val installedVersion = runCatching {
            context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
        }.getOrDefault("")
        val effectiveChannel = if (de.faserf.updater.UpdatePreferencesStore.isPrereleaseVersion(installedVersion)) {
            UpdateChannel.DEV
        } else {
            UpdateChannel.fromWire(cfg.updateChannel)
        }
        val ctx = UpdateCheckContext(
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            devicePlatform = if (isTvDevice) "android-tv" else "android",
            channel = effectiveChannel,
            force = true,
            excludedDeviceIds = remoteSnapshots.keys + cfg.deviceId,
        )
        val items = engine.checkAll(ctx)
        publishLocalSnapshot()
        items
    }

    suspend fun runUpdate(item: ManagedUpdateItem, backup: Boolean? = null, version: String? = null): PluginUpdateActionResult {
        val cfg = configStore.current
        if (!item.isHomeAssistantOrigin() && item.deviceId != cfg.deviceId && remoteSnapshots.containsKey(item.deviceId)) {
            mqtt?.publish(
                "${cfg.topicPrefix.trim('/')}/${item.deviceId}/update/${item.id}/cmd",
                JSONObject().put("action", "INSTALL").toString(),
            )
            return PluginUpdateActionResult(ok = true, message = "Dispatched to remote device ${item.deviceId}")
        }
        return engine.install(item, backup = backup, version = version)
    }

    /**
     * Silently downloads and installs eligible local APK updates (Morphe apps, Morphe Manager,
     * MicroG RE, GitHub/Forgejo/F-Droid APKs with direct download URLs) when a privileged
     * silent installer backend (Loopback ADB / Shizuku / Root) is active.
     */
    suspend fun autoInstallEligibleUpdates(
        items: List<ManagedUpdateItem>,
        silentOnly: Boolean = true,
    ): List<ManagedUpdateItem> = withContext(Dispatchers.IO) {
        val cfg = configStore.current
        val eligibleKinds = setOf(
            de.faserf.updater.UpdateTargetKind.MORPHE_APP,
            de.faserf.updater.UpdateTargetKind.GITHUB_APP,
            de.faserf.updater.UpdateTargetKind.FORGEJO_APP,
            de.faserf.updater.UpdateTargetKind.STORE_APP,
        )
        val candidates = items.filter { item ->
            item.isDetected() &&
                item.hasUpdate &&
                item.deviceId == cfg.deviceId &&
                item.kind in eligibleKinds &&
                item.downloadUrl.isNotBlank() &&
                item.skippedVersion != item.latestVersion
        }
        val installed = mutableListOf<ManagedUpdateItem>()
        for (item in candidates) {
            if (apkInstaller.downloadAndInstallWithResult(item, silentOnly = silentOnly)) {
                installed += item
            }
        }
        if (installed.isNotEmpty()) publishLocalSnapshot()
        installed
    }

    suspend fun skipItem(item: ManagedUpdateItem) { engine.skip(item) }
    suspend fun clearSkipItem(item: ManagedUpdateItem) { engine.clearSkip(item) }
    suspend fun refreshItem(item: ManagedUpdateItem): ManagedUpdateItem? = engine.refreshItem(item)
    suspend fun loadReleaseNotes(item: ManagedUpdateItem): String? = engine.fetchReleaseNotes(item)

    suspend fun triggerMorpheRebuild() {
        engine.executeProviderAction("update-source-morphe", "rebuild")
    }

    fun addAndSyncCustomSource(source: CustomUpdateSource) {
        val cur = CustomUpdateSource.decodeList(configStore.current.customUpdateSourcesJson)
        val encoded = CustomUpdateSource.encodeList(cur.filterNot { it.id == source.id } + source)
        configStore.update { it.copy(customUpdateSourcesJson = encoded) }
        mqtt?.publish("${configStore.current.topicPrefix.trim('/')}/fleet/updates/custom_sources", encoded, retained = true)
    }

    private fun publishLocalSnapshot() {
        val mqttClient = mqtt ?: return
        val cfg = configStore.current
        val exportable = localItemsSnapshot().filterNot {
            it.providerId == HomeAssistantUpdateProvider.PROVIDER_ID || it.isHomeAssistantOrigin()
        }
        val snap = FleetUpdateSnapshot(
            deviceId = cfg.deviceId,
            deviceName = cfg.deviceName,
            devicePlatform = if (isTvDevice) "android-tv" else "android",
            updatedAtMs = System.currentTimeMillis(),
            items = exportable,
            morpheLastRun = _morpheLastRun.value,
        )
        mqttClient.publish("${cfg.topicPrefix.trim('/')}/${cfg.deviceId}/updates/snapshot", snap.toJson().toString(), retained = true)
    }

    companion object {
        /**
         * Optional universal Aurora / gplayapi details resolver registered by the host app.
         * Enables region-aware Play Store update checks & downloads for ANY `STORE_APP` target
         * when APKMirror/F-Droid cannot supply a direct artifact.
         */
        @Volatile
        var auroraDetailsResolver: (suspend (packageName: String) -> de.faserf.updater.StoreLookupResult?)? = null

        @Volatile
        private var standaloneInstance: FleetUpdateOrchestrator? = null

        /**
         * Returns the live [HaMqttBridgeService] orchestrator when running, or a process-wide
         * standalone instance so the Central Updater and background worker ALWAYS work on Phone
         * even when HA MQTT Bridge is disabled.
         */
        fun getOrCreate(context: Context): FleetUpdateOrchestrator {
            HaMqttBridgeService.fleetUpdaterOrNull()?.let { return it }
            standaloneInstance?.let { return it }
            return synchronized(this) {
                HaMqttBridgeService.fleetUpdaterOrNull()?.let { return@synchronized it }
                standaloneInstance ?: run {
                    val appCtx = context.applicationContext
                    FleetUpdateOrchestrator(
                        context = appCtx,
                        configStore = EcosystemConfigStore.get(appCtx),
                        adb = LoopbackAdbClient(java.io.File(appCtx.filesDir, "adb")),
                        mqtt = null,
                    ).also { standaloneInstance = it }
                }
            }
        }

        @Volatile
        var globalJellyfinServersProvider: () -> List<JellyfinServerEndpoint> = { emptyList() }

        @Volatile
        var globalPluginRegistryProvider: (() -> PluginRegistry?)? = null

        @Volatile
        var globalPluginConfigStoreProvider: (() -> PluginConfigStore?)? = null

        @Volatile
        var globalPluginLatestLookup: (suspend (slug: String, context: UpdateCheckContext) -> InstalledPluginSnapshot?)? = null

        @Volatile
        var globalPluginInstallCallback: (suspend (ManagedUpdateItem, Boolean?, String?) -> PluginUpdateActionResult)? = null
    }
}
