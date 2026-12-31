// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.mediacore.sync.PlaybackTrack
import org.json.JSONArray
import org.json.JSONObject

data class PortableTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val artists: List<String> = emptyList(),
    val album: String = "",
    val durationMs: Long = 0L,
    val explicit: Boolean = false,
)

/** RFC-4180 Exportify CSV, M3U, and JSON playlist import/export helpers. */
object PlaylistPortability {
    private const val UTF8_BOM = "\uFEFF"
    private val HEADERS = listOf(
        "Track URI",
        "Track Name",
        "Album Name",
        "Artist Name(s)",
        "Release Date",
        "Duration (ms)",
        "Popularity",
        "Explicit",
    )

    fun parseCsvRows(raw: String): List<List<String>> {
        val text = raw.removePrefix(UTF8_BOM)
        if (text.isEmpty()) return emptyList()
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        row += field.toString()
                        field.clear()
                    }
                    '\r' -> {
                        row += field.toString()
                        field.clear()
                        if (row.any { it.isNotEmpty() }) rows += row.toList()
                        row.clear()
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                    }
                    '\n' -> {
                        row += field.toString()
                        field.clear()
                        if (row.any { it.isNotEmpty() }) rows += row.toList()
                        row.clear()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) {
            row += field.toString()
            if (row.any { it.isNotEmpty() }) rows += row.toList()
        }
        return rows
    }

    private fun csvEscape(value: String): String {
        val needsQuote = value.any { it == ',' || it == '"' || it == '\n' || it == '\r' }
        return if (needsQuote) "\"${value.replace("\"", "\"\"")}\"" else value
    }

    fun exportCsv(tracks: List<PlaybackTrack>): String = buildString {
        append(UTF8_BOM)
        append(HEADERS.joinToString(",")).append("\r\n")
        for (t in tracks) {
            val row = listOf(
                t.uri.ifBlank { t.id },
                t.title,
                t.album,
                t.artist.replace(", ", "; "),
                "",
                t.durationMs.coerceAtLeast(0L).toString(),
                "",
                "false",
            )
            append(row.joinToString(",") { csvEscape(it) }).append("\r\n")
        }
    }

    fun parseExportifyCsv(raw: String): List<PortableTrack> {
        val rows = parseCsvRows(raw)
        if (rows.size < 2) return emptyList()
        val headerIdx = rows.first().mapIndexed { idx, h -> h.trim().removePrefix(UTF8_BOM).lowercase() to idx }.toMap()
        fun col(r: List<String>, vararg names: String): String {
            for (n in names) {
                val idx = headerIdx[n.lowercase()] ?: continue
                val v = r.getOrNull(idx)?.trim().orEmpty()
                if (v.isNotEmpty()) return v
            }
            return ""
        }
        return rows.drop(1).mapNotNull { r ->
            val uri = col(r, "Track URI", "uri", "id", "url", "location")
            val title = col(r, "Track Name", "title", "name", "track")
            if (uri.isEmpty() && title.isEmpty()) return@mapNotNull null
            val artistRaw = col(r, "Artist Name(s)", "artist", "artists")
            val artists = artistRaw.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            val durMs = col(r, "Duration (ms)", "duration_ms").toLongOrNull()
                ?: col(r, "duration_s", "duration_sec").toLongOrNull()?.times(1000L)
                ?: 0L
            PortableTrack(
                uri = uri,
                title = title.ifEmpty { uri },
                artist = artists.joinToString(", "),
                artists = artists,
                album = col(r, "Album Name", "album"),
                durationMs = durMs.coerceAtLeast(0L),
                explicit = col(r, "Explicit", "explicit").lowercase() in setOf("true", "1", "yes"),
            )
        }
    }

    fun exportM3u(tracks: List<PlaybackTrack>): String = buildString {
        append("#EXTM3U\n")
        for (t in tracks) {
            val loc = t.uri.ifBlank { t.id }.trim()
            if (loc.isEmpty()) continue
            val dur = (t.durationMs / 1000L).coerceAtLeast(-1L)
            val label = if (t.artist.isNotBlank()) "${t.artist} - ${t.title}" else t.title
            append("#EXTINF:$dur,$label\n$loc\n")
        }
    }

    fun exportJson(name: String, tracks: List<PlaybackTrack>): String {
        val arr = JSONArray()
        tracks.forEach { t ->
            arr.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("uri", t.uri.ifBlank { t.id })
                    put("title", t.title)
                    put("artist", t.artist)
                    put("album", t.album)
                    put("duration_ms", t.durationMs.coerceAtLeast(0L))
                    put("artwork", t.artworkUrl)
                },
            )
        }
        return JSONObject().apply {
            put("schema_version", 1)
            put("name", name.ifBlank { "playlist" })
            put("count", tracks.size)
            put("tracks", arr)
        }.toString(2)
    }

    fun parseJson(raw: String): Pair<String, List<PortableTrack>> {
        val obj = JSONObject(raw)
        val name = obj.optString("name", "Imported Playlist").ifBlank { "Imported Playlist" }
        val arr = obj.optJSONArray("tracks") ?: JSONArray()
        val tracks = buildList {
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val title = item.optString("title").trim()
                val uri = item.optString("uri").ifBlank { item.optString("id") }.trim()
                if (title.isEmpty() && uri.isEmpty()) continue
                add(
                    PortableTrack(
                        uri = uri,
                        title = title.ifEmpty { uri },
                        artist = item.optString("artist").trim(),
                        album = item.optString("album").trim(),
                        durationMs = item.optLong("duration_ms", item.optLong("duration_s", 0L) * 1000L),
                    ),
                )
            }
        }
        return name to tracks
    }

    suspend fun importCsvAsPlaylist(
        rawCsv: String,
        resolveTrack: suspend (PortableTrack) -> PlaybackTrack?,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Pair<List<PlaybackTrack>, Int> {
        val items = parseExportifyCsv(rawCsv)
        val resolved = mutableListOf<PlaybackTrack>()
        var skipped = 0
        items.forEachIndexed { idx, item ->
            val match = resolveTrack(item)
            if (match != null) resolved += match else skipped++
            onProgress(idx + 1, items.size)
        }
        return resolved to skipped
    }
}
