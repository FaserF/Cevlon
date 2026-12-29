// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

enum class DesktopMusicDeepLinkKind {
    TRACK,
    EPISODE,
    ALBUM,
    PLAYLIST,
    ARTIST,
    SHOW,
    CHANNEL,
    BROWSE,
    JAM,
    SOCIAL_SESSION,
    BLEND,
    SHORT_LINK,
}

data class DesktopMusicDeepLinkRequest(
    val provider: String, // "spotify" | "youtube_music"
    val kind: DesktopMusicDeepLinkKind,
    val id: String,
    val rawUrl: String,
    val playlistId: String = "",
    val collabTokenPt: String = "",
)

data class DesktopMusicDeepLinkPreview(
    val request: DesktopMusicDeepLinkRequest,
    val title: String,
    val artist: String = "",
    val artworkUrl: String = "",
    val canonicalUrl: String = "",
    val tracks: List<DesktopMiniBarTrack> = emptyList(),
    val isSessionInvite: Boolean = false,
    val error: String = "",
)

data class DesktopSpotifyJamJoinResult(
    val roomCode: String,
    val modeLabel: String,
)

/**
 * Pure-JVM Desktop mirror of `de.faserf.mediacore.deeplink.MusicDeepLinkParser`
 * (since `de.faserf:media-core` is an Android library unavailable on Compose Desktop).
 */
object DesktopMusicDeepLinkParser {
    private val SHORT_HOSTS = setOf("spotify.link", "spoti.fi", "spotify.app.link", "link.tospotify.com")
    private val SPOTIFY_HOSTS = setOf("open.spotify.com", "play.spotify.com", "spotify.com")
    private val YT_ID_REGEX = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val INTL_PREFIX_REGEX = Regex("""^intl-[a-z]{2}$""", RegexOption.IGNORE_CASE)

    fun isSupportedMusicUrl(raw: String): Boolean = parse(raw) != null

    fun parse(rawInput: String): DesktopMusicDeepLinkRequest? {
        val clean = rawInput.trim()
        if (clean.isEmpty()) return null
        if (clean.startsWith("spotify:", ignoreCase = true)) return parseSpotifyUri(clean)
        val uri = runCatching { URI(clean) }.getOrNull() ?: return null
        val host = uri.host.orEmpty().lowercase().removePrefix("www.")
        val segs = uri.path.orEmpty().split('/').filter { it.isNotBlank() }
        val qs = parseQuery(uri.rawQuery.orEmpty())

        if (host in SHORT_HOSTS) {
            return DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.SHORT_LINK, segs.firstOrNull().orEmpty(), clean)
        }
        if (host in SPOTIFY_HOSTS) return parseSpotifyWeb(segs, qs, clean)
        if (host == "music.youtube.com") return parseYoutubeMusic(segs, qs, clean)
        if (host == "youtu.be") {
            val id = segs.firstOrNull().orEmpty()
            val list = qs["list"].orEmpty()
            if (YT_ID_REGEX.matches(id) && (list.startsWith("RDAMVM") || list.startsWith("OLAK5uy_") || list.startsWith("RD"))) {
                return DesktopMusicDeepLinkRequest("youtube_music", DesktopMusicDeepLinkKind.TRACK, id, clean, playlistId = list)
            }
        }
        return null
    }

    private fun parseSpotifyWeb(segs: List<String>, qs: Map<String, String>, raw: String): DesktopMusicDeepLinkRequest? {
        val effective = if (segs.firstOrNull()?.matches(INTL_PREFIX_REGEX) == true) segs.drop(1) else segs
        val head = effective.firstOrNull()?.lowercase().orEmpty()
        val collabPt = qs["pt"].orEmpty()
        return when (head) {
            "track" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.TRACK, it, raw, collabTokenPt = collabPt) }
            "episode" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.EPISODE, it, raw) }
            "album" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.ALBUM, it, raw) }
            "playlist" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.PLAYLIST, it, raw, collabTokenPt = collabPt) }
            "artist" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.ARTIST, it, raw) }
            "show" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.SHOW, it, raw) }
            "user" -> {
                val plIdx = effective.indexOfFirst { it.equals("playlist", true) }
                if (plIdx >= 0) effective.getOrNull(plIdx + 1)?.let {
                    DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.PLAYLIST, it, raw, collabTokenPt = collabPt)
                } else null
            }
            "jam" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.JAM, it, raw) }
            "socialsession" -> effective.getOrNull(1)?.let { DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.SOCIAL_SESSION, it, raw) }
            "blend" -> (effective.getOrNull(2) ?: effective.getOrNull(1))?.let {
                DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.BLEND, it, raw)
            }
            else -> null
        }
    }

    private fun parseYoutubeMusic(segs: List<String>, qs: Map<String, String>, raw: String): DesktopMusicDeepLinkRequest? {
        val head = segs.firstOrNull()?.lowercase().orEmpty()
        val v = qs["v"].orEmpty()
        val list = qs["list"].orEmpty()
        return when {
            head == "playlist" && list.isNotBlank() ->
                DesktopMusicDeepLinkRequest("youtube_music", DesktopMusicDeepLinkKind.PLAYLIST, list, raw, playlistId = list)
            head == "browse" && segs.size > 1 ->
                DesktopMusicDeepLinkRequest("youtube_music", DesktopMusicDeepLinkKind.BROWSE, segs[1], raw)
            head == "channel" && segs.size > 1 ->
                DesktopMusicDeepLinkRequest("youtube_music", DesktopMusicDeepLinkKind.CHANNEL, segs[1], raw)
            head == "podcast" && segs.size > 1 ->
                DesktopMusicDeepLinkRequest("youtube_music", DesktopMusicDeepLinkKind.SHOW, segs[1], raw)
            YT_ID_REGEX.matches(v) ->
                DesktopMusicDeepLinkRequest("youtube_music", DesktopMusicDeepLinkKind.TRACK, v, raw, playlistId = list)
            list.isNotBlank() ->
                DesktopMusicDeepLinkRequest("youtube_music", DesktopMusicDeepLinkKind.PLAYLIST, list, raw, playlistId = list)
            else -> null
        }
    }

    private fun parseSpotifyUri(raw: String): DesktopMusicDeepLinkRequest? {
        val parts = raw.removePrefix("spotify:").removePrefix("SPOTIFY:").split(':').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val head = parts[0].lowercase()
        val id = parts.getOrNull(if (head == "user" && parts.size >= 4 && parts[2].equals("playlist", true)) 3 else 1).orEmpty()
        if (id.isBlank()) return null
        val kind = when (head) {
            "track" -> DesktopMusicDeepLinkKind.TRACK
            "episode" -> DesktopMusicDeepLinkKind.EPISODE
            "album" -> DesktopMusicDeepLinkKind.ALBUM
            "playlist", "user" -> DesktopMusicDeepLinkKind.PLAYLIST
            "artist" -> DesktopMusicDeepLinkKind.ARTIST
            "show" -> DesktopMusicDeepLinkKind.SHOW
            "jam" -> DesktopMusicDeepLinkKind.JAM
            "socialsession" -> DesktopMusicDeepLinkKind.SOCIAL_SESSION
            "blend" -> DesktopMusicDeepLinkKind.BLEND
            else -> return null
        }
        return DesktopMusicDeepLinkRequest("spotify", kind, id, raw)
    }

    private fun parseQuery(raw: String): Map<String, String> =
        raw.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else runCatching {
                URLDecoder.decode(part.substring(0, eq), Charsets.UTF_8.name()) to
                    URLDecoder.decode(part.substring(eq + 1), Charsets.UTF_8.name())
            }.getOrNull()
        }.toMap()
}

/**
 * Pure-JVM Desktop mirror of `de.faserf.mediacore.deeplink.MusicDeepLinkResolver`.
 * Resolves metadata via Media Hub `/api/v1/resolve/deeplink` first, then oEmbed fallback,
 * and bridges Spotify Jam / Social Session / Blend invites via `/api/v1/together/spotify-jam`.
 */
object DesktopMusicDeepLinkResolver {
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val htmlUrlRe = Regex(
        """https?://open\.spotify\.com/(?:intl-[a-z]{2}/)?(?:track|album|playlist|artist|show|episode|jam|socialsession|blend/[a-z-]+)/[A-Za-z0-9_-]+[^\s"'<>\\]*""",
        RegexOption.IGNORE_CASE,
    )
    private val noRedirectHttp: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(false)
            .build()
    }

    suspend fun resolvePreview(
        rawUrl: String,
        mediaHubUrl: String = "",
        mediaHubToken: String = "",
        httpClient: OkHttpClient = noRedirectHttp,
    ): DesktopMusicDeepLinkPreview = withContext(Dispatchers.IO) {
        val baseReq = DesktopMusicDeepLinkParser.parse(rawUrl)
            ?: return@withContext DesktopMusicDeepLinkPreview(
                request = DesktopMusicDeepLinkRequest("spotify", DesktopMusicDeepLinkKind.SHORT_LINK, "", rawUrl),
                title = "Unsupported Link",
                error = "Could not parse Spotify or YouTube Music URL.",
            )

        val hub = mediaHubUrl.trim().trimEnd('/')
        if (hub.isNotBlank()) {
            resolveViaMediaHub(baseReq, hub, mediaHubToken, httpClient)?.let { return@withContext it }
        }

        val effectiveReq = if (baseReq.kind == DesktopMusicDeepLinkKind.SHORT_LINK) {
            DesktopMusicDeepLinkParser.parse(unshortenLocally(baseReq.rawUrl, httpClient)) ?: baseReq
        } else baseReq

        if (effectiveReq.kind in setOf(
                DesktopMusicDeepLinkKind.JAM,
                DesktopMusicDeepLinkKind.SOCIAL_SESSION,
                DesktopMusicDeepLinkKind.BLEND,
            )
        ) {
            val label = when (effectiveReq.kind) {
                DesktopMusicDeepLinkKind.JAM -> "Spotify Jam Invite"
                DesktopMusicDeepLinkKind.SOCIAL_SESSION -> "Spotify Social Session"
                else -> "Spotify Blend Invite"
            }
            return@withContext DesktopMusicDeepLinkPreview(
                request = effectiveReq,
                title = "$label (${effectiveReq.id.take(8)})",
                artist = "Hybrid Spotify Bridge + Cevlon Together",
                canonicalUrl = effectiveReq.rawUrl,
                isSessionInvite = true,
            )
        }
        if (effectiveReq.provider == "spotify") return@withContext resolveSpotifyFallback(effectiveReq, httpClient)
        resolveYoutubeFallback(effectiveReq, httpClient)
    }

    suspend fun joinSpotifyJamHybrid(
        preview: DesktopMusicDeepLinkPreview,
        mediaHubUrl: String,
        mediaHubToken: String = "",
        httpClient: OkHttpClient = noRedirectHttp,
    ): DesktopSpotifyJamJoinResult = withContext(Dispatchers.IO) {
        val req = preview.request
        var roomCode = "jam-${req.id.replace(Regex("[^A-Za-z0-9_-]"), "").take(20).ifBlank { "session" }}"
        var modeLabel = "Cevlon Together fallback"
        val hub = mediaHubUrl.trim().trimEnd('/')
        if (hub.isNotBlank()) {
            runCatching {
                val payload = JSONObject()
                    .put("session_id", req.id)
                    .put("raw_url", req.rawUrl)
                    .put("title", preview.title)
                    .put("kind", req.kind.name.lowercase())
                    .toString()
                    .toRequestBody(jsonMedia)
                val builder = Request.Builder().url("$hub/api/v1/together/spotify-jam").post(payload)
                if (mediaHubToken.isNotBlank()) builder.header("Authorization", "Bearer $mediaHubToken")
                httpClient.newCall(builder.build()).execute().use { resp ->
                    if (resp.isSuccessful) {
                        val obj = JSONObject(resp.body?.string().orEmpty())
                        roomCode = obj.optString("room_code").ifBlank { roomCode }
                        modeLabel = if (obj.optString("mode") == "hybrid_connected") {
                            "Spotify Bridge + Together"
                        } else {
                            "Cevlon Together"
                        }
                    }
                }
            }
        }
        DesktopSpotifyJamJoinResult(roomCode = roomCode, modeLabel = modeLabel)
    }

    fun previewAsTrack(preview: DesktopMusicDeepLinkPreview): DesktopMiniBarTrack =
        preview.tracks.firstOrNull() ?: DesktopMiniBarTrack(
            id = if (preview.request.provider == "youtube_music") preview.request.id
            else "spotify:${preview.request.kind.name.lowercase()}:${preview.request.id}",
            title = preview.title,
            artist = preview.artist,
            streamUrl = preview.canonicalUrl.ifBlank { preview.request.rawUrl },
            artworkUrl = preview.artworkUrl,
            provider = preview.request.provider,
        )

    private fun resolveViaMediaHub(
        baseReq: DesktopMusicDeepLinkRequest,
        baseUrl: String,
        token: String,
        http: OkHttpClient,
    ): DesktopMusicDeepLinkPreview? {
        val body = JSONObject().put("url", baseReq.rawUrl).toString().toRequestBody(jsonMedia)
        val reqBuilder = Request.Builder().url("$baseUrl/api/v1/resolve/deeplink").post(body)
        if (token.isNotBlank()) reqBuilder.header("Authorization", "Bearer $token")
        return runCatching {
            http.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val obj = JSONObject(resp.body?.string().orEmpty())
                if (!obj.optBoolean("ok", false)) return@use null
                val canonical = obj.optString("canonical_url").ifBlank { baseReq.rawUrl }
                val parsed = DesktopMusicDeepLinkParser.parse(canonical) ?: baseReq
                val arr = obj.optJSONArray("tracks")
                val tracks = buildList {
                    if (arr != null) for (i in 0 until arr.length()) {
                        val t = arr.optJSONObject(i) ?: continue
                        add(
                            DesktopMiniBarTrack(
                                id = t.optString("id", t.optString("uri")),
                                title = t.optString("title"),
                                artist = t.optString("artist"),
                                album = t.optString("album"),
                                streamUrl = t.optString("stream_url", t.optString("uri", t.optString("id"))),
                                artworkUrl = t.optString("artwork_url", t.optString("artwork")),
                                durationSec = t.optDouble("duration_s", 0.0),
                                provider = obj.optString("provider", parsed.provider),
                            ),
                        )
                    }
                }
                DesktopMusicDeepLinkPreview(
                    request = parsed,
                    title = obj.optString("title").ifBlank { baseReq.id },
                    artist = obj.optString("artist"),
                    artworkUrl = obj.optString("artwork_url"),
                    canonicalUrl = canonical,
                    tracks = tracks,
                    isSessionInvite = obj.optBoolean("is_session_invite", false),
                )
            }
        }.getOrNull()
    }

    private fun resolveSpotifyFallback(req: DesktopMusicDeepLinkRequest, http: OkHttpClient): DesktopMusicDeepLinkPreview {
        val canonical = "https://open.spotify.com/${req.kind.name.lowercase()}/${req.id}"
        val encoded = URLEncoder.encode(canonical, Charsets.UTF_8.name())
        val oembed = fetchJson("https://open.spotify.com/oembed?url=$encoded", http)
        val kindLabel = req.kind.name.lowercase().replaceFirstChar { it.uppercase() }
        val title = oembed?.optString("title").orEmpty().ifBlank { "Spotify $kindLabel" }
        val artist = oembed?.optString("author_name").orEmpty()
        val art = oembed?.optString("thumbnail_url").orEmpty()
        val track = DesktopMiniBarTrack(
            id = "spotify:${req.kind.name.lowercase()}:${req.id}",
            title = title,
            artist = artist,
            streamUrl = "spotify:${req.kind.name.lowercase()}:${req.id}",
            artworkUrl = art,
            provider = "spotify",
        )
        val singleTrack = req.kind == DesktopMusicDeepLinkKind.TRACK || req.kind == DesktopMusicDeepLinkKind.EPISODE
        return DesktopMusicDeepLinkPreview(req, title, artist, art, canonical, if (singleTrack) listOf(track) else emptyList())
    }

    private fun resolveYoutubeFallback(req: DesktopMusicDeepLinkRequest, http: OkHttpClient): DesktopMusicDeepLinkPreview {
        val ytUrl = if (req.kind == DesktopMusicDeepLinkKind.TRACK) "https://www.youtube.com/watch?v=${req.id}" else req.rawUrl
        val encoded = URLEncoder.encode(ytUrl, Charsets.UTF_8.name())
        val oembed = fetchJson("https://www.youtube.com/oembed?format=json&url=$encoded", http)
        val kindLabel = req.kind.name.lowercase().replaceFirstChar { it.uppercase() }
        val title = oembed?.optString("title").orEmpty().ifBlank {
            if (req.kind == DesktopMusicDeepLinkKind.TRACK) req.id else "YouTube Music $kindLabel"
        }
        val artist = oembed?.optString("author_name").orEmpty()
        val art = oembed?.optString("thumbnail_url").orEmpty().ifBlank {
            if (req.kind == DesktopMusicDeepLinkKind.TRACK) "https://i.ytimg.com/vi/${req.id}/hqdefault.jpg" else ""
        }
        val tracks = if (req.kind == DesktopMusicDeepLinkKind.TRACK) {
            listOf(
                DesktopMiniBarTrack(
                    id = req.id,
                    title = title,
                    artist = artist,
                    streamUrl = "https://music.youtube.com/watch?v=${req.id}",
                    artworkUrl = art,
                    provider = "youtube_music",
                    videoId = req.id,
                ),
            )
        } else emptyList()
        return DesktopMusicDeepLinkPreview(req, title, artist, art, req.rawUrl, tracks)
    }

    private fun unshortenLocally(rawUrl: String, http: OkHttpClient): String {
        var current = rawUrl
        repeat(6) {
            val req = Request.Builder().url(current).header("User-Agent", "Mozilla/5.0").get().build()
            val next = runCatching {
                http.newCall(req).execute().use { resp ->
                    val loc = resp.header("Location")?.trim().orEmpty()
                    if (loc.isNotBlank()) return@use loc
                    htmlUrlRe.find(resp.body?.string()?.take(32768).orEmpty())?.value.orEmpty()
                }
            }.getOrDefault("")
            if (next.isBlank()) return current
            if (next.startsWith("spotify:") || next.contains("open.spotify.com")) return next
            current = next
        }
        return current
    }

    private fun fetchJson(url: String, http: OkHttpClient): JSONObject? = runCatching {
        http.newCall(Request.Builder().url(url).get().build()).execute().use { resp ->
            if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
        }
    }.getOrNull()
}
