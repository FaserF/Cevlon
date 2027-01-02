package de.faserf.mediahub.controller

import android.content.Context
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class RadioStationItem(
    val stationUuid: String,
    val name: String,
    val streamUrl: String,
    val country: String = "",
    val codec: String = "MP3",
    val bitrate: Int = 0,
    val favicon: String = "",
)

data class LocalAudioItem(
    val id: String,
    val title: String,
    val artist: String,
    val uri: String,
    val durationMs: Long,
    val folder: String = "",
)

/** Default-excludes messaging/voice-note/system audio folders until explicitly enabled by the user. */
object LocalFolderExclusions {
    private const val PREFS_NAME = "cevlon_local_folder_exclusions"
    private const val KEY_HIDDEN = "hidden_folders"
    private const val KEY_SEEN = "seen_folders"
    private val AUTO_HIDE_RE = Regex(
        "(?i)(?:whatsapp|telegram|signal|messenger|recordings?|voice|notifications|ringtones|alarms|call)",
    )

    fun isDefaultHidden(folderName: String): Boolean =
        folderName.isNotBlank() && AUTO_HIDE_RE.containsMatchIn(folderName)

    fun shouldExclude(context: Context, folderName: String): Boolean {
        val norm = folderName.trim()
        if (norm.isEmpty()) return false
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val seen = prefs.getStringSet(KEY_SEEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        val hidden = prefs.getStringSet(KEY_HIDDEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (seen.add(norm)) {
            if (isDefaultHidden(norm)) hidden.add(norm)
            prefs.edit().putStringSet(KEY_SEEN, seen).putStringSet(KEY_HIDDEN, hidden).apply()
        }
        return norm in hidden
    }

    fun listHidden(context: Context): Set<String> =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getStringSet(KEY_HIDDEN, emptySet())
            ?.toSet().orEmpty()

    fun setHidden(context: Context, folderName: String, hide: Boolean) {
        val norm = folderName.trim()
        if (norm.isEmpty()) return
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val hidden = prefs.getStringSet(KEY_HIDDEN, emptySet())?.toMutableSet() ?: mutableSetOf()
        if (hide) hidden.add(norm) else hidden.remove(norm)
        prefs.edit().putStringSet(KEY_HIDDEN, hidden).apply()
    }
}

/**
 * Provides HTTPS-only Radio Browser lookup, local offline cache tracking, and MediaStore audio scan.
 */
class RadioAndOfflineRepository(
    private val context: Context,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
) {
    private val offlineDir: File
        get() = File(context.filesDir, "media_offline_cache").apply { mkdirs() }

    suspend fun fetchTopStations(limit: Int = 30): List<RadioStationItem> = withContext(Dispatchers.IO) {
        fetchStations("/api/v1/radio/top?limit=$limit").ifEmpty {
            fetchPublicRadioBrowserStations(
                "https://de1.api.radio-browser.info/json/stations/topvote/$limit?hidebroken=true&is_https=true",
                limit,
            )
        }
    }

    suspend fun searchStations(query: String): List<RadioStationItem> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return@withContext emptyList()
        val q = URLEncoder.encode(trimmed, "UTF-8").replace("+", "%20")
        fetchStations("/api/v1/radio/search?q=$q&limit=30").ifEmpty {
            fetchPublicRadioBrowserStations(
                "https://de1.api.radio-browser.info/json/stations/byname/$q?limit=30&hidebroken=true&is_https=true&order=votes&reverse=true",
                30,
            )
        }
    }

    private fun fetchPublicRadioBrowserStations(endpoint: String, limit: Int): List<RadioStationItem> = runCatching {
        val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 8000
            setRequestProperty("User-Agent", "Cevlon/1.0 (+https://github.com/FaserF/Cevlon)")
        }
        try {
            if (conn.responseCode !in 200..299) return@runCatching emptyList()
            val arr = JSONArray(conn.inputStream.bufferedReader().readText())
            (0 until minOf(arr.length(), limit)).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url_resolved").ifBlank { o.optString("url") }.trim()
                if (!url.startsWith("https://")) return@mapNotNull null
                RadioStationItem(
                    stationUuid = o.optString("stationuuid", url),
                    name = o.optString("name", "Radio Station").trim(),
                    streamUrl = url,
                    country = o.optString("country"),
                    codec = o.optString("codec", "MP3"),
                    bitrate = o.optInt("bitrate", 0),
                    favicon = o.optString("favicon"),
                )
            }
        } finally {
            conn.disconnect()
        }
    }.onFailure { err ->
        de.faserf.designsystem.util.FaserfLogger.w("RadioRepo", "Public Radio Browser fallback failed: ${err.message}")
    }.getOrDefault(emptyList())

    private fun fetchStations(path: String): List<RadioStationItem> {
        val base = baseUrlProvider().trimEnd('/')
        if (base.isBlank()) return emptyList()
        return runCatching {
            val conn = (URL("$base$path").openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                val tok = tokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching emptyList()
                val arr = JSONObject(conn.inputStream.bufferedReader().readText()).optJSONArray("stations") ?: JSONArray()
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val url = o.optString("stream_url").trim()
                    if (!url.startsWith("https://")) return@mapNotNull null
                    RadioStationItem(
                        stationUuid = o.optString("stationuuid", url),
                        name = o.optString("name", "Radio Station"),
                        streamUrl = url,
                        country = o.optString("country"),
                        codec = o.optString("codec", "MP3"),
                        bitrate = o.optInt("bitrate", 0),
                        favicon = o.optString("favicon"),
                    )
                }
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(emptyList())
    }

    suspend fun fetchSongMeaning(title: String, artist: String): String = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trimEnd('/')
        if (base.isBlank() || title.isBlank()) return@withContext ""
        runCatching {
            val t = URLEncoder.encode(title, "UTF-8")
            val a = URLEncoder.encode(artist, "UTF-8")
            val conn = (URL("$base/api/v1/lyrics/meaning?title=$t&artist=$a").openConnection() as HttpURLConnection).apply {
                connectTimeout = 6000
                readTimeout = 6000
                val tok = tokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching ""
                val json = JSONObject(conn.inputStream.bufferedReader().readText())
                if (!json.optBoolean("found", false)) "" else json.optString("summary")
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("")
    }

    suspend fun scanLocalAudio(includeExcluded: Boolean = false): List<LocalAudioItem> = withContext(Dispatchers.IO) {
        val out = mutableListOf<LocalAudioItem>()
        runCatching {
            val api29 = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q
            val projection = buildList {
                add(MediaStore.Audio.Media._ID)
                add(MediaStore.Audio.Media.TITLE)
                add(MediaStore.Audio.Media.ARTIST)
                add(MediaStore.Audio.Media.DURATION)
                if (api29) add(MediaStore.Audio.Media.RELATIVE_PATH)
            }.toTypedArray()
            val selection = if (api29) {
                "(${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 30000) OR " +
                    "(${MediaStore.Audio.Media.DURATION} >= 20000 AND " +
                    "${MediaStore.Audio.Media.RELATIVE_PATH} NOT LIKE 'Ringtones/%' AND " +
                    "${MediaStore.Audio.Media.RELATIVE_PATH} NOT LIKE 'Notifications/%' AND " +
                    "${MediaStore.Audio.Media.RELATIVE_PATH} NOT LIKE 'Alarms/%' AND " +
                    "${MediaStore.Audio.Media.RELATIVE_PATH} NOT LIKE 'Android/%')"
            } else {
                "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} >= 20000"
            }
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                "${MediaStore.Audio.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
                val durCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
                val pathCol = if (api29) cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH) else -1
                while (cursor.moveToNext() && out.size < 400) {
                    val id = cursor.getLong(idCol)
                    val durMs = cursor.getLong(durCol)
                    if (durMs in 1L..19_999L) continue
                    val folder = if (pathCol >= 0) {
                        cursor.getString(pathCol).orEmpty().trim('/').substringAfterLast('/', "").ifBlank {
                            cursor.getString(pathCol).orEmpty().trim('/')
                        }
                    } else ""
                    if (!includeExcluded && LocalFolderExclusions.shouldExclude(context, folder)) continue
                    val rawArtist = cursor.getString(artistCol).orEmpty().trim()
                    val cleanArtist = if (rawArtist.isBlank() || rawArtist.equals(MediaStore.UNKNOWN_STRING, ignoreCase = true) || rawArtist.equals("<unknown>", ignoreCase = true)) {
                        "Local Audio"
                    } else rawArtist
                    val rawTitle = cursor.getString(titleCol).orEmpty().trim()
                    val cleanTitle = rawTitle
                        .replace(Regex("""[-_]\d{5,}$"""), "")
                        .replace(Regex("""[_-]+"""), " ")
                        .trim()
                        .ifBlank { "Track $id" }
                    out += LocalAudioItem(
                        id = "local:$id",
                        title = cleanTitle,
                        artist = cleanArtist,
                        uri = "${MediaStore.Audio.Media.EXTERNAL_CONTENT_URI}/$id",
                        durationMs = durMs,
                        folder = folder,
                    )
                }
            }
        }
        out
    }

    /**
     * Lists verified offline audio files with cold-boot integrity cleanup:
     * prunes leftover `.tmp` or 0-byte files and deduplicates by canonical base name (keeping newest).
     */
    fun listOfflineFiles(): List<File> {
        val all = offlineDir.listFiles().orEmpty()
        all.filter { it.isFile && (it.name.endsWith(".tmp") || it.length() <= 0L) }
            .forEach { runCatching { it.delete() } }
        return all
            .filter { it.isFile && !it.name.endsWith(".tmp") && it.length() > 0L }
            .sortedByDescending { it.lastModified() }
            .distinctBy { it.nameWithoutExtension }
    }

    suspend fun downloadTrackOffline(trackId: String, streamUrl: String): Boolean = withContext(Dispatchers.IO) {
        val safeName = trackId.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)
        val target = File(offlineDir, "$safeName.audio")
        val tmp = File(offlineDir, "$safeName.audio.tmp")
        runCatching {
            val conn = (URL(streamUrl).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                val tok = tokenProvider().trim()
                if (tok.isNotBlank()) setRequestProperty("Authorization", "Bearer $tok")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching false
                conn.inputStream.use { inp -> tmp.outputStream().use { out -> inp.copyTo(out) } }
                if (tmp.length() <= 0L) {
                    tmp.delete()
                    return@runCatching false
                }
                if (!tmp.renameTo(target)) {
                    tmp.copyTo(target, overwrite = true)
                    tmp.delete()
                }
                target.length() > 0L
            } finally {
                if (tmp.exists()) runCatching { tmp.delete() }
                conn.disconnect()
            }
        }.getOrDefault(false)
    }
}
