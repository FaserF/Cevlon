// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import java.net.URI
import java.net.URLDecoder

internal data class ParsedHttpDeepLink(
    val target: String,
    val videoId: String? = null,
    val trackId: String? = null,
    val movieId: String? = null,
    val serverId: String? = null,
    val isDirectPlay: Boolean = false,
)

/**
 * Pure JVM-testable parser for HTTP(S) App Links (YouTube/Shorts, Instagram Reels, TikTok,
 * Spotify, YouTube Music, TMDB, IMDB, private base hosts, and configured Jellyfin/Emby servers).
 */
internal object HttpDeepLinkParser {
    private val URL_EXTRACT_REGEX = Regex(
        """\b(?:(?:https?|faserf-app|cevlon|smarthome-launcher)://[^\s<>"]+|spotify:[A-Za-z0-9:_-]+)""",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_PUNCT = charArrayOf('.', ',', ';', ')', ']', '>', '!', '?', '\'', '"')

    /** Extracts the first routable deep-link URL from shared `ACTION_SEND` text. */
    fun extractFirstRoutableUrl(rawText: String?): String? {
        if (rawText.isNullOrBlank()) return null
        val match = URL_EXTRACT_REGEX.find(rawText) ?: return null
        return match.value.trimEnd(*TRAILING_PUNCT).takeIf { it.isNotBlank() }
    }

    /** Routes verified public, private, and user-configured Jellyfin/Emby HTTP(S) hosts. */
    fun resolveHttpTarget(
        host: String,
        privateBaseHost: String = BuildConfig.APP_LINK_PRIVATE_HOST,
        extraJellyfinHosts: Set<String> = emptySet(),
    ): String? {
        val h = normalizeHost(host)
        if (h.isEmpty()) return null
        val normalizedJellyfinHosts = extraJellyfinHosts.mapNotNull { normalizeHost(it).takeIf(String::isNotEmpty) }.toSet()
        if (h in normalizedJellyfinHosts) return "cinema"
        return when {
            h == "instagram.com" || h == "m.instagram.com" ||
                h == "tiktok.com" || h == "m.tiktok.com" || h == "vm.tiktok.com" || h == "vt.tiktok.com" -> "shorts"
            h == "youtube.com" || h == "m.youtube.com" || h == "youtu.be" -> "video"
            h == "music.youtube.com" || h == "open.spotify.com" || h == "play.spotify.com" ||
                h == "spotify.com" || h == "spotify.link" || h == "spoti.fi" ||
                h == "spotify.app.link" || h == "link.tospotify.com" -> "music"
            h == "t.me" || h == "wa.me" -> "messaging_hub"
            h == "imdb.com" || h == "themoviedb.org" -> "cinema"
            privateBaseHost.isNotBlank() && (h == privateBaseHost || h.endsWith(".$privateBaseHost")) -> {
                val sub = h.removeSuffix(".$privateBaseHost")
                when {
                    sub.startsWith("ha") -> "settings"
                    sub.startsWith("hermes") || sub.startsWith("jarvis") -> "hermes"
                    sub.startsWith("media") || sub.startsWith("music") -> "music"
                    sub.startsWith("jellyfin") || sub.startsWith("emby") || sub.startsWith("cinema") -> "cinema"
                    else -> "settings"
                }
            }
            else -> null
        }
    }

    fun parseHttpDeepLink(
        rawUrl: String,
        privateBaseHost: String = BuildConfig.APP_LINK_PRIVATE_HOST,
        extraJellyfinHosts: Set<String> = emptySet(),
    ): ParsedHttpDeepLink? {
        val parsed = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return null
        val host = normalizeHost(parsed.host.orEmpty())
        val target = resolveHttpTarget(host, privateBaseHost, extraJellyfinHosts) ?: return null
        val segs = parsed.path.orEmpty().split('/').filter { it.isNotBlank() }
        val query = parseQueryParams(parsed.rawQuery.orEmpty())
        val fragment = parsed.rawFragment.orEmpty()
        val fragmentPath = fragment.substringBefore('?').lowercase()
        val fragmentQuery = if ('?' in fragment) parseQueryParams(fragment.substringAfter('?')) else emptyMap()

        val isYouTubeShortPath = (host == "youtube.com" || host == "m.youtube.com") &&
            segs.firstOrNull().equals("shorts", ignoreCase = true)
        val effectiveTarget = if (isYouTubeShortPath) "shorts" else target

        val videoId = when (host) {
            "youtu.be" -> segs.firstOrNull()
            "youtube.com", "m.youtube.com" -> query["v"]
                ?: if (segs.firstOrNull()?.lowercase() in setOf("shorts", "live", "embed")) segs.getOrNull(1) else null
            "instagram.com", "m.instagram.com" -> {
                val idx = segs.indexOfFirst { it.lowercase() in setOf("reel", "reels") }
                if (idx >= 0) segs.getOrNull(idx + 1) else null
            }
            "tiktok.com", "m.tiktok.com" -> {
                val videoIdx = segs.indexOfFirst { it.equals("video", ignoreCase = true) || it.equals("v", ignoreCase = true) }
                if (videoIdx >= 0) segs.getOrNull(videoIdx + 1)?.removeSuffix(".html") else null
            }
            "vm.tiktok.com", "vt.tiktok.com" -> segs.firstOrNull()
            else -> null
        }?.takeIf { it.isNotBlank() }

        val trackId = when (host) {
            "open.spotify.com", "play.spotify.com", "spotify.com" -> {
                val eff = if (segs.firstOrNull()?.matches(Regex("""intl-[a-z]{2}""", RegexOption.IGNORE_CASE)) == true) segs.drop(1) else segs
                val idx = eff.indexOfFirst { it in setOf("track", "album", "playlist", "episode", "artist", "show", "jam", "socialsession", "blend") }
                if (idx >= 0) eff.getOrNull(idx + 1) ?: eff.lastOrNull() else null
            }
            "spotify.link", "spoti.fi", "spotify.app.link", "link.tospotify.com" -> segs.firstOrNull()
            "music.youtube.com" -> query["v"] ?: query["list"] ?: if (segs.firstOrNull()?.lowercase() in setOf("browse", "channel", "podcast")) segs.getOrNull(1) else null
            else -> null
        }?.takeIf { it.isNotBlank() }

        val isJellyfinOrCinema = effectiveTarget == "cinema"
        val jellyfinId = if (isJellyfinOrCinema) parseJellyfinItemId(segs, query, fragmentPath, fragmentQuery) else null
        val movieId = when (host) {
            "themoviedb.org" -> {
                val idx = segs.indexOfFirst { it == "movie" || it == "tv" }
                if (idx >= 0) segs.getOrNull(idx + 1)?.substringBefore('-') else null
            }
            "imdb.com" -> {
                val idx = segs.indexOf("title")
                if (idx >= 0) segs.getOrNull(idx + 1) else null
            }
            else -> jellyfinId
        }?.takeIf { it.isNotBlank() }

        val serverId = if (isJellyfinOrCinema) {
            (fragmentQuery["serverId"] ?: fragmentQuery["serverid"] ?: query["serverId"] ?: query["serverid"] ?: query["server"])
                ?.takeIf { it.isNotBlank() }
        } else null

        val isDirectPlay = isJellyfinOrCinema && (
            segs.any { it.equals("play", ignoreCase = true) } ||
                fragmentPath.endsWith("/play") ||
                fragmentPath == "!/play" ||
                fragmentPath == "/play"
            )

        return ParsedHttpDeepLink(
            target = effectiveTarget,
            videoId = videoId,
            trackId = trackId,
            movieId = movieId,
            serverId = serverId,
            isDirectPlay = isDirectPlay,
        )
    }

    private fun parseJellyfinItemId(
        segs: List<String>,
        query: Map<String, String>,
        fragmentPath: String,
        fragmentQuery: Map<String, String>,
    ): String? {
        val fromFrag = fragmentQuery["id"] ?: fragmentQuery["itemId"] ?: fragmentQuery["itemid"]
        if (!fromFrag.isNullOrBlank() &&
            (fragmentPath.contains("details") || fragmentPath.contains("item") || fragmentPath.contains("video") || fragmentPath.contains("play") || fragmentPath.isNotBlank())
        ) {
            return fromFrag
        }
        val itemsIdx = segs.indexOfFirst { it.equals("items", ignoreCase = true) || it.equals("videos", ignoreCase = true) }
        if (itemsIdx >= 0) {
            val candidate = segs.getOrNull(itemsIdx + 1)
            if (!candidate.isNullOrBlank()) return candidate
        }
        return (query["id"] ?: query["itemId"] ?: query["itemid"])?.takeIf { it.isNotBlank() }
    }

    fun normalizeHost(raw: String): String {
        val trimmed = raw.trim().lowercase()
        val extracted = if (trimmed.contains("://")) {
            runCatching { URI(trimmed).host.orEmpty() }.getOrDefault(trimmed)
        } else {
            trimmed.substringBefore('/').substringBefore(':')
        }
        return extracted.lowercase().removePrefix("www.")
    }

    fun parseQueryParams(rawQuery: String): Map<String, String> {
        if (rawQuery.isBlank()) return emptyMap()
        return rawQuery.split('&').mapNotNull { part ->
            val eq = part.indexOf('=')
            if (eq <= 0) null
            else {
                val k = runCatching { URLDecoder.decode(part.substring(0, eq), "UTF-8") }.getOrDefault(part.substring(0, eq))
                val v = runCatching { URLDecoder.decode(part.substring(eq + 1), "UTF-8") }.getOrDefault(part.substring(eq + 1))
                k to v
            }
        }.toMap()
    }
}
