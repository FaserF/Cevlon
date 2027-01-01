// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.cast.model.CastCommand
import de.faserf.cast.model.CastServerAccess
import de.faserf.cast.model.CastServerKind
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import de.faserf.cinemaproto.vault.MediaServerVault
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.DiscordPresenceActivity
import de.faserf.desktop.DiscordPresenceKind
import de.faserf.desktop.MpvChapterInfo
import de.faserf.desktop.MpvTrackInfo
import de.faserf.desktop.windows.SmtcMetadata
import de.faserf.desktop.windows.SmtcPlaybackStatus
import kotlinx.coroutines.flow.update
import java.net.URLEncoder

private const val TAG = "DesktopAppController"

enum class DesktopRoute(val label: String) {
    CINEMA("Cinema"),
    MUSIC("Music"),
    VIDEO("Video"),
    PHONE_LINK("Phone Link"),
    STREAMING("Streaming"),
    MESSAGING("Messages"),
    GOOGLE_HOME("Google Home"),
    ROUTINES("Routines"),
    STORE("Store"),
    AGENTS("Agents"),
    HERMES_CHAT("Hermes Chat"),
    OMNIDESK("Lights & PC"),
    SWITCHCRAFT("SwitchCraft"),
    NEXSCORE("NexScore"),
    TV_REMOTE("TV Remote"),
    HUB("Hub"),
    SETTINGS("Settings"),
}

data class ActivePlaybackState(
    val title: String,
    val streamUrl: String,
    val paused: Boolean = false,
    val volume: Double = 100.0,
    val muted: Boolean = false,
    val positionSeconds: Double = 0.0,
    val durationSeconds: Double = 0.0,
    val speed: Double = 1.0,
    val isAudioOnly: Boolean = false,
    val pipMode: Boolean = false,
    val statsVisible: Boolean = false,
    val statsSummary: String = "",
    val shaderPreset: ShaderPreset = ShaderPreset.NONE,
    val passthroughActive: Boolean = false,
    val hdrActive: Boolean = false,
    val deinterlace: Boolean = false,
    val statusMessage: String = "",
    val audioDelaySec: Double = 0.0,
    val subDelaySec: Double = 0.0,
    val selectedAudioTrackId: Int? = null,
    val selectedSubTrackId: Int? = null,
    val secondarySubTrackId: Int? = null,
    val audioTracks: List<MpvTrackInfo> = emptyList(),
    val subtitleTracks: List<MpvTrackInfo> = emptyList(),
    val chapters: List<MpvChapterInfo> = emptyList(),
    val abLoopStartSec: Double? = null,
    val abLoopEndSec: Double? = null,
    val sleepTimerMinutes: Int = 0,
    val sleepTimerEndEpochMs: Long? = null,
    val qualityPreset: String = "original",
    val mediaItemId: String? = null,
    val videoId: String? = null,
    val audioStreamUrl: String? = null,
    val nextEpisodeTitle: String? = null,
    val nextEpisodeCountdownSec: Int? = null,
    val introSkipTargetSec: Double? = null,
    val trickplayPreviewUrl: String? = null,
    val mpvConfDraft: String = "",
    val videoSponsorSegments: List<DesktopSponsorSegment> = emptyList(),
    val tokenHeader: String? = null, val extraHeaders: Map<String, String> = emptyMap(), val audioLanguage: String? = null,
)

data class DesktopUiState(
    val route: DesktopRoute = DesktopRoute.CINEMA,
    val preferences: DesktopPreferences = DesktopPreferences(),
    val vault: MediaServerVault = MediaServerVault(),
    val cinemaItems: List<MediaItem> = emptyList(),
    val musicTracks: List<DesktopMusicTrack> = emptyList(),
    val musicQueue: List<DesktopMusicTrack> = emptyList(),
    val activeTrack: DesktopMusicTrack? = null,
    val musicLyrics: List<DesktopLyricsLine> = emptyList(),
    val musicSkipSegments: List<DesktopSkipSegment> = emptyList(),
    val selectedMusicProvider: DesktopMusicProvider = DesktopMusicProvider.ALL,
    val searchQuery: String = "",
    val playback: ActivePlaybackState? = null,
    val showCastSheet: Boolean = false,
    val showQuickSearch: Boolean = false,
    val showNotificationCenter: Boolean = false,
    val notifications: List<de.faserf.notify.NotificationEnvelope> = emptyList(),
    val snoozedTopics: List<Pair<String, String>> = emptyList(),
    val toast: String? = null,
    val isLoading: Boolean = false,
    val activeVirtualAppId: String? = null,
    val virtualAppStateJson: String? = null,
)

/**
 * Builds an authenticated Jellyfin/Emby video stream URL carrying `api_key` and `X-Emby-Token` compatibility query params.
 */
fun buildAuthenticatedStreamUrl(server: MediaServerConfig, itemId: String): String {
    val base = server.primaryBaseUrl.trim().trimEnd('/')
    val tok = server.token?.takeIf { it.isNotBlank() } ?: return "$base/Videos/$itemId/stream"
    val encoded = URLEncoder.encode(tok, Charsets.UTF_8)
    val device = URLEncoder.encode(server.deviceId, Charsets.UTF_8)
    return "$base/Videos/$itemId/stream?static=true&api_key=$encoded&X-Emby-Token=$encoded&DeviceId=$device"
}

internal fun DesktopAppController.startMpvPlayback(
    url: String,
    title: String,
    startSeconds: Double = 0.0,
    tokenHeader: String? = null,
    audioStreamIndex: Int? = null,
    subtitleStreamIndex: Int? = null,
    extraHeaders: Map<String, String> = emptyMap(),
    playbackSpeed: Double = 1.0,
    preservePitch: Boolean = true,
    audioLanguage: String? = null,
    statsForNerds: Boolean = false,
    audioStreamUrl: String? = null,
    audioOnly: Boolean = false,
) {
    try {
        val desiredHwnd = if (audioOnly) 0L else activeVideoHwnd
        if (mpvHost.isInitialized && (mpvHost.audioOnlyMode != audioOnly || (!audioOnly && desiredHwnd != 0L && mpvHost.attachedHwnd != desiredHwnd))) {
            mpvHost.close()
        }
        if (!mpvHost.isInitialized) {
            val fontsDir = java.nio.file.Paths.get(System.getProperty("user.home", "."), ".faserf", "fonts")
                .takeIf { java.nio.file.Files.isDirectory(it) }
            mpvHost.initialize(
                hwnd = desiredHwnd,
                subtitleFontsDir = fontsDir,
                extraOptions = mapOf("title" to title),
                audioOnly = audioOnly,
            )
        }
        mpvHost.setAudioPassthrough(_state.value.preferences.cinema.audioPassthroughEnabled)
        val hubBase = _state.value.preferences.mediaHubBaseUrl.trim().trimEnd('/')
        val hubToken = getSecret("launcher_bearer_token")
        val headers = buildList {
            if (!tokenHeader.isNullOrBlank()) {
                add("X-Emby-Token: $tokenHeader")
                add("Authorization: MediaBrowser Client=\"Cevlon Desktop\", Device=\"Desktop\", DeviceId=\"cevlon-desktop\", Version=\"1.0\", Token=\"$tokenHeader\"")
            } else if (hubBase.isNotEmpty() && hubToken.isNotBlank() && url.startsWith(hubBase, ignoreCase = true) && extraHeaders.keys.none { it.equals("Authorization", ignoreCase = true) }) {
                add("Authorization: Bearer $hubToken")
            }
            extraHeaders.forEach { (k, v) -> if (k.isNotBlank() && v.isNotBlank()) add("$k: $v") }
        }
        val framedHeaders = headers.joinToString(",") { entry ->
            if (entry.contains(',') || entry.contains('%') || entry.contains('"')) {
                "%${entry.toByteArray(Charsets.UTF_8).size}%$entry"
            } else entry
        }
        if (framedHeaders.isNotEmpty()) mpvHost.setProperty("http-header-fields", framedHeaders)
        mpvHost.setSpeed(playbackSpeed)
        mpvHost.setProperty("audio-pitch-correction", if (preservePitch) "yes" else "no")
        if (!audioLanguage.isNullOrBlank()) mpvHost.setProperty("alang", audioLanguage)
        if (statsForNerds) mpvHost.setProperty("osd-level", "3")
        audioStreamIndex?.let { mpvHost.setAudioTrack(it) }
        subtitleStreamIndex?.let { mpvHost.setSubtitleTrack(if (it < 0) null else it) }
        mpvHost.loadMedia(url, startSeconds = startSeconds, audioUrl = audioStreamUrl)
    } catch (e: RuntimeException) {
        DesktopLog.w(TAG, e) { "libmpv unavailable; keeping overlay state only" }
        _state.update { state ->
            state.copy(playback = state.playback?.copy(statusMessage = "libmpv not loaded: ${e.message}"))
        }
    }
}

internal fun DesktopAppController.publishPresenceAndSmtc(playback: ActivePlaybackState?) {
    if (playback == null) {
        discordRpc.clearActivity()
        smtcBridge.clear()
        return
    }
    val kind = when {
        playback.isAudioOnly -> DiscordPresenceKind.MUSIC
        !playback.videoId.isNullOrBlank() -> DiscordPresenceKind.VIDEO
        else -> DiscordPresenceKind.CINEMA
    }
    val subtitle = when {
        playback.isAudioOnly -> _state.value.activeTrack?.artist.orEmpty()
        !playback.videoId.isNullOrBlank() -> videoController.state.value.activeVideo?.channelName.orEmpty()
        else -> _state.value.vault.activeServer?.name.orEmpty()
    }
    discordRpc.updateActivity(
        DiscordPresenceActivity(
            kind = kind,
            title = playback.title,
            subtitle = subtitle,
            paused = playback.paused,
            positionSeconds = playback.positionSeconds,
            durationSeconds = playback.durationSeconds,
        ),
    )
    smtcBridge.publish(
        SmtcMetadata(
            title = playback.title,
            artist = subtitle,
            status = if (playback.paused) SmtcPlaybackStatus.PAUSED else SmtcPlaybackStatus.PLAYING,
            positionMs = (playback.positionSeconds * 1000.0).toLong(),
            durationMs = (playback.durationSeconds * 1000.0).toLong(),
            mediaType = if (playback.isAudioOnly) "music" else "video",
        ),
    )
}

private val ACCEPTED_DEEP_LINK_SCHEMES = setOf("cevlon", "faserf-app", "smarthome-launcher")

private fun parseQueryParams(rawQuery: String?): Map<String, String> {
    if (rawQuery.isNullOrBlank()) return emptyMap()
    return rawQuery.split('&').mapNotNull { part ->
        val idx = part.indexOf('=')
        if (idx <= 0) null
        else {
            val k = runCatching { java.net.URLDecoder.decode(part.substring(0, idx), Charsets.UTF_8) }.getOrDefault(part.substring(0, idx))
            val v = runCatching { java.net.URLDecoder.decode(part.substring(idx + 1), Charsets.UTF_8) }.getOrDefault(part.substring(idx + 1))
            k.lowercase() to v
        }
    }.toMap()
}

private fun normalizeToCanonicalScheme(raw: String): String {
    val idx = raw.indexOf("://")
    if (idx <= 0) return raw
    val scheme = raw.substring(0, idx).lowercase()
    return if (scheme in ACCEPTED_DEEP_LINK_SCHEMES) "faserf-app://${raw.substring(idx + 3)}" else raw
}

internal fun DesktopAppController.handleDeepLinkImpl(raw: String) {
    val trimmed = raw.trim()
    val canonicalForStore = normalizeToCanonicalScheme(trimmed)
    when (val storeTarget = de.faserf.plugin.PluginStoreDeepLink.parse(canonicalForStore)) {
        is de.faserf.plugin.PluginStoreTarget.InstallRepo -> {
            pluginHost.queueInstallRepo(storeTarget.repoUrl)
            navigate(DesktopRoute.STORE)
            return
        }
        is de.faserf.plugin.PluginStoreTarget.PluginDetail -> {
            pluginHost.selectPlugin(storeTarget.slug)
            navigate(DesktopRoute.STORE)
            return
        }
        is de.faserf.plugin.PluginStoreTarget.AudioExtension -> {
            pluginHost.selectTab("audio")
            navigate(DesktopRoute.STORE)
            return
        }
        is de.faserf.plugin.PluginStoreTarget.Overview -> {
            storeTarget.tab?.takeIf { it.isNotBlank() }?.let(pluginHost::selectTab)
            navigate(DesktopRoute.STORE)
            return
        }
        null -> Unit
    }
    val parsed = de.faserf.cinemaproto.settings.FaserfDeepLinks.parse(trimmed)
    if (parsed != null) {
        parsed.serverId?.takeIf { sid -> sid.isNotBlank() && _state.value.vault.servers.any { it.id == sid } }
            ?.let(::selectActiveServer)
        when (parsed) {
            is de.faserf.cinemaproto.settings.FaserfDeepLink.CinemaOpen -> {
                navigate(DesktopRoute.CINEMA)
                parsed.itemId?.takeIf { it.isNotBlank() }?.let { id ->
                    val match = _state.value.cinemaItems.firstOrNull { it.id == id }
                    showToast(match?.let { "Opened ${it.name}" } ?: "Opened Cinema item $id")
                }
            }
            is de.faserf.cinemaproto.settings.FaserfDeepLink.CinemaPlay -> {
                navigate(DesktopRoute.CINEMA)
                val startSec = (parsed.startMs ?: 0L).coerceAtLeast(0L) / 1000.0
                val targetId = parsed.itemId?.takeIf { it.isNotBlank() }
                    ?: if (parsed.mode == de.faserf.cinemaproto.settings.DeepLinkPlayMode.SHUFFLE) {
                        _state.value.cinemaItems.randomOrNull()?.id
                    } else null
                val server = _state.value.vault.activeServer
                if (targetId != null && server != null) {
                    val item = _state.value.cinemaItems.firstOrNull { it.id == targetId }
                    playVideo(
                        title = item?.name ?: "Media $targetId",
                        streamUrl = buildAuthenticatedStreamUrl(server, targetId),
                        startSeconds = startSec,
                        tokenHeader = server.token,
                        mediaItemId = targetId,
                    )
                }
            }
            is de.faserf.cinemaproto.settings.FaserfDeepLink.CinemaLive -> {
                navigate(DesktopRoute.CINEMA)
                val channelId = parsed.channelId?.takeIf { it.isNotBlank() }
                val server = _state.value.vault.activeServer
                if (channelId != null && server != null) {
                    val base = server.primaryBaseUrl.trim().trimEnd('/')
                    val tok = server.token?.takeIf { it.isNotBlank() }
                    val tuneUrl = if (tok != null) "$base/LiveTv/Channels/$channelId/stream?api_key=${URLEncoder.encode(tok, Charsets.UTF_8)}"
                    else "$base/LiveTv/Channels/$channelId/stream"
                    playVideo(title = "Live $channelId", streamUrl = tuneUrl, tokenHeader = server.token, mediaItemId = channelId)
                }
            }
            is de.faserf.cinemaproto.settings.FaserfDeepLink.MusicOpen -> {
                navigate(DesktopRoute.MUSIC)
                parsed.itemId?.takeIf { it.isNotBlank() }?.let { id ->
                    _state.update { it.copy(searchQuery = id) }
                }
            }
            is de.faserf.cinemaproto.settings.FaserfDeepLink.MusicPlay -> {
                navigate(DesktopRoute.MUSIC)
                val startSec = (parsed.startMs ?: 0L).coerceAtLeast(0L) / 1000.0
                if (parsed.mode == de.faserf.cinemaproto.settings.DeepLinkPlayMode.SHUFFLE && _state.value.musicQueue.size > 1) {
                    _state.update { it.copy(musicQueue = it.musicQueue.shuffled()) }
                }
                val itemId = parsed.itemId?.takeIf { it.isNotBlank() }
                val track = itemId?.let { id ->
                    _state.value.musicTracks.firstOrNull { it.id == id }
                        ?: _state.value.musicQueue.firstOrNull { it.id == id }
                }
                if (track != null) {
                    playMusicTrack(track, startSeconds = startSec)
                } else if (itemId != null) {
                    searchMusic(itemId)
                }
            }
            is de.faserf.cinemaproto.settings.FaserfDeepLink.Store -> {
                parsed.tab?.takeIf { it.isNotBlank() }?.let(pluginHost::selectTab)
                parsed.pluginSlug?.takeIf { it.isNotBlank() }?.let(pluginHost::selectPlugin)
                parsed.installRepoUrl?.takeIf { it.isNotBlank() }?.let(pluginHost::queueInstallRepo)
                navigate(DesktopRoute.STORE)
            }
            is de.faserf.cinemaproto.settings.FaserfDeepLink.VideoPlay -> {
                navigate(DesktopRoute.VIDEO)
                videoController.playItem(
                    DesktopVideoItem(parsed.videoId, parsed.videoId, "YouTube ${parsed.videoId}"),
                    startSeconds = parsed.startMs / 1000.0,
                )
            }
        }
        return
    }
    val uri = runCatching { java.net.URI(trimmed) }.getOrNull()
    val scheme = uri?.scheme?.lowercase()
    if (uri == null || scheme !in ACCEPTED_DEEP_LINK_SCHEMES) {
        navigate(DesktopRoute.HUB)
        return
    }
    val host = uri.host?.lowercase().orEmpty()
    val path = uri.path.orEmpty().trim('/').lowercase()
    val params = parseQueryParams(uri.rawQuery)
    if (host == "notif") {
        val key = params["key"].orEmpty().trim()
        when (path) {
            "reply" -> {
                val replyText = (params["replytext"] ?: params["text"] ?: params["reply"]).orEmpty().trim()
                if (key.isNotEmpty() && replyText.isNotEmpty()) {
                    runAsync {
                        val ok = phoneLink.replyNotification(key, replyText)
                        showToast(if (ok) "Reply sent" else "Reply failed")
                    }
                } else {
                    navigate(DesktopRoute.MESSAGING)
                }
            }
            "dismiss" -> if (key.isNotEmpty()) {
                runAsync { phoneLink.dismissNotification(key) }
            }
        }
        return
    }
    val route = when (host) {
        "phone-link", "phone_link" -> DesktopRoute.PHONE_LINK
        "streaming" -> DesktopRoute.STREAMING
        "messaging", "messages" -> DesktopRoute.MESSAGING
        "google-home", "google_home" -> DesktopRoute.GOOGLE_HOME
        "agents", "antigravity" -> DesktopRoute.AGENTS
        "hermes", "hermes-chat", "hermes_chat" -> DesktopRoute.HERMES_CHAT
        "switchcraft" -> DesktopRoute.SWITCHCRAFT
        "omnidesk" -> DesktopRoute.OMNIDESK
        "tv_remote", "tv-remote", "remote" -> DesktopRoute.TV_REMOTE
        "nexscore" -> DesktopRoute.NEXSCORE
        "routines", "routine_studio", "routine-studio" -> DesktopRoute.ROUTINES
        "video" -> DesktopRoute.VIDEO
        "cinema" -> DesktopRoute.CINEMA
        "music" -> DesktopRoute.MUSIC
        "store", "plugins" -> DesktopRoute.STORE
        "settings" -> DesktopRoute.SETTINGS
        else -> DesktopRoute.HUB
    }
    navigate(route)
}

internal fun DesktopAppController.createVideoController(
    http: okhttp3.OkHttpClient,
    scope: kotlinx.coroutines.CoroutineScope,
): DesktopVideoController = DesktopVideoController(
    http = http,
    scope = scope,
    baseUrlProvider = { _state.value.preferences.launcherAccountBaseUrl.ifBlank { _state.value.preferences.mediaHubBaseUrl } },
    tokenProvider = { getSecret("launcher_bearer_token") },
    onPlayResolved = { title, url, startSec, headers, speed, pitch, lang, stats, segs, audioUrl, videoId, audioOnly ->
        playVideo(
            title = title,
            streamUrl = url,
            startSeconds = startSec,
            extraHeaders = headers,
            playbackSpeed = speed,
            preservePitch = pitch,
            audioLanguage = lang,
            statsForNerds = stats,
            sponsorSegments = segs,
            audioStreamUrl = audioUrl,
            videoId = videoId,
            audioOnly = audioOnly,
        )
    },
    onSeekSeconds = { target ->
        mpvHost.seekAbsolute(target)
        _state.update { s -> s.copy(playback = s.playback?.copy(positionSeconds = target)) }
    },
    onToast = { msg -> _state.update { it.copy(toast = msg) } },
)

internal fun DesktopAppController.stepPlaybackSponsorCheck(current: ActivePlaybackState, pos: Double) {
    val posMs = (pos * 1000.0).toLong()
    val seg = DesktopMusicApi.findSkipTarget(posMs, _state.value.musicSkipSegments)
    val sbEval = if (current.videoSponsorSegments.isNotEmpty()) {
        evaluateSponsorAction(current.videoSponsorSegments, pos, videoController.state.value.settings.sponsorPolicy)
    } else {
        null
    }
    if (sbEval != null && sbEval.action == DesktopSponsorBlockDefaults.ACTION_AUTO_SKIP) {
        val targetSec = sbEval.segment.endSec
        mpvHost.seekAbsolute(targetSec)
        videoController.setSponsorNotice("Auto-skipped ${sbEval.segment.category}")
        _state.update { s ->
            val pb = s.playback ?: return@update s
            if (pb.streamUrl != current.streamUrl) return@update s
            s.copy(playback = pb.copy(positionSeconds = targetSec, introSkipTargetSec = null), toast = "Skipped ${sbEval.segment.category} segment")
        }
    } else if (seg != null) {
        val targetSec = seg.endMs / 1000.0
        mpvHost.seekAbsolute(targetSec)
        _state.update { s ->
            val pb = s.playback ?: return@update s
            if (pb.streamUrl != current.streamUrl) return@update s
            s.copy(playback = pb.copy(positionSeconds = targetSec, introSkipTargetSec = null), toast = "Skipped ${seg.category} segment")
        }
    } else {
        val skipTarget = sbEval?.segment?.endSec
        if (sbEval != null) videoController.setSponsorNotice("${sbEval.segment.category} (${sbEval.action})")
        else if (videoController.state.value.activeSponsorNotice.isNotEmpty()) videoController.setSponsorNotice("")
        _state.update { s ->
            val pb = s.playback ?: return@update s
            if (pb.streamUrl != current.streamUrl) return@update s
            s.copy(
                playback = pb.copy(
                    positionSeconds = pos,
                    durationSeconds = current.durationSeconds,
                    audioTracks = current.audioTracks,
                    subtitleTracks = current.subtitleTracks,
                    chapters = current.chapters,
                    statsSummary = current.statsSummary,
                    introSkipTargetSec = skipTarget,
                ),
            )
        }
    }
}

internal suspend fun DesktopAppController.handleIncomingCastCommand(command: CastCommand) {
    handleIncomingCastCommandFull(command)
}

internal fun MediaServerConfig.toCastServerAccess(): CastServerAccess? {
    val tok = token ?: return null
    return CastServerAccess(
        kind = if (kind == MediaServerKind.EMBY) CastServerKind.EMBY else CastServerKind.JELLYFIN,
        serverId = id,
        name = name,
        baseUrls = normalizedBaseUrls,
        token = tok,
        userId = userId.orEmpty(),
        userName = userName.orEmpty(),
        deviceId = deviceId,
    )
}
