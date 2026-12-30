package de.faserf.desktop.state

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/** First-class native music providers unified inside Desktop Music (zero external app launches). */
enum class DesktopMusicProvider(val wire: String, val label: String) {
    ALL("all", "All"),
    SPOTIFY("spotify", "Spotify"),
    YOUTUBE_MUSIC("youtube_music", "YouTube Music"),
    JELLYFIN_EMBY("jellyfin", "Jellyfin & Emby"),
    SOUNDCLOUD("soundcloud", "SoundCloud"),
    RADIO("radio", "Radio"),
    ;

    companion object {
        fun fromWire(value: String?): DesktopMusicProvider =
            entries.firstOrNull { it.wire.equals(value?.trim(), ignoreCase = true) } ?: ALL
    }
}

data class DesktopMusicTrack(
    val id: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationMs: Long = 0L,
    val provider: DesktopMusicProvider = DesktopMusicProvider.ALL,
    val artworkUrl: String? = null,
    val streamUrl: String? = null,
)

data class DesktopLyricsLine(val timeMs: Long, val text: String)

data class DesktopSkipSegment(val startMs: Long, val endMs: Long, val category: String)

/**
 * Pure JVM client matching `MediaHubMultiProviderApi` HTTP endpoints for 100% native
 * multi-provider music (Spotify, YouTube Music, SoundCloud, Radio) with Range-stream playback,
 * synced lyrics, and SponsorBlock segments.
 */
class DesktopMusicApi(
    private val http: OkHttpClient = OkHttpClient(),
) {
    suspend fun search(
        baseUrl: String,
        query: String,
        provider: DesktopMusicProvider = DesktopMusicProvider.ALL,
        limit: Int = 30,
        authToken: String? = null,
    ): List<DesktopMusicTrack> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty() || query.isBlank()) return@withContext emptyList()
        val encoded = URLEncoder.encode(query.trim(), Charsets.UTF_8)
        val sourceParam = if (provider == DesktopMusicProvider.ALL) "" else "&source=${provider.wire}"
        val url = "$base/api/v1/search?q=$encoded&limit=$limit&item_type=track$sourceParam"
        parseTracks(fetchJson(url, authToken))
    }

    suspend fun fetchLibrarySection(
        baseUrl: String,
        section: String = "home",
        offset: Int = 0,
        limit: Int = 2000,
        authToken: String? = null,
    ): List<DesktopMusicTrack> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return@withContext emptyList()
        val safeOffset = offset.coerceAtLeast(0)
        val safeLimit = limit.coerceIn(1, 2000)
        val url = "$base/api/v1/library?section=${URLEncoder.encode(section, Charsets.UTF_8)}&offset=$safeOffset&limit=$safeLimit"
        parseTracks(fetchJson(url, authToken))
    }

    fun resolveStreamUrl(
        baseUrl: String,
        track: DesktopMusicTrack,
        qualityKbps: Int = 320,
    ): String {
        track.streamUrl?.takeIf { it.isNotBlank() }?.let { return it }
        val base = baseUrl.trim().trimEnd('/')
        val id = URLEncoder.encode(track.id, Charsets.UTF_8)
        val extra = buildString {
            if (track.title.isNotBlank()) append("&title=${URLEncoder.encode(track.title, Charsets.UTF_8)}")
            if (track.artist.isNotBlank()) append("&artist=${URLEncoder.encode(track.artist, Charsets.UTF_8)}")
        }
        return "$base/api/v1/playback/stream?id=$id&source=${track.provider.wire}&quality=$qualityKbps$extra"
    }

    suspend fun fetchLyrics(
        baseUrl: String,
        title: String,
        artist: String,
        durationMs: Long,
        authToken: String? = null,
    ): List<DesktopLyricsLine> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty()) return@withContext emptyList()
        val q = "title=${URLEncoder.encode(title, Charsets.UTF_8)}&artist=${URLEncoder.encode(artist, Charsets.UTF_8)}&duration_ms=$durationMs"
        val json = try {
            fetchJson("$base/api/v1/lyrics?$q", authToken)
        } catch (_: IOException) {
            null
        }
        val hubLines = json?.let(::parseLyrics).orEmpty()
        if (hubLines.isNotEmpty()) return@withContext hubLines
        fetchLrclibFallback(title, artist, durationMs)
    }

    private fun fetchLrclibFallback(title: String, artist: String, durationMs: Long): List<DesktopLyricsLine> {
        val cleanTitle = title.trim()
        if (cleanTitle.isEmpty()) return emptyList()
        val encTitle = URLEncoder.encode(cleanTitle, Charsets.UTF_8)
        val encArtist = URLEncoder.encode(artist.trim(), Charsets.UTF_8)
        val durParam = if (durationMs > 0L) "&duration=${durationMs / 1000L}" else ""
        val url = "https://lrclib.net/api/get?track_name=$encTitle&artist_name=$encArtist$durParam"
        val obj = runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "Cevlon-Desktop/1.0").get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) null else JSONObject(resp.body?.string().orEmpty())
            }
        }.getOrNull() ?: return emptyList()
        val synced = obj.optString("syncedLyrics").trim()
        if (synced.isNotEmpty()) {
            val rx = Regex("""\[(\d{1,2}):(\d{2})(?:\.(\d{1,3}))?](.*)""")
            val parsed = synced.lineSequence().mapNotNull { line ->
                val m = rx.matchEntire(line.trim()) ?: return@mapNotNull null
                val mins = m.groupValues[1].toLongOrNull() ?: 0L
                val secs = m.groupValues[2].toLongOrNull() ?: 0L
                val frac = m.groupValues[3]
                val ms = when (frac.length) { 0 -> 0L; 1 -> frac.toLong() * 100L; 2 -> frac.toLong() * 10L; else -> frac.take(3).toLong() }
                val text = m.groupValues[4].trim()
                if (text.isEmpty()) null else DesktopLyricsLine(timeMs = mins * 60_000L + secs * 1_000L + ms, text = text)
            }.toList()
            if (parsed.isNotEmpty()) return parsed
        }
        return obj.optString("plainLyrics").lines().map { it.trim() }.filter { it.isNotEmpty() }
            .mapIndexed { idx, text -> DesktopLyricsLine(timeMs = idx * 3_000L, text = text) }
    }

    suspend fun fetchSkipSegments(
        baseUrl: String,
        trackId: String,
        provider: DesktopMusicProvider,
        authToken: String? = null,
    ): List<DesktopSkipSegment> = withContext(Dispatchers.IO) {
        val base = baseUrl.trim().trimEnd('/')
        if (base.isEmpty() || trackId.isBlank()) return@withContext emptyList()
        val id = URLEncoder.encode(trackId, Charsets.UTF_8)
        val json = try {
            fetchJson("$base/api/v1/video/sponsorblock?video_id=$id&source=${provider.wire}", authToken)
        } catch (_: IOException) {
            return@withContext emptyList()
        }
        parseSkipSegments(json)
    }

    fun filterByProvider(tracks: List<DesktopMusicTrack>, provider: DesktopMusicProvider): List<DesktopMusicTrack> =
        if (provider == DesktopMusicProvider.ALL) tracks else tracks.filter { it.provider == provider }

    private fun fetchJson(url: String, authToken: String?): JSONObject {
        val builder = Request.Builder().url(url).get()
        if (!authToken.isNullOrBlank()) builder.header("Authorization", "Bearer $authToken")
        http.newCall(builder.build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("Music API returned HTTP ${response.code}")
            val body = response.body?.string().orEmpty()
            return if (body.isBlank()) JSONObject() else JSONObject(body)
        }
    }

    companion object {
        fun parseTracks(json: JSONObject): List<DesktopMusicTrack> {
            val array = json.optJSONArray("items") ?: json.optJSONArray("tracks") ?: JSONArray()
            return buildList {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    if (id.isBlank()) continue
                    add(
                        DesktopMusicTrack(
                            id = id,
                            title = obj.optString("title", "Untitled"),
                            artist = obj.optString("artist", "Unknown Artist"),
                            album = obj.optString("album", ""),
                            durationMs = obj.optLong("duration_ms", obj.optLong("durationMs", 0L)),
                            provider = DesktopMusicProvider.fromWire(obj.optString("source", obj.optString("provider"))),
                            artworkUrl = obj.optString("artwork_url", obj.optString("artworkUrl")).takeIf { it.isNotBlank() },
                            streamUrl = obj.optString("stream_url", obj.optString("streamUrl")).takeIf { it.isNotBlank() },
                        ),
                    )
                }
            }
        }

        fun parseLyrics(json: JSONObject): List<DesktopLyricsLine> {
            val lines = json.optJSONArray("lines") ?: return emptyList()
            return buildList {
                for (i in 0 until lines.length()) {
                    val obj = lines.optJSONObject(i) ?: continue
                    val text = obj.optString("text")
                    if (text.isBlank()) continue
                    add(DesktopLyricsLine(timeMs = obj.optLong("time_ms", obj.optLong("timeMs", 0L)), text = text))
                }
            }
        }

        fun parseSkipSegments(json: JSONObject): List<DesktopSkipSegment> {
            val arr = json.optJSONArray("segments") ?: return emptyList()
            return buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val start = obj.optLong("start_ms", obj.optLong("startMs", -1L))
                    val end = obj.optLong("end_ms", obj.optLong("endMs", -1L))
                    if (start < 0L || end <= start) continue
                    add(DesktopSkipSegment(start, end, obj.optString("category", "sponsor")))
                }
            }
        }

        /** Returns the segment endMs if [positionMs] falls inside a SponsorBlock skip segment, else null. */
        fun findSkipTarget(positionMs: Long, segments: List<DesktopSkipSegment>): DesktopSkipSegment? =
            segments.firstOrNull { positionMs >= it.startMs && positionMs < it.endMs - 500L }

        /** Returns the index of the active synced lyric line for [positionMs], or -1 if before first line. */
        fun activeLyricIndex(positionMs: Long, lines: List<DesktopLyricsLine>): Int {
            var idx = -1
            for (i in lines.indices) {
                if (lines[i].timeMs <= positionMs) idx = i else break
            }
            return idx
        }
    }
}
