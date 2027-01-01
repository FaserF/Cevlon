// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.common.FaserfLogger
import de.faserf.videobridge.VideoBridgeIntentBuilder
import de.faserf.videobridge.VideoBridgeResolver
import de.faserf.videoengine.VideoBackendMode
import de.faserf.videoengine.VideoSettingsConfig

/**
 * Centralized deep-link router for `faserf-app://`, `cevlon://`, `smarthome-launcher://`,
 * `homeassistant://`, and verified `http(s)://` App Links preserving all payload parameters.
 */
internal object EcosystemDeepLinkRouter {
    private const val TAG = "DeepLinkRouter"

    fun dispatch(
        context: Context,
        uri: Uri,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val scheme = uri.scheme?.lowercase().orEmpty()
        if (scheme == "http" || scheme == "https") {
            return dispatchHttpLink(context, uri, ecosystem, standalone)
        }
        if (scheme == "spotify") {
            ecosystem.openMusicWithPayload(uri.toString(), standalone)
            return true
        }
        if (scheme == "homeassistant") {
            ecosystem.openSurfaceById("settings", standalone = standalone)
            return true
        }
        if (scheme == "hermes" || scheme == "hermeslink") {
            ecosystem.openSurfaceById("hermes", standalone = standalone)
            return true
        }
        if (scheme != "faserf" && scheme != "faserf-app" && scheme != "cevlon" && scheme != "smarthome-launcher" && scheme != "de.fabiseitz.launcher") return false
        val host = uri.host.orEmpty().ifBlank { uri.pathSegments.firstOrNull().orEmpty() }.lowercase()
        val firstSeg = uri.pathSegments.firstOrNull()?.lowercase().orEmpty()

        return when (host) {
            "store", "plugin_store" -> dispatchStoreDeepLink(uri, host, ecosystem, standalone)
            "plugins" -> {
                val tabParam = uri.getQueryParameter("tab")?.lowercase().orEmpty()
                val seg = uri.pathSegments.firstOrNull()?.lowercase().orEmpty()
                val targetTab = when {
                    tabParam in setOf("marketplace", "discover", "github", "github_plugins") ||
                        seg in setOf("marketplace", "install", "discover") -> "marketplace"
                    tabParam == "updates" || seg == "updates" -> "updates"
                    else -> "installed"
                }
                ecosystem.openOverlay(
                    EcosystemOverlay.LauncherSettings(
                        initialSectionId = "plugins_updates",
                        initialEntryId = targetTab,
                    ),
                    standalone,
                )
                true
            }
            "app-store", "app_store", "appstore" -> {
                val appId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.pathSegments.lastOrNull()?.takeIf { it.isNotBlank() && it != "details" }
                ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "apps", initialAppId = appId), standalone)
                true
            }
            "streaming-hub", "streaming_hub", "streaming" -> {
                val titleId = uri.getQueryParameter("titleId")?.takeIf { it.isNotBlank() }
                val serviceParam = uri.getQueryParameter("service")?.takeIf { it.isNotBlank() }
                val isTv = context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LEANBACK)
                val platform = if (isTv) de.faserf.streaming.StreamingPlatform.ANDROID_TV else de.faserf.streaming.StreamingPlatform.ANDROID_PHONE
                val matched = titleId?.let { id ->
                    ecosystem.pluginRuntime.streamingHubController.state.value.allMerged.firstOrNull { it.id == id }
                }
                val launched = when {
                    matched != null -> de.faserf.streaminghub.StreamingDeepLinkLauncher.launchTitle(context, matched, platform)
                    serviceParam != null -> de.faserf.streaming.StreamingService.fromId(serviceParam)?.let {
                        de.faserf.streaminghub.StreamingDeepLinkLauncher.launchServiceHome(context, it, platform)
                    } ?: false
                    else -> false
                }
                if (!launched) {
                    ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "streaming"), standalone)
                }
                true
            }
            "search", "media-search" -> {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "search"), standalone)
                true
            }
            "messaging-hub", "messaging_hub", "messaging", "messages" -> {
                val threadId = uri.getQueryParameter("thread")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.MessagingHub(initialThreadId = threadId), standalone)
                true
            }
            "google-home", "google_home", "googlehome" -> {
                val focusId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.pathSegments.getOrNull(1)?.takeIf { it.isNotBlank() }
                val kind = firstSeg.takeIf { it in setOf("device", "event", "automation") }
                ecosystem.openOverlay(EcosystemOverlay.GoogleHome(initialFocusId = focusId, initialKind = kind), standalone)
                true
            }
            "virtual-android", "virtual_android", "cloud-android", "cloud_android" -> {
                val pkg = uri.getQueryParameter("pkg")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("package")?.takeIf { it.isNotBlank() }
                val tab = uri.getQueryParameter("tab")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.VirtualAndroid(initialPackage = pkg, initialTab = tab), standalone)
                true
            }
            "agents", "agy", "antigravity" -> {
                ecosystem.openOverlay(
                    EcosystemOverlay.Agents(
                        entryId = uri.getQueryParameter("entry_id")?.takeIf { it.isNotBlank() },
                        sessionId = uri.getQueryParameter("session_id")?.takeIf { it.isNotBlank() },
                    ),
                    standalone,
                )
                true
            }
            "feed" -> EcosystemGlueHelpers.dispatchFeedDeepLink(uri, ecosystem)
            "media" -> {
                if (uri.getQueryParameter("action").equals("handoff", ignoreCase = true)) {
                    val hTitle = uri.getQueryParameter("title")?.takeIf { it.isNotBlank() } ?: "Media"
                    val hPos = (uri.getQueryParameter("positionMs")?.toLongOrNull() ?: uri.getQueryParameter("position_ms")?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                    ecosystem.universalHandoff.openPicker(de.faserf.cast.handoff.UniversalHandoffPayload(kind = de.faserf.cast.handoff.HandoffContentKind.CINEMA_VIDEO, title = hTitle, positionMs = hPos), hTitle)
                    return true
                }
                val tab = firstSeg.ifBlank { uri.getQueryParameter("tab").orEmpty() }.takeIf { it.isNotBlank() }
                val itemId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("item_id")?.takeIf { it.isNotBlank() }
                val serverId = uri.getQueryParameter("server")?.takeIf { it.isNotBlank() }
                val videoId = uri.getQueryParameter("videoId")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("video_id")?.takeIf { it.isNotBlank() }
                val startMs = (uri.getQueryParameter("startMs")?.toLongOrNull()
                    ?: uri.getQueryParameter("start_ms")?.toLongOrNull()
                    ?: 0L).coerceAtLeast(0L)
                if (tab.equals("cinema", ignoreCase = true) && itemId != null && startMs > 0L) {
                    launchCinemaDirectPlay(context, ecosystem, itemId, serverId, uri.getQueryParameter("title"), startMs)
                } else if (tab.equals("video", ignoreCase = true) && (videoId != null || startMs > 0L)) {
                    ecosystem.openOverlay(
                        EcosystemOverlay.Video(initialVideoId = videoId ?: itemId, startMs = startMs),
                        standalone,
                    )
                } else {
                    ecosystem.openOverlay(
                        EcosystemOverlay.Media(
                            initialTab = tab,
                            initialItemId = itemId,
                            serverId = serverId,
                            initialVideoId = videoId,
                        ),
                        standalone,
                    )
                }
                true
            }
            "cinema" -> dispatchCinema(context, uri, firstSeg, ecosystem, standalone)
            "play" -> dispatchUniversalPlay(uri, ecosystem, standalone)
            "transit", "dbf", "dbf-transit", "dbf_transit", "bahnvorhersage", "bahn", "rail" -> {
                ecosystem.openOverlay(
                    EcosystemOverlay.Transit(
                        initialTab = uri.getQueryParameter("tab")?.takeIf { it.isNotBlank() } ?: firstSeg.takeIf { it.isNotBlank() },
                        initialStation = uri.getQueryParameter("station")?.takeIf { it.isNotBlank() },
                        initialFrom = uri.getQueryParameter("from")?.takeIf { it.isNotBlank() },
                        initialTo = uri.getQueryParameter("to")?.takeIf { it.isNotBlank() },
                    ),
                    standalone,
                )
                true
            }
            "live" -> {
                ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "live_offline"), standalone)
                true
            }
            "video" -> dispatchVideo(context, uri, firstSeg, ecosystem, standalone)
            "music", "media_hub" -> {
                val recognize = uri.getQueryParameter("action").equals("recognize", ignoreCase = true)
                val trackId = uri.getQueryParameter("trackId")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("q")?.takeIf { it.isNotBlank() }
                when {
                    recognize -> ecosystem.openMusicWithPayload("action:recognize", standalone)
                    trackId != null -> ecosystem.openMusicWithPayload(trackId, standalone)
                    else -> ecosystem.openOverlay(EcosystemOverlay.Music, standalone)
                }
                true
            }
            "shorts", "shorts_hub", "reels" -> {
                val urlOrId = uri.getQueryParameter("url")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
                    ?: uri.getQueryParameter("videoId")?.takeIf { it.isNotBlank() }
                val provider = uri.getQueryParameter("provider")?.takeIf { it.isNotBlank() }
                val tab = uri.getQueryParameter("tab")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(
                    EcosystemOverlay.Shorts(initialUrlOrId = urlOrId, initialProvider = provider, initialTab = tab),
                    standalone,
                )
                true
            }
            "notification-blocker", "notification_blocker", "notif-blocker" -> {
                ecosystem.openOverlay(EcosystemOverlay.NotificationBlocker, standalone)
                true
            }
            "notification-channels", "notification_channels", "notif-channels" -> {
                ecosystem.openOverlay(EcosystemOverlay.NotificationChannels, standalone)
                true
            }
            "ai-notifications", "ai_notifications", "notif-hub", "notification-hub" -> {
                val nid = uri.getQueryParameter("notice_id")?.takeIf { it.isNotBlank() }
                val act = uri.getQueryParameter("action")?.takeIf { it.isNotBlank() }
                if (nid != null && act != null) { de.faserf.hamqtt.HaMqttBridgeService.dispatchNotifyAction(nid, act); de.faserf.common.notify.LauncherNotificationHub.dismiss(nid) }
                ecosystem.openOverlay(EcosystemOverlay.AiNotificationHub(uri.getQueryParameter("cluster")), standalone)
                true
            }
            "issue-reporter", "issue_reporter", "diagnostics" -> {
                ecosystem.openOverlay(EcosystemOverlay.IssueReporter, standalone)
                true
            }
            "routines", "automation", "automations" -> {
                ecosystem.openSurfaceById("routines", standalone = standalone)
                true
            }
            "nexscore", "games", "games_hub", "gameseerr", "game_seerr" -> {
                val gameId = uri.getQueryParameter("game")?.takeIf { it.isNotBlank() }
                    ?: firstSeg.takeIf { it.isNotBlank() }
                val roomCode = uri.getQueryParameter("room")?.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.NexScore(initialGameId = gameId, initialRoomCode = roomCode), standalone)
                true
            }
            "switchcraft" -> {
                val q = uri.getQueryParameter("q")?.takeIf { it.isNotBlank() }
                val route = uri.getQueryParameter("route")?.takeIf { it.isNotBlank() } ?: firstSeg.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.SwitchCraft(initialQuery = q, initialRoute = route), standalone)
                true
            }
            "pc-remote", "pc_remote", "pcremote", "windows-remote", "windows_remote" -> {
                val targetHost = uri.getQueryParameter("host")?.takeIf { it.isNotBlank() }
                    ?: firstSeg.takeIf { it.isNotBlank() }
                ecosystem.openOverlay(EcosystemOverlay.PcRemote(host = targetHost), standalone)
                true
            }
            "updates", "fleet_updates" -> {
                app.flick.tv.updates.UpdatesDeepLinkState.set(
                    tabParam = uri.getQueryParameter("tab"),
                    changelogParam = uri.getQueryParameter("changelog"),
                )
                ecosystem.openOverlay(
                    EcosystemOverlay.LauncherSettings(
                        initialSectionId = "plugins_updates",
                        initialEntryId = "updates",
                    ),
                    standalone,
                )
                true
            }
            else -> if (host.isNotBlank()) ecosystem.openSurfaceById(host, standalone = standalone) else false
        }
    }

    private fun dispatchStoreDeepLink(
        uri: Uri,
        host: String,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val parsed = de.faserf.plugin.PluginStoreDeepLink.parse(uri.toString())
        val overlay = when (parsed) {
            is de.faserf.plugin.PluginStoreTarget.InstallRepo ->
                EcosystemOverlay.StoreAndPlugins(initialTab = "github_plugins", initialInstallRepoUrl = parsed.repoUrl)
            is de.faserf.plugin.PluginStoreTarget.PluginDetail ->
                EcosystemOverlay.StoreAndPlugins(initialTab = "official", initialPluginSlug = parsed.slug)
            is de.faserf.plugin.PluginStoreTarget.AudioExtension ->
                EcosystemOverlay.StoreAndPlugins(initialTab = "audio_extensions")
            is de.faserf.plugin.PluginStoreTarget.Overview ->
                EcosystemOverlay.StoreAndPlugins(initialTab = parsed.tab, initialAppId = parsed.appId)
            null -> EcosystemOverlay.StoreAndPlugins(initialTab = if (host == "plugins") "official" else null)
        }
        ecosystem.openOverlay(overlay, standalone)
        return true
    }

    /** Routes verified public, private, and configured Jellyfin HTTP(S) App Links. */
    fun resolveHttpTarget(
        host: String,
        privateBaseHost: String = BuildConfig.APP_LINK_PRIVATE_HOST,
        extraJellyfinHosts: Set<String> = emptySet(),
    ): String? = HttpDeepLinkParser.resolveHttpTarget(host, privateBaseHost, extraJellyfinHosts)

    /** Pure JVM-testable HTTP(S) App Link parser preserving media, music, shorts, and Jellyfin IDs. */
    fun parseHttpDeepLink(
        rawUrl: String,
        privateBaseHost: String = BuildConfig.APP_LINK_PRIVATE_HOST,
        extraJellyfinHosts: Set<String> = emptySet(),
    ): ParsedHttpDeepLink? = HttpDeepLinkParser.parseHttpDeepLink(rawUrl, privateBaseHost, extraJellyfinHosts)

    private fun configuredJellyfinHosts(ecosystem: FaserfEcosystemHost): Set<String> =
        runCatching {
            ecosystem.cinemaVaultManager.vault.value.servers.flatMap { srv ->
                buildList {
                    srv.preferredUrl?.takeIf(String::isNotBlank)?.let(::add)
                    addAll(srv.normalizedBaseUrls)
                }
            }.mapNotNull { HttpDeepLinkParser.normalizeHost(it).takeIf(String::isNotEmpty) }.toSet()
        }.getOrDefault(emptySet())

    private fun dispatchHttpLink(
        context: Context,
        uri: Uri,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val parsed = parseHttpDeepLink(uri.toString(), extraJellyfinHosts = configuredJellyfinHosts(ecosystem)) ?: return false
        return when (parsed.target) {
            "shorts" -> {
                ecosystem.openOverlay(
                    EcosystemOverlay.Shorts(
                        initialUrlOrId = parsed.videoId ?: uri.toString(),
                        initialProvider = when {
                            uri.host?.contains("instagram", ignoreCase = true) == true -> "instagram"
                            uri.host?.contains("tiktok", ignoreCase = true) == true -> "tiktok"
                            else -> "youtube"
                        },
                    ),
                    standalone,
                )
                true
            }
            "video" -> {
                val vid = parsed.videoId
                if (!vid.isNullOrBlank()) {
                    val videoSettings = VideoSettingsConfig.fromJson(ecosystem.configStore.current.videoSettingsJson)
                    if (videoSettings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
                        ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video", initialVideoId = vid), standalone)
                    } else {
                        ecosystem.openVideoOrBridge(vid)
                    }
                } else {
                    ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video"), standalone)
                }
                true
            }
            "music" -> {
                val rawLink = uri.toString()
                if (de.faserf.mediahub.deeplink.MusicDeepLinkParser.isSupportedMusicUrl(rawLink)) {
                    ecosystem.openMusicWithPayload(rawLink, standalone)
                } else if (!parsed.trackId.isNullOrBlank()) {
                    ecosystem.openMusicWithPayload(parsed.trackId, standalone)
                } else {
                    ecosystem.openOverlay(EcosystemOverlay.Music, standalone)
                }
                true
            }
            "messaging_hub" -> {
                ecosystem.openOverlay(EcosystemOverlay.MessagingHub(), standalone)
                true
            }
            "cinema" -> {
                if (parsed.isDirectPlay && !parsed.movieId.isNullOrBlank()) {
                    launchCinemaDirectPlay(context, ecosystem, parsed.movieId, parsed.serverId, null, 0L)
                } else {
                    ecosystem.openOverlay(
                        EcosystemOverlay.Media(
                            initialTab = "cinema",
                            initialItemId = parsed.movieId,
                            serverId = parsed.serverId,
                        ),
                        standalone,
                    )
                }
                true
            }
            else -> ecosystem.openSurfaceById(parsed.target, standalone = standalone)
        }
    }

    private fun dispatchUniversalPlay(
        uri: Uri,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val itemId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
        val serverId = uri.getQueryParameter("server")?.takeIf { it.isNotBlank() }
        val externalId = uri.getQueryParameter("tmdb")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("imdb")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("tvdb")?.takeIf { it.isNotBlank() }
        ecosystem.openOverlay(
            EcosystemOverlay.Media(
                initialTab = if (itemId != null || externalId != null) "cinema" else "for_you",
                initialItemId = itemId ?: externalId,
                serverId = serverId,
            ),
            standalone,
        )
        return true
    }

    private fun dispatchCinema(
        context: Context,
        uri: Uri,
        firstSeg: String,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val itemId = uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("item_id")?.takeIf { it.isNotBlank() }
        val serverId = uri.getQueryParameter("server")?.takeIf { it.isNotBlank() }
        val startMs = (uri.getQueryParameter("startMs")?.toLongOrNull()
            ?: uri.getQueryParameter("start_ms")?.toLongOrNull()
            ?: 0L).coerceAtLeast(0L)
        if (firstSeg == "play" && itemId != null) {
            launchCinemaDirectPlay(context, ecosystem, itemId, serverId, uri.getQueryParameter("title"), startMs)
            return true
        }
        ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = itemId, serverId = serverId), standalone)
        return true
    }

    private fun launchCinemaDirectPlay(
        context: Context,
        ecosystem: FaserfEcosystemHost,
        itemId: String,
        serverId: String?,
        title: String?,
        startMs: Long,
    ) {
        val vault = ecosystem.cinemaVaultManager.vault.value
        val targetServer = serverId?.let { vault.findById(it) } ?: vault.activeServer
        val srvJson = targetServer?.toJson()?.toString()
        val cfgJson = ecosystem.cinemaSettingsStore.current.exportJson(0)
        val launch = de.faserf.cinema.player.CinemaPlayerIntentBuilder.playItem(
            context = context,
            serverId = targetServer?.id ?: serverId.orEmpty(),
            itemId = itemId,
            title = title,
            startMs = startMs,
            serverSnapshotJson = srvJson,
            settingsSnapshotJson = cfgJson,
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { context.startActivity(launch) }
            .onFailure { FaserfLogger.w(TAG, "Cinema direct play failed for $itemId", it) }
    }

    private fun dispatchVideo(
        context: Context,
        uri: Uri,
        firstSeg: String,
        ecosystem: FaserfEcosystemHost,
        standalone: Boolean,
    ): Boolean {
        val videoId = uri.getQueryParameter("videoId")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("video_id")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("id")?.takeIf { it.isNotBlank() }
            ?: uri.getQueryParameter("item_id")?.takeIf { it.isNotBlank() }
        val startMs = uri.getQueryParameter("startMs")?.toLongOrNull()
            ?: uri.getQueryParameter("start_ms")?.toLongOrNull()
            ?: uri.getQueryParameter("startSec")?.toLongOrNull()?.times(1000L)
            ?: uri.getQueryParameter("start_sec")?.toLongOrNull()?.times(1000L)
            ?: 0L
        val startSec = startMs / 1000L
        val videoSettings = VideoSettingsConfig.fromJson(ecosystem.configStore.current.videoSettingsJson)
        if (videoSettings.backendMode != VideoBackendMode.EXTERNAL_BRIDGE) {
            val isDirectPlay = firstSeg == "play" && videoId != null
            ecosystem.openOverlay(
                EcosystemOverlay.Video(
                    initialVideoId = videoId,
                    finishOnEnded = isDirectPlay,
                    startMs = startMs.coerceAtLeast(0L),
                ),
                standalone = standalone,
            )
            return true
        }
        val backend = VideoBridgeResolver.resolveActiveBackend(context, ecosystem.configStore.current.videoBackendPreference)
        if (backend != null) {
            val intent = if (firstSeg == "play" && videoId != null) {
                VideoBridgeIntentBuilder.buildVideoPlayIntent(
                    backend = backend,
                    urlOrId = videoId,
                    startSeconds = startSec,
                    finishOnEnded = true,
                )
            } else {
                VideoBridgeIntentBuilder.buildSetupLaunchIntent(context, backend)
            }
            if (intent != null) {
                runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { FaserfLogger.w(TAG, "External video launch failed for $videoId", it) }
                return true
            }
        }
        return false
    }
}
