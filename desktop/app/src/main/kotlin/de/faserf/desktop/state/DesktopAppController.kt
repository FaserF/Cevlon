package de.faserf.desktop.state

import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.model.CastItem
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.ambilight.SpatialHaLightClient
import de.faserf.desktop.DesktopDownloads
import de.faserf.desktop.DesktopDiscordRpc
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.DesktopMpvHost
import de.faserf.desktop.windows.WindowsSmtcBridge
import de.faserf.desktop.ambilight.DesktopAmbilightConfig
import de.faserf.desktop.ambilight.DesktopAmbilightController
import de.faserf.desktop.ambilight.DesktopCaptureMode
import de.faserf.desktop.companion.DesktopCompanionServer
import de.faserf.desktop.companion.DesktopHaSyncClient
import de.faserf.desktop.omnidesk.OmniDeskClient
import de.faserf.desktop.omnidesk.OmniDeskSidecarManager
import de.faserf.desktop.omnidesk.OmniDeskStatus
import de.faserf.desktop.phonelink.DesktopPhoneLinkClient
import de.faserf.desktop.relay.DesktopMqttConfig
import de.faserf.desktop.relay.DesktopRelayClient
import de.faserf.desktop.secrets.launcherSecretStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONObject
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.windows.DisplayRecovery
import de.faserf.desktop.windows.LauncherWindowsSupport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.Closeable

/** Unified state coordinator for the Cevlon Compose Desktop Super-App. */
class DesktopAppController(
    internal val settingsStore: DesktopSettingsStore = DesktopSettingsStore(),
    private val http: OkHttpClient = OkHttpClient(),
) : Closeable {
    internal val controllerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scope get() = controllerScope
    val musicApi = DesktopMusicApi(http)
    val musicProApi = DesktopMusicProApi(http)
    val tvRemote = DesktopTvCompanionClient(http)
    val downloads = DesktopDownloads()
    val downloadQueue = DesktopDownloadQueue(downloads, http)
    val mpvHost = DesktopMpvHost.fromBundledLibrary()
    val discordRpc = DesktopDiscordRpc()
    @Volatile internal var activeVideoHwnd: Long = 0L
    val smtcBridge = WindowsSmtcBridge(
        onPlayPause = { togglePause() },
        onNext = { musicController.next() },
        onPrevious = { musicController.previous() },
        onStop = { stopPlayback() },
        onSeekMs = { ms -> seekAbsolute(ms / 1000.0) },
    )
    val musicController: DesktopMusicController by lazy { createSharedMusicController() }
    val trackMemory = settingsStore.loadTrackMemory()
    private val initialPrefs = settingsStore.loadPreferences()
    private val initialVault = settingsStore.loadVault()
    internal val _state = MutableStateFlow(DesktopUiState(preferences = initialPrefs, vault = initialVault))
    val state: StateFlow<DesktopUiState> = _state.asStateFlow()
    val pluginHost = DesktopPluginHost()
    val pwaLauncher = DesktopPwaLauncher()
    val switchCraft = DesktopSwitchCraftController(
        http = http,
        hubBaseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        hubTokenProvider = { getSecret("launcher_bearer_token") },
    )
    val nexScore = DesktopNexScoreController(
        http = http,
        hubBaseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        hubTokenProvider = { getSecret("launcher_bearer_token") },
    )
    val relayClient = DesktopRelayClient(
        http = http,
        onSwitchCraftRelay = { a, p -> if (System.getProperty("os.name").orEmpty().startsWith("Windows", true)) switchCraft.handleRelayAction(a, p) else JSONObject().put("ok", false).put("error", "SwitchCraft is Windows-only") },
    )
    internal val secretStore = launcherSecretStore()
    internal val secretCache = ConcurrentHashMap<String, String>()
    private val _secretsVersion = MutableStateFlow(0)
    val secretsVersion: StateFlow<Int> = _secretsVersion.asStateFlow()
    internal fun bumpSecretsVersion() { _secretsVersion.value++ }
    val okHttpClient: OkHttpClient get() = http
    val dnd = de.faserf.desktop.dnd.DesktopDndCoordinator(
        http = http,
        hubBaseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        hubTokenProvider = { getSecret("launcher_bearer_token") },
        optedOutProvider = { _state.value.preferences.dndOptOut },
        syncEnabledProvider = { _state.value.preferences.dndSyncWithHub },
        respectOsDndProvider = { _state.value.preferences.respectFocusAssist },
    )
    @Volatile var onTrayNotification: ((String, String) -> Unit)? = null
    val phoneLink = DesktopPhoneLinkClient(
        http = http,
        hubUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        hubTokenProvider = { getSecret("launcher_bearer_token") },
        secretGetter = { key -> getSecret(key) },
        secretSetter = { key, value ->
            scope.launch { runCatching { secretStore.put(key, value.toByteArray(Charsets.UTF_8)) } }
        },
        onToastNotify = { title, body ->
            if (!dnd.shouldSuppressNotification()) onTrayNotification?.invoke(title, body)
        },
    )
    val hubApi = DesktopHubApiClient(
        http = http,
        baseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
        tokenProvider = { getSecret("launcher_bearer_token") },
    )
    val autoBackup = DesktopAutoBackupScheduler()
    val offlineSyncVault = DesktopOfflineSyncVault()
    val wellbeing = createDesktopWellbeingCoordinator(this)
    val updateManager: de.faserf.desktop.updates.DesktopUpdateManager by lazy {
        de.faserf.desktop.updates.DesktopUpdateManager(
            scope = scope,
            http = http,
            preferencesProvider = { _state.value.preferences },
            onUpdatePreferences = { block -> updatePreferences(block) },
            isPlaybackActive = { _state.value.playback != null || musicController.state.value.isPlaying },
            onNotifyToast = { title, body -> onTrayNotification?.invoke(title, body) },
        )
    }
    val unifiedUpdateEngine: de.faserf.desktop.updates.DesktopUnifiedUpdateEngine by lazy {
        de.faserf.desktop.updates.DesktopUnifiedUpdateEngine(
            http = http,
            updateManager = updateManager,
            pluginHost = pluginHost,
            prefsProvider = { _state.value.preferences },
            tokenProvider = { getSecret("launcher_bearer_token") },
        )
    }
    val videoController: DesktopVideoController by lazy { createVideoController(http, scope) }

    val haLightClient = SpatialHaLightClient(
        authProvider = {
            val url = _state.value.preferences.haUrl
            val tok = getSecret("ha_access_token")
            if (url.isNotBlank() && tok.isNotBlank()) url to tok else null
        },
        http = http,
        onWarn = { msg -> DesktopLog.w(TAG) { msg } },
    )
    val omnideskSidecar = OmniDeskSidecarManager(port = initialPrefs.omnideskPort)
    val omnideskClient = OmniDeskClient(
        baseUrlProvider = { "http://127.0.0.1:${_state.value.preferences.omnideskPort}" },
        tokenProvider = { getSecret("omnidesk_api_token") },
        http = http,
    )
    val roomAmbilight = DesktopAmbilightController(
        haClient = haLightClient,
        isMediaPlaying = { _state.value.playback?.paused == false },
    )
    private val _omnideskStatus = MutableStateFlow(OmniDeskStatus())
    val omnideskStatus: StateFlow<OmniDeskStatus> = _omnideskStatus.asStateFlow()
    private var companionServer: DesktopCompanionServer? = null
    val haSyncClient = DesktopHaSyncClient(
        http = http,
        onConnectedChanged = { connected -> companionServer?.nativeHaConnected = connected },
        onNotifyCommand = { payload ->
            val title = payload.optString("title").ifBlank { "Home Assistant" }
            val body = payload.optString("message").ifBlank { payload.optString("body") }
            if (title.isNotBlank() || body.isNotBlank()) {
                onTrayNotification?.invoke(title, body)
            }
        },
    )

    val cast: DesktopCastCoordinator = DesktopCastCoordinator(
        receiverName = initialPrefs.receiverName,
        onRemoteCommand = { handleIncomingCastCommandFull(it) },
    )
    val clipboardSync = createDesktopClipboardSync(scope, initialPrefs.receiverName, http)
    val universalHandoff = createDesktopUniversalHandoff(initialPrefs.receiverName, http)
    val sharedSessionHost: DesktopSharedSessionHost by lazy {
        DesktopSharedSessionHost(
            hostDeviceId = DesktopDeviceMeshFactory.deviceIdFromName(initialPrefs.receiverName),
            hostName = initialPrefs.receiverName,
            baseUrlProvider = { _state.value.preferences.resolvedMediaHubBaseUrl },
            tokenProvider = { getSecret("launcher_bearer_token") },
        )
    }
    val deviceMeshBridge: DesktopDeviceMeshBridge by lazy {
        DesktopDeviceMeshBridge(
            localDeviceId = DesktopDeviceMeshFactory.deviceIdFromName(initialPrefs.receiverName),
            musicController = musicController,
            onNavigateRoute = { navigate(it) },
            onPlayVideo = { title, url, startSec -> playVideo(title, url, startSec) },
            onApplyClipboard = { text, src -> clipboardSync.applyRemoteText(text, src) },
            onJoinTogether = { roomId, kind, itemId, startMs ->
                universalHandoff.handleIncomingTogetherJoin(roomId, kind, itemId, startMs)
            },
            onToast = { msg -> _state.update { it.copy(toast = msg) } },
        )
    }
    val deviceMeshManager: de.faserf.mesh.DeviceMeshSessionManager by lazy {
        DesktopDeviceMeshFactory.createSessionManager(
            localName = initialPrefs.receiverName,
            haSyncClient = haSyncClient,
            scope = scope,
            companionUrlLookup = { targetId -> deviceMeshManager.companionUrlFor(targetId) },
            companionTokenLookup = { getSecret("ha_access_token") },
        )
    }

    fun openHandoff(payload: UniversalHandoffPayload? = null) = universalHandoff.openModal(payload)

    private val started = java.util.concurrent.atomic.AtomicBoolean(false)

    fun start(initialDeepLink: String? = null) {
        if (!started.compareAndSet(false, true)) {
            if (!initialDeepLink.isNullOrBlank()) handleDeepLink(initialDeepLink)
            return
        }
        val prefs = _state.value.preferences
        warmKnownSecretsAsync()
        pluginHost.initialize(prefs, ::updatePreferences, ::saveSecret)
        cast.start()
        universalHandoff.start()
        DesktopDeviceMeshFactory.bindHaSync(haSyncClient, deviceMeshBridge)
        scope.launch {
            musicController.state.collect { _ ->
                deviceMeshBridge.currentActivity()?.let { act ->
                    deviceMeshManager.reportLocalActivity(act)
                }
            }
        }
        clipboardSync.setEnabled(true)
        roomAmbilight.updateConfig(
            DesktopAmbilightConfig(
                enabled = false,
                roomProfile = prefs.lightingRoomProfile,
                lampsJson = prefs.lightingLampsJson,
                monitorIndex = prefs.lightingMonitorIndex,
                captureMode = DesktopCaptureMode.fromId(prefs.lightingCaptureMode),
                dynamicBrightness = prefs.lightingDynamicBrightness,
                nightMaxBrightness = prefs.lightingNightMaxBrightness,
                autoTurnOnDark = prefs.lightingAutoTurnOnDark,
            ),
        )
        if (prefs.omnideskEnabled && pluginHost.isPluginActive("omnidesk-peripherals")) {
            scope.launch { omnideskSidecar.ensureStarted(); refreshOmniDeskStatus() }
        }
        if (pluginHost.isPluginActive("switchcraft")) switchCraft.startAgentLoop(scope)
        scope.launch { reconnectRelay() }
        scope.launch { pollPlaybackLoopImpl() }
        if (prefs.companionEnabled) startCompanionServer(prefs)
        scope.launch(Dispatchers.IO) {
            val haSecret = getSecretAsync("ha_device_secret")
            val haTok = getSecretAsync("ha_access_token")
            if (prefs.haUrl.isNotBlank() && haTok.isNotBlank() && haSecret.isNotBlank()) {
                val idPrefix = if (de.faserf.desktop.linux.LinuxPlatform.isLinux()) "linux" else "windows"
                val devId = "$idPrefix-${prefs.receiverName.lowercase().replace(Regex("[^a-z0-9]+"), "-")}"
                haSyncClient.connect(prefs.haUrl, haTok, devId, haSecret)
            }
        }
        if (!initialDeepLink.isNullOrBlank()) handleDeepLink(initialDeepLink)
        refreshActiveServer()
        updateManager.start()
        startWave4Services()
    }

    suspend fun reconnectRelay() {
        val prefs = _state.value.preferences
        val mqttPw = getSecret("mqtt_password")
        val hubTok = getSecret("launcher_bearer_token")
        relayClient.connect(
            mqttConfig = DesktopMqttConfig(
                host = prefs.mqttHost,
                port = prefs.mqttPort,
                username = prefs.mqttUsername,
                password = mqttPw,
                useTls = prefs.mqttUseTls,
                topicPrefix = prefs.mqttTopicPrefix,
            ),
            hubUrl = prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl },
            hubToken = hubTok,
        )
    }

    fun getSecret(key: String): String {
        val cached = secretCache[key]
        if (cached != null) return cached
        requestSecretWarm(key)
        return ""
    }

    fun saveSecret(key: String, value: String) = persistSecretAsync(key, value)

    fun saveHaToken(token: String) = saveSecret("ha_access_token", token)

    fun refreshOmniDeskStatus() {
        scope.launch { _omnideskStatus.value = omnideskClient.fetchFullStatus() }
    }

    fun dispatchOmniDeskCommand(action: String, params: JSONObject): JSONObject =
        executeOmniDeskCommand(action, params)

    private fun startCompanionServer(prefs: DesktopPreferences) {
        companionServer = DesktopDeviceMeshFactory.bindCompanionServer(
            createCompanionServer(prefs), deviceMeshBridge,
        ).startSafely()
    }

    fun navigate(route: DesktopRoute) { _state.update { it.copy(route = route) } }
    fun toggleCastSheet(visible: Boolean) { _state.update { it.copy(showCastSheet = visible) } }
    fun toggleQuickSearch(visible: Boolean) { _state.update { it.copy(showQuickSearch = visible) } }
    fun removeFromQueue(track: DesktopMusicTrack) { _state.update { it.copy(musicQueue = it.musicQueue.filterNot { q -> q.id == track.id && q.provider == track.provider }) } }
    fun clearQueue() { _state.update { it.copy(musicQueue = emptyList()) } }

    fun cycleShaderPreset() {
        val all = ShaderPreset.entries
        val cur = _state.value.preferences.cinema.shaderPreset
        val next = all[(all.indexOf(cur) + 1) % all.size]
        updateCinemaSettings { it.copy(shaderPreset = next) }
        _state.update { s -> s.copy(playback = s.playback?.copy(shaderPreset = next)) }
    }

    fun toggleHdrOutput() {
        val cur = _state.value.preferences.cinema
        val nextEnabled = !(!cur.hdrToSdrToneMapping && cur.dolbyVisionEnabled)
        updateCinemaSettings { it.copy(dolbyVisionEnabled = nextEnabled, hdrToSdrToneMapping = !nextEnabled) }
        mpvHost.setHdrOutput(nextEnabled) {}
        _state.update { s -> s.copy(playback = s.playback?.copy(hdrActive = nextEnabled)) }
    }

    fun toggleAudioPassthrough() {
        val next = !_state.value.preferences.cinema.audioPassthroughEnabled
        updateCinemaSettings { it.copy(audioPassthroughEnabled = next) }
        mpvHost.setAudioPassthrough(next)
        _state.update { s -> s.copy(playback = s.playback?.copy(passthroughActive = next)) }
    }

    fun toggleForceTvMode() = setUiMode(if (_state.value.preferences.uiMode == "tv" || _state.value.preferences.forceTvMode) de.faserf.tvshell.AdaptiveUiMode.DESKTOP else de.faserf.tvshell.AdaptiveUiMode.TV)
    fun setUiMode(mode: de.faserf.tvshell.AdaptiveUiMode) = updatePreferences { it.copy(uiMode = mode.wire, forceTvMode = mode == de.faserf.tvshell.AdaptiveUiMode.TV) }
    @Volatile var linuxTvRuntime: de.faserf.desktop.linux.LinuxTvRuntime? = null
    @Volatile var isTvOsSession: Boolean = false
    @Volatile var onTvRemoteAction: ((de.faserf.tvshell.TvRemoteAction) -> Boolean)? = null

    fun updateCinemaSettings(transform: (CinemaSettings) -> CinemaSettings) {
        updatePreferences { prefs -> prefs.copy(cinema = transform(prefs.cinema).normalized()) }
    }

    fun updatePreferences(transform: (DesktopPreferences) -> DesktopPreferences) {
        val next = transform(_state.value.preferences)
        settingsStore.savePreferences(next)
        _state.update { it.copy(preferences = next) }
        next.resolvedMediaHubBaseUrl.takeIf { it.isNotBlank() }?.let { musicController.configureServer(it, getSecret("launcher_bearer_token")) }
    }

    fun addOrUpdateServer(config: MediaServerConfig, setActive: Boolean = true) {
        val nextVault = _state.value.vault.upsert(config, setActive = setActive)
        settingsStore.saveVault(nextVault)
        _state.update { it.copy(vault = nextVault, toast = "Saved server '${config.name}'") }
        if (setActive) refreshActiveServer()
    }

    fun selectActiveServer(serverId: String) {
        val nextVault = _state.value.vault.withActiveServer(serverId)
        settingsStore.saveVault(nextVault)
        _state.update { it.copy(vault = nextVault) }
        refreshActiveServer()
    }

    fun refreshActiveServer() {
        val server = _state.value.vault.activeServer ?: return
        if (!server.isAuthenticated) return
        scope.launch {
            _state.update { it.copy(isLoading = true) }
            try {
                val client = MediaServerApiClient(server, http)
                val items = client.browse.getContinueWatching(limit = 24)
                _state.update { it.copy(cinemaItems = items, isLoading = false) }
            } catch (e: Exception) {
                DesktopLog.w(TAG, e) { "Could not refresh server '${server.name}'" }
                _state.update { it.copy(isLoading = false, toast = "Server refresh failed: ${e.message}") }
            }
        }
    }

    fun searchMusic(query: String, provider: DesktopMusicProvider = _state.value.selectedMusicProvider) {
        _state.update { it.copy(searchQuery = query, selectedMusicProvider = provider) }
        val baseUrl = _state.value.preferences.resolvedMediaHubBaseUrl
        if (baseUrl.isBlank()) return
        scope.launch {
            try {
                val tracks = musicApi.search(baseUrl, query, provider)
                _state.update { it.copy(musicTracks = tracks) }
            } catch (e: Exception) {
                DesktopLog.w(TAG, e) { "Native music search failed" }
                _state.update { it.copy(toast = "Music search failed: ${e.message}") }
            }
        }
    }

    fun selectMusicProvider(provider: DesktopMusicProvider) {
        _state.update { it.copy(selectedMusicProvider = provider) }
        val query = _state.value.searchQuery
        if (query.isNotBlank()) searchMusic(query, provider)
    }

    fun playMusicTrack(track: DesktopMusicTrack, startSeconds: Double = 0.0) =
        playMusicTrackImpl(track, startSeconds)

    fun playVideo(
        title: String,
        streamUrl: String,
        startSeconds: Double = 0.0,
        tokenHeader: String? = null,
        audioStreamIndex: Int? = null,
        subtitleStreamIndex: Int? = null,
        extraHeaders: Map<String, String> = emptyMap(),
        playbackSpeed: Double = 1.0,
        preservePitch: Boolean = true,
        audioLanguage: String? = null,
        statsForNerds: Boolean = false,
        sponsorSegments: List<DesktopSponsorSegment> = emptyList(),
        audioStreamUrl: String? = null,
        mediaItemId: String? = null,
        videoId: String? = null,
        qualityPreset: String = "original",
        audioOnly: Boolean = false,
    ) = playVideoImpl(
        title, streamUrl, startSeconds, tokenHeader, audioStreamIndex, subtitleStreamIndex, extraHeaders,
        playbackSpeed, preservePitch, audioLanguage, statsForNerds, sponsorSegments, audioStreamUrl,
        mediaItemId, videoId, qualityPreset, audioOnly,
    )

    fun castCurrentMusicQueue() = castCurrentMusicQueueImpl()
    fun castVideoItem(itemId: String, startMs: Long = 0L) = castVideoItemImpl(itemId, startMs)
    fun handleDeepLink(raw: String) = handleDeepLinkImpl(raw)
    fun clearToast() = _state.update { it.copy(toast = null) }
    internal fun showToast(msg: String) = _state.update { it.copy(toast = msg) }
    internal fun runAsync(block: suspend () -> Unit) { scope.launch { block() } }

    fun togglePause() {
        val current = _state.value.playback ?: return
        val next = !current.paused
        mpvHost.setPaused(next)
        val updated = current.copy(paused = next)
        _state.update { it.copy(playback = updated) }
        musicController.syncExternalPlayback(null, next, updated.positionSeconds, updated.durationSeconds)
        publishPresenceAndSmtc(updated)
        cast.publishLocalSnapshot(current.title, (current.positionSeconds * 1000).toLong(), (updated.durationSeconds * 1000).toLong(), next)
    }

    fun seekBy(deltaSeconds: Double) {
        val current = _state.value.playback ?: return
        val target = (current.positionSeconds + deltaSeconds).coerceAtLeast(0.0)
        mpvHost.seekAbsolute(target)
        _state.update { it.copy(playback = current.copy(positionSeconds = target)) }
    }

    fun adjustVolume(delta: Double) {
        val current = _state.value.playback ?: return
        val maxVol = _state.value.preferences.cinema.maxVolumePercent.toDouble()
        val next = (current.volume + delta).coerceIn(0.0, maxVol)
        mpvHost.setVolume(next)
        _state.update { it.copy(playback = current.copy(volume = next)) }
    }

    fun toggleMute() {
        val current = _state.value.playback ?: return
        val next = !current.muted
        mpvHost.setProperty("mute", if (next) "yes" else "no")
        _state.update { it.copy(playback = current.copy(muted = next)) }
    }

    fun stopPlayback() {
        mpvHost.close()
        _state.update { it.copy(playback = null) }
        publishPresenceAndSmtc(null)
        if (System.getProperty("os.name").startsWith("Windows")) {
            DisplayRecovery.recover(LauncherWindowsSupport.RecoveryBackend)
        }
    }

    fun sendRemoteKey(keyCode: String) =
        DesktopDeviceMeshFactory.sendRemoteKeyOrText(this, "key") { h, p -> tvRemote.sendKey(h, p, keyCode) }
    fun sendRemoteText(text: String) =
        DesktopDeviceMeshFactory.sendRemoteKeyOrText(this, "text") { h, p -> tvRemote.sendText(h, p, text) }

    override fun close() {
        DesktopDeviceMeshFactory.closeAll(this, companionServer)
        scope.cancel()
    }

    private companion object { const val TAG = "DesktopAppController" }
}
