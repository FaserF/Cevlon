// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import android.content.ComponentName
import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.UnifiedMediaCredentials
import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SessionIsolationMode
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import de.faserf.videobridge.feeds.YouTubeRssAndImportParser
import de.faserf.videoengine.DeviceCodeChallenge
import de.faserf.videoengine.VideoAuthSession
import de.faserf.videoengine.VideoBackendMode
import de.faserf.videoengine.VideoBookmark
import de.faserf.videoengine.VideoComment
import de.faserf.videoengine.VideoExtractorRouter
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoLibrarySnapshot
import de.faserf.videoengine.VideoLiveChatMessage
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.auth.LocalVideoLibraryStore
import de.faserf.videoengine.auth.SharedPrefsVideoKeyValueStore
import de.faserf.videoengine.auth.VideoAuthVault
import de.faserf.videoengine.config.RuntimeExtractorConfigStore
import de.faserf.videoengine.innertube.InnerTubeClient
import de.faserf.videoengine.innertube.TrackingPingClient
import de.faserf.videoengine.innertube.WebPoTokenProvider
import de.faserf.videoengine.innertube.WebViewBotGuardMinter
import de.faserf.videoengine.innertube.WebViewJsChallengeSolver
import de.faserf.videohub.offline.VideoDownloadWorker
import java.io.File

/**
 * Primary gateway uniting `:core:video-engine` native InnerTube/MediaHub/Piped extraction,
 * encrypted multi-account OAuth Device-Code vault, OPML, NewPipe, and Takeout import, local library
 * storage, offline downloads, and fallback delegation to [AndroidVideoHubBridgeGateway].
 */
class NativeVideoHubGateway(
    context: Context,
    private val configStore: EcosystemConfigStore,
    notificationListenerComponent: ComponentName? = null,
    private val mediaHubUrlProvider: () -> String = { configStore.current.mediaHubUrl },
    private val mediaHubTokenProvider: () -> String = { configStore.current.mediaHubToken },
) : VideoHubBridgeGateway {
    private val appContext = context.applicationContext
    private val externalBridge = AndroidVideoHubBridgeGateway(
        context = appContext,
        notificationListenerComponent = notificationListenerComponent,
        mediaHubUrlProvider = mediaHubUrlProvider,
        mediaHubTokenProvider = mediaHubTokenProvider,
    )
    val runtimeConfigStore = RuntimeExtractorConfigStore(File(appContext.filesDir, "video_extractor_config.json"))
    val authVault = VideoAuthVault(SharedPrefsVideoKeyValueStore.createEncrypted(appContext, "faserf_video_oauth_vault"))
    val libraryStore = LocalVideoLibraryStore(SharedPrefsVideoKeyValueStore.createEncrypted(appContext, "faserf_video_library"))
    private val credentialVault = MusicCredentialVault.forContext(appContext)
    private val challengeSolver = WebViewJsChallengeSolver(appContext)
    private val poTokenProvider = WebPoTokenProvider(
        botGuardMinter = WebViewBotGuardMinter(appContext),
        poTokenEndpointProvider = {
            mediaHubUrlProvider().trim().trimEnd('/').takeIf { it.isNotBlank() }?.let { "$it/api/v1/video/potoken" }.orEmpty()
        },
        bearerTokenProvider = mediaHubTokenProvider,
    )
    private val trackingPingClient = TrackingPingClient(
        accessTokenProvider = { authVault.currentSession()?.accessToken.orEmpty() },
    )
    private val innerTubeClient = InnerTubeClient(
        configStore = runtimeConfigStore,
        accessTokenProvider = { authVault.currentSession()?.accessToken.orEmpty() },
        challengeSolver = challengeSolver,
        poTokenProvider = poTokenProvider,
        trackingPingClient = trackingPingClient,
    )
    val extractorRouter = VideoExtractorRouter(
        configStore = runtimeConfigStore,
        innerTube = innerTubeClient,
        mediaHubUrlProvider = mediaHubUrlProvider,
        mediaHubTokenProvider = mediaHubTokenProvider,
    )

    init {
        val synced = configStore.current.youtubeOAuthJson
        val privacy = credentialVault.readPrivacy()
        if (authVault.currentSession() == null &&
            synced.isNotBlank() &&
            privacy.sessionIsolationMode == SessionIsolationMode.SHARED_WITH_HUB_OPT_IN
        ) {
            authVault.importSyncJson(synced)
        }
    }

    override fun discoverBackends(): List<InstalledVideoBackend> = externalBridge.discoverBackends()
    override fun resolveBackend(preferredTierOrPkg: String): InstalledVideoBackend? = externalBridge.resolveBackend(preferredTierOrPkg)
    override suspend fun loadShelves(backend: InstalledVideoBackend): List<VideoFeedShelf> = externalBridge.loadShelves(backend)
    override suspend fun loadFallbackShelves(): List<VideoFeedShelf> = externalBridge.loadFallbackShelves()
    override fun triggerSilentRefresh(backend: InstalledVideoBackend): Boolean = externalBridge.triggerSilentRefresh(backend)
    override suspend fun searchProvider(backend: InstalledVideoBackend, query: String): List<VideoSearchResult> = externalBridge.searchProvider(backend, query)
    override suspend fun searchFallback(query: String): List<VideoSearchResult> = externalBridge.searchFallback(query)
    override fun launchPlayVideo(
        backend: InstalledVideoBackend,
        urlOrId: String,
        startSeconds: Long,
        finishOnEnded: Boolean,
        incognito: Boolean,
        addToQueue: Boolean,
    ): Boolean = externalBridge.launchPlayVideo(backend, urlOrId, startSeconds, finishOnEnded, incognito, addToQueue)
    override fun launchSearch(backend: InstalledVideoBackend, query: String): Boolean = externalBridge.launchSearch(backend, query)
    override fun launchSection(backend: InstalledVideoBackend, kind: VideoFeedKind): Boolean = externalBridge.launchSection(backend, kind)
    override fun launchSetup(backend: InstalledVideoBackend): Boolean = externalBridge.launchSetup(backend)
    override fun readSessionSnapshot(): VideoSessionSnapshot? = externalBridge.readSessionSnapshot()
    override fun transportPlay(): Boolean = externalBridge.transportPlay()
    override fun transportPause(): Boolean = externalBridge.transportPause()
    override fun transportNext(): Boolean = externalBridge.transportNext()
    override fun transportPrevious(): Boolean = externalBridge.transportPrevious()

    override fun loadSettings(): VideoSettingsConfig = VideoSettingsConfig.fromJson(configStore.current.videoSettingsJson)

    override fun saveSettings(settings: VideoSettingsConfig) {
        val serialized = settings.toJson()
        configStore.update { cur -> cur.copy(videoSettingsJson = serialized) }
    }

    override fun getRuntimeConfigVersion(): String {
        val cfg = runtimeConfigStore.current()
        return if (cfg.updatedAt.isNotBlank()) "v${cfg.version} (${cfg.updatedAt})" else "v${cfg.version}"
    }

    private suspend inline fun <T> suspendRunCatching(block: () -> T): Result<T> = try {
        Result.success(block())
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (t: Throwable) {
        Result.failure(t)
    }

    override suspend fun refreshRuntimeConfig(settings: VideoSettingsConfig): String {
        suspendRunCatching {
            runtimeConfigStore.refresh(settings.runtimeConfigUrl, mediaHubUrlProvider(), mediaHubTokenProvider())
        }.onFailure { err -> FaserfLogger.w(TAG, "Runtime extractor config refresh failed: ${err.message}", err) }
        return getRuntimeConfigVersion()
    }

    override suspend fun loadNativeFeed(browseId: String, settings: VideoSettingsConfig): List<VideoFeedCard> =
        loadNativeFeedPage(browseId, "", settings).first

    override suspend fun loadNativeFeedPage(
        browseId: String,
        continuation: String,
        settings: VideoSettingsConfig,
    ): Pair<List<VideoFeedCard>, String> {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return emptyList<VideoFeedCard>() to ""
        val tier = currentAccountTier()
        val strict = isStrictFreeTierFiltering()
        return suspendRunCatching {
            val (cards, next) = extractorRouter.resolveFeed(browseId = browseId, continuation = continuation, settings = settings)
            VideoHubPolicyHelper.filterCardsForTier(cards, tier, strict) to next
        }
            .onFailure { err -> FaserfLogger.w(TAG, "Native feed page failed for $browseId: ${err.message}", err) }
            .getOrDefault(emptyList<VideoFeedCard>() to "")
    }

    override suspend fun searchNative(query: String, settings: VideoSettingsConfig): List<VideoFeedCard> =
        searchNativePage(query, "", settings).first

    override suspend fun searchNativePage(
        query: String,
        continuation: String,
        settings: VideoSettingsConfig,
    ): Pair<List<VideoFeedCard>, String> {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return emptyList<VideoFeedCard>() to ""
        val tier = currentAccountTier()
        val strict = isStrictFreeTierFiltering()
        return suspendRunCatching {
            val (cards, next) = extractorRouter.search(query = query, continuation = continuation, settings = settings)
            VideoHubPolicyHelper.filterCardsForTier(cards, tier, strict) to next
        }
            .onFailure { err -> FaserfLogger.w(TAG, "Native search page failed: ${err.message}", err) }
            .getOrDefault(emptyList<VideoFeedCard>() to "")
    }

    override suspend fun loadChannelVideos(channelId: String, settings: VideoSettingsConfig): List<VideoFeedCard> {
        val clean = channelId.trim()
        if (clean.isEmpty()) return emptyList()
        val native = loadNativeFeedPage(clean, "", settings).first
        if (native.isNotEmpty()) return native
        val tier = currentAccountTier()
        val strict = isStrictFreeTierFiltering()
        return suspendRunCatching { VideoHubPolicyHelper.filterCardsForTier(extractorRouter.channelRssFeed(clean), tier, strict) }
            .onFailure { err -> FaserfLogger.w(TAG, "Channel RSS fallback failed for $clean: ${err.message}", err) }
            .getOrDefault(emptyList())
    }

    override suspend fun resolvePlayback(videoId: String, settings: VideoSettingsConfig): VideoPlaybackBundle? {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return null
        ensureFreshAuthToken(settings)
        val tier = currentAccountTier()
        val strict = isStrictFreeTierFiltering()
        return suspendRunCatching {
            extractorRouter.resolvePlayback(videoId = videoId, settings = settings)
                ?.let { VideoHubPolicyHelper.filterBundleForTier(it, tier, strict) }
        }
            .onFailure { err -> FaserfLogger.w(TAG, "Native playback resolution failed for $videoId: ${err.message}", err) }
            .getOrNull()
    }

    override suspend fun fetchComments(
        videoId: String,
        continuation: String,
        settings: VideoSettingsConfig,
    ): Pair<List<VideoComment>, String> {
        if (settings.backendMode == VideoBackendMode.EXTERNAL_BRIDGE) return emptyList<VideoComment>() to ""
        return suspendRunCatching { extractorRouter.fetchComments(videoId, continuation, settings) }
            .onFailure { err -> FaserfLogger.w(TAG, "Fetching comments failed for $videoId: ${err.message}", err) }
            .getOrDefault(emptyList<VideoComment>() to "")
    }

    override suspend fun fetchLiveChat(continuation: String): Pair<List<VideoLiveChatMessage>, String> {
        if (continuation.isBlank()) return emptyList<VideoLiveChatMessage>() to ""
        return suspendRunCatching { innerTubeClient.getLiveChat(continuation) }
            .onFailure { err -> FaserfLogger.w(TAG, "Fetching live chat failed: ${err.message}", err) }
            .getOrDefault(emptyList<VideoLiveChatMessage>() to "")
    }

    override suspend fun checkHealthStatus(): String = suspendRunCatching {
        extractorRouter.checkHealth().joinToString(" · ") { h ->
            "${h.tier}: ${if (h.available) "${h.latencyMs}ms" else h.detail.ifBlank { "OFF" }}"
        }
    }.onFailure { err -> FaserfLogger.w(TAG, "Health check failed: ${err.message}", err) }.getOrDefault("")

    override fun currentAuthSession(): VideoAuthSession? = authVault.currentSession()
    override fun listAuthAccounts(): List<VideoAuthSession> = authVault.listAccounts()

    override suspend fun switchAuthAccount(accountId: String, syncAcrossDevices: Boolean): VideoAuthSession? {
        val switched = authVault.switchAccount(accountId) ?: return null
        persistAndOptionallyPushAuth(syncAcrossDevices)
        return switched
    }

    override suspend fun removeAuthAccount(accountId: String, syncAcrossDevices: Boolean): Boolean {
        val removed = authVault.removeAccount(accountId)
        if (removed) persistAndOptionallyPushAuth(syncAcrossDevices)
        return removed
    }

    private var hubManagedDeviceCode: String? = null

    override suspend fun startDeviceCodeSignIn(): DeviceCodeChallenge? {
        val clientId = runtimeConfigStore.current().oauthClientId
        if (clientId.isNotBlank()) {
            hubManagedDeviceCode = null
            return authVault.startDeviceCodeFlow(clientId)
        }
        val hubChallenge = startHubDeviceCodeFlow()
        if (hubChallenge != null) {
            hubManagedDeviceCode = hubChallenge.deviceCode
            return hubChallenge
        }
        FaserfLogger.w(TAG, "OAuth client ID missing in runtime extractor config and Hub device flow unavailable")
        return null
    }

    override suspend fun pollDeviceCodeSignIn(challenge: DeviceCodeChallenge, syncAcrossDevices: Boolean): VideoAuthSession? {
        if (hubManagedDeviceCode == challenge.deviceCode) {
            val hubRes = pollHubDeviceCodeFlow(challenge.deviceCode) ?: return null
            if (!hubRes) return null
            hubManagedDeviceCode = null
            return syncYouTubeAuthFromHub(syncAcrossDevices = true)
        }
        val cfg = runtimeConfigStore.current()
        val session = authVault.pollDeviceToken(cfg.oauthClientId, cfg.oauthClientSecret, challenge.deviceCode) ?: return null
        persistAndOptionallyPushAuth(syncAcrossDevices)
        return session
    }

    private suspend fun startHubDeviceCodeFlow(): DeviceCodeChallenge? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val base = mediaHubUrlProvider().trimEnd('/')
        if (base.isBlank()) return@withContext null
        runCatching {
            val conn = (java.net.URL("$base/api/v1/accounts/sync/youtube/device/start").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                val tok = mediaHubTokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            conn.outputStream.use { it.write("{}".toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@runCatching null
            val json = org.json.JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            val dc = json.optString("device_code").trim()
            val uc = json.optString("user_code").trim()
            if (dc.isEmpty() || uc.isEmpty()) return@runCatching null
            DeviceCodeChallenge(
                deviceCode = dc,
                userCode = uc,
                verificationUrl = json.optString("verification_url").ifBlank { "https://www.google.com/device" },
                expiresInSec = json.optInt("expires_in", 600),
                intervalSec = json.optInt("interval", 5),
            )
        }.onFailure { FaserfLogger.w(TAG, "Hub YouTube device start failed: ${it.message}") }.getOrNull()
    }

    private suspend fun pollHubDeviceCodeFlow(deviceCode: String): Boolean? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val base = mediaHubUrlProvider().trimEnd('/')
        if (base.isBlank()) return@withContext null
        runCatching {
            val conn = (java.net.URL("$base/api/v1/accounts/sync/youtube/device/poll").openConnection() as java.net.HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 8_000
                readTimeout = 10_000
                doOutput = true
                setRequestProperty("Content-Type", "application/json")
                val tok = mediaHubTokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            val payload = org.json.JSONObject().put("device_code", deviceCode).put("link_both_youtube", true).put("device_id", "android").toString()
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return@runCatching null
            val json = org.json.JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() })
            json.optBoolean("ok", false) && json.optString("status") == "authorized"
        }.onFailure { FaserfLogger.w(TAG, "Hub YouTube device poll failed: ${it.message}") }.getOrNull()
    }

    override suspend fun signOutEverywhere(syncAcrossDevices: Boolean): Boolean {
        authVault.signOut()
        configStore.update { cur -> cur.copy(youtubeOAuthJson = "") }
        return if (syncAcrossDevices) UnifiedMediaCredentials.deleteYouTubeAuthFromMediaHub(configStore) else true
    }

    override suspend fun syncYouTubeAuthFromHub(syncAcrossDevices: Boolean): VideoAuthSession? {
        if (!syncAcrossDevices) return authVault.currentSession()
        val syncResult = UnifiedMediaCredentials.syncFromMediaHub(configStore, overwriteExisting = false)
        if (syncResult.youtubeHydrated || configStore.current.youtubeOAuthJson.isNotBlank()) {
            val remote = authVault.importSyncJson(configStore.current.youtubeOAuthJson)
            if (remote != null && remote.isValid) return remote
        }
        return authVault.currentSession()?.also { if (it.isValid) persistAndOptionallyPushAuth(true) }
    }

    override fun readLibrarySnapshot(): VideoLibrarySnapshot = libraryStore.snapshot()
    override fun recordHistory(card: VideoFeedCard) = libraryStore.recordHistory(card)
    override fun toggleWatchLater(card: VideoFeedCard): Boolean = libraryStore.toggleWatchLater(card)

    override fun toggleSubscription(channelId: String, channelName: String): Boolean {
        if (channelId.isBlank()) return false
        val name = channelName.ifBlank { channelId }
        return libraryStore.toggleSubscription(VideoFeedCard(id = channelId, title = name, channelName = name, channelId = channelId))
    }

    override fun importSubscriptions(rawContent: String): Int {
        val imported = runCatching { YouTubeRssAndImportParser.importSubscriptions(rawContent) }
            .onFailure { err -> FaserfLogger.w(TAG, "Subscription import parse failed: ${err.message}", err) }
            .getOrDefault(emptyList())
        if (imported.isEmpty()) return 0
        val existing = libraryStore.snapshot()
        val merged = (existing.subscribedChannels + imported.map {
            VideoFeedCard(id = it.channelId, title = it.title, channelName = it.title, channelId = it.channelId)
        }).distinctBy { it.channelId.ifBlank { it.id } }
        libraryStore.save(existing.copy(subscribedChannels = merged))
        return imported.size
    }

    override fun upsertPlaylist(playlist: VideoPlaylistRef) = libraryStore.upsertPlaylist(playlist)
    override fun upsertBookmark(bookmark: VideoBookmark) = libraryStore.upsertBookmark(bookmark)
    override fun deleteBookmark(videoId: String, positionMs: Long) = libraryStore.removeBookmark(videoId, positionMs)
    override fun listDownloads(): List<VideoDownloadItem> = VideoDownloadWorker.listDownloads(appContext)

    override fun requestDownload(item: VideoHubItem, audioOnly: Boolean, settings: VideoSettingsConfig): VideoDownloadItem? {
        val vid = item.videoId.ifBlank { item.id }.trim()
        if (vid.isEmpty()) return null
        return VideoDownloadWorker.enqueue(appContext, vid, item.title, item.channelName, item.thumbnailUrl, audioOnly, settings.maxResolution)
    }

    override fun deleteDownload(videoId: String) = VideoDownloadWorker.cancelOrDelete(appContext, videoId)

    override suspend fun reportWatchTime(
        videoId: String,
        playbackTrackingUrl: String,
        positionSec: Long,
        startSec: Long,
        totalDurationSec: Long,
        state: String,
        incognito: Boolean,
    ): Boolean = trackingPingClient.reportWatchTime(
        videoId = videoId,
        playbackTrackingUrl = playbackTrackingUrl,
        positionSec = positionSec,
        startSec = startSec,
        totalDurationSec = totalDurationSec,
        state = state,
        incognito = incognito,
    )

    override fun currentAccountTier(): AccountTier {
        val vaultTier = credentialVault.readYouTube()?.effectiveTier ?: AccountTier.ANONYMOUS
        if (vaultTier != AccountTier.UNKNOWN && vaultTier != AccountTier.ANONYMOUS) return vaultTier
        val signedIn = authVault.currentSession()?.isValid == true
        return FreeTierContentPolicy.detectYouTubeTier(hasPremiumBadge = false, isSignedIn = signedIn)
    }

    override fun isStrictFreeTierFiltering(): Boolean = credentialVault.readPrivacy().strictFreeTierFiltering

    override fun setStrictFreeTierFiltering(enabled: Boolean) {
        credentialVault.updatePrivacy { it.copy(strictFreeTierFiltering = enabled) }
    }

    override fun isSeparatePerDeviceAuth(): Boolean =
        credentialVault.readPrivacy().sessionIsolationMode == SessionIsolationMode.SEPARATE_PER_DEVICE

    override fun setSeparatePerDeviceAuth(separate: Boolean) {
        val mode = if (separate) SessionIsolationMode.SEPARATE_PER_DEVICE else SessionIsolationMode.SHARED_WITH_HUB_OPT_IN
        credentialVault.updatePrivacy { it.copy(sessionIsolationMode = mode, allowHubSync = !separate) }
    }

    private suspend fun ensureFreshAuthToken(settings: VideoSettingsConfig) {
        val session = authVault.currentSession() ?: return
        if (!session.isExpired()) return
        if (authVault.refreshAccessToken(session) != null) persistAndOptionallyPushAuth(settings.syncAuthAcrossDevices)
    }

    private suspend fun persistAndOptionallyPushAuth(syncAcrossDevices: Boolean) {
        val exported = authVault.exportSyncJson()
        if (exported.isBlank() || exported == "{}") return
        configStore.update { cur -> cur.copy(youtubeOAuthJson = exported) }
        if (syncAcrossDevices) UnifiedMediaCredentials.pushYouTubeAuthToMediaHub(configStore, exported)
    }

    private companion object {
        const val TAG = "NativeVideoHubGateway"
    }
}
