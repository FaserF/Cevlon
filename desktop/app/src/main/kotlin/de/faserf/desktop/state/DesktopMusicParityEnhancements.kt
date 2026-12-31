// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.nio.charset.StandardCharsets
import java.text.Collator
import java.text.Normalizer
import java.util.Locale

enum class DesktopLibrarySort(val label: String) {
    CUSTOM("Custom"),
    RECENTS("Recents"),
    RECENTLY_ADDED("Recently Added"),
    ALPHABETICAL("A–Z"),
    CREATOR("Creator"),
}

data class DesktopPortableTrack(
    val uri: String,
    val title: String,
    val artist: String,
    val artists: List<String> = emptyList(),
    val album: String = "",
    val durationMs: Long = 0L,
)

data class DesktopMergePlan(val all: List<String>, val fresh: List<String>) {
    val duplicateCount: Int get() = (all.size - fresh.size).coerceAtLeast(0)
    val hasDuplicates: Boolean get() = duplicateCount > 0
    val allDuplicate: Boolean get() = all.isNotEmpty() && fresh.isEmpty()
    val someDuplicate: Boolean get() = fresh.isNotEmpty() && duplicateCount > 0
}

data class DesktopPreloadSettings(
    val enabled: Boolean = true,
    val count: Int = 2,
    val capMb: Int = 1024,
    val postPlayPurgeSec: Int = 15,
    val miniLyricSizeSp: Int = 15,
)

/** Shared pure-JVM helpers for Desktop music parity: HTML, runaway-skip guard, diagnostics, CSV/M3U/JSON, FindInList, Sort/Pin. */
object DesktopMusicParityEnhancements {
    private const val UTF8_BOM = "\uFEFF"
    val CAP_PRESETS_MB: List<Int> = listOf(256, 512, 1024, 2048, 5120, 0)

    private val DIACRITIC_RE = Regex("\\p{M}+")
    private val WS_RE = Regex("\\s+")
    private val TAG_RE = Regex("<[^>]+>")
    private val ENTITY_RE = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    private val NAMED = mapOf("amp" to "&", "lt" to "<", "gt" to ">", "quot" to "\"", "apos" to "'", "nbsp" to " ", "mdash" to "—", "ndash" to "–")

    private val BEARER_RE = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+")
    private val EMAIL_RE = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val URL_PARAM_RE = Regex("(?i)([?&](?:token|access_token|refresh_token|sig|signature|key|api_key|apikey|auth|sid|session)=)([^&#\\s]+)")
    private val IPV4_RE = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val OPAQUE_RE = Regex("(?<![A-Za-z0-9_])[A-Za-z0-9_\\-]{32,}(?![A-Za-z0-9_])")

    fun stripHtml(html: String): String {
        val noTags = TAG_RE.replace(html.replace(Regex("(?i)<br\\s*/?>"), "\n"), "")
        return ENTITY_RE.replace(noTags) { m ->
            val t = m.groupValues[1]
            when {
                t.startsWith("#x", true) -> t.substring(2).toIntOrNull(16)?.let { String(Character.toChars(it)) } ?: m.value
                t.startsWith("#") -> t.substring(1).toIntOrNull(10)?.let { String(Character.toChars(it)) } ?: m.value
                else -> NAMED[t.lowercase(Locale.ROOT)] ?: m.value
            }
        }.trim()
    }

    fun maskDiagnostics(raw: String): String = raw
        .let { BEARER_RE.replace(it) { m -> "${m.groupValues[1]}[REDACTED]" } }
        .let { EMAIL_RE.replace(it, "[EMAIL]") }
        .let { URL_PARAM_RE.replace(it) { m -> "${m.groupValues[1]}[REDACTED]" } }
        .let { IPV4_RE.replace(it, "[IP]") }
        .let { OPAQUE_RE.replace(it, "[TOKEN]") }

    class RunawaySkipGuard(private val limit: Int = 3, private val windowMs: Long = 30_000L, private val shortMs: Long = 10_000L) {
        private val events = ArrayDeque<Long>()
        fun record(nowMs: Long, isUserCommand: Boolean, isOwnAutoAdvance: Boolean, elapsedMs: Long): Boolean {
            if (isUserCommand) { events.clear(); return false }
            if (!isOwnAutoAdvance || elapsedMs >= shortMs) return false
            while (events.isNotEmpty() && nowMs - events.first() > windowMs) events.removeFirst()
            events.addLast(nowMs)
            return events.size >= limit
        }
    }

    fun matchesFindInList(query: String, vararg fields: String): Boolean {
        val norm = foldAccents(query.trim())
        if (norm.isEmpty()) return true
        val words = norm.split(WS_RE).filter { it.isNotEmpty() }
        val hay = fields.joinToString(" ") { foldAccents(it) }
        return words.all { hay.contains(it) }
    }

    private fun foldAccents(s: String): String =
        DIACRITIC_RE.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)

    fun arrange(
        items: List<DesktopMiniBarTrack>,
        sort: DesktopLibrarySort,
        pinnedIds: Set<String>,
        customOrder: List<String> = emptyList(),
    ): List<DesktopMiniBarTrack> {
        val coll = Collator.getInstance(Locale.getDefault()).apply { strength = Collator.PRIMARY }
        val idx = customOrder.withIndex().associate { (i, id) -> id to i }
        val sorted = when (sort) {
            DesktopLibrarySort.CUSTOM -> items.sortedWith(compareBy<DesktopMiniBarTrack> { idx[it.id] ?: Int.MAX_VALUE }.thenComparator { a, b -> coll.compare(a.title, b.title) })
            DesktopLibrarySort.ALPHABETICAL -> items.sortedWith { a, b -> coll.compare(a.title, b.title) }
            DesktopLibrarySort.CREATOR -> items.sortedWith { a, b -> val c = coll.compare(a.artist, b.artist); if (c != 0) c else coll.compare(a.title, b.title) }
            DesktopLibrarySort.RECENTS, DesktopLibrarySort.RECENTLY_ADDED -> items
        }
        if (pinnedIds.isEmpty()) return sorted
        val (p, rest) = sorted.partition { it.id in pinnedIds }
        return p + rest
    }

    fun planMerge(existingIds: Collection<String>, incomingIds: Collection<String>): DesktopMergePlan {
        val ex = existingIds.map(String::trim).filter(String::isNotEmpty).toSet()
        val all = incomingIds.map(String::trim).filter(String::isNotEmpty)
        return DesktopMergePlan(all = all, fresh = all.filterNot { it in ex })
    }

    private fun csvEscape(v: String): String = if (v.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"${v.replace("\"", "\"\"")}\"" else v

    fun exportCsv(tracks: List<DesktopMiniBarTrack>): String = buildString {
        append(UTF8_BOM).append("Track URI,Track Name,Album Name,Artist Name(s),Duration (ms)\r\n")
        tracks.forEach { t ->
            val row = listOf(t.streamUrl.ifBlank { t.id }, t.title, t.album, t.artist.replace(", ", "; "), (t.durationSec * 1000.0).toLong().coerceAtLeast(0L).toString())
            append(row.joinToString(",") { csvEscape(it) }).append("\r\n")
        }
    }

    fun parseCsv(raw: String): List<DesktopPortableTrack> {
        val text = raw.removePrefix(UTF8_BOM)
        val rows = mutableListOf<List<String>>()
        val row = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') { field.append('"'); i++ } else inQuotes = false
                } else field.append(ch)
            } else when (ch) {
                '"' -> inQuotes = true
                ',' -> { row += field.toString(); field.clear() }
                '\r', '\n' -> {
                    if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                    row += field.toString(); field.clear()
                    if (row.any(String::isNotEmpty)) rows += row.toList()
                    row.clear()
                }
                else -> field.append(ch)
            }
            i++
        }
        if (field.isNotEmpty() || row.isNotEmpty()) { row += field.toString(); if (row.any(String::isNotEmpty)) rows += row.toList() }
        if (rows.size < 2) return emptyList()
        val hdr = rows.first().mapIndexed { idx, h -> h.trim().lowercase(Locale.ROOT) to idx }.toMap()
        fun col(r: List<String>, vararg keys: String): String = keys.firstNotNullOfOrNull { k -> hdr[k]?.let { r.getOrNull(it)?.trim() }?.takeIf(String::isNotEmpty) }.orEmpty()
        return rows.drop(1).mapNotNull { r ->
            val uri = col(r, "track uri", "uri", "id", "url")
            val title = col(r, "track name", "title", "name")
            if (uri.isEmpty() && title.isEmpty()) return@mapNotNull null
            val artists = col(r, "artist name(s)", "artist", "artists").split(';').map(String::trim).filter(String::isNotEmpty)
            DesktopPortableTrack(uri, title.ifEmpty { uri }, artists.joinToString(", "), artists, col(r, "album name", "album"), col(r, "duration (ms)", "duration_ms").toLongOrNull() ?: 0L)
        }
    }

    fun exportM3u(tracks: List<DesktopMiniBarTrack>): String = buildString {
        append("#EXTM3U\n")
        tracks.forEach { t ->
            val loc = t.streamUrl.ifBlank { t.id }
            if (loc.isNotBlank()) append("#EXTINF:${t.durationSec.toInt()},${t.artist} - ${t.title}\n$loc\n")
        }
    }

    fun exportJson(name: String, tracks: List<DesktopMiniBarTrack>): String = buildJsonObject {
        put("schema_version", 1)
        put("name", name.ifBlank { "playlist" })
        put("count", tracks.size)
        put("tracks", buildJsonArray {
            tracks.forEach { t ->
                add(buildJsonObject {
                    put("id", t.id); put("uri", t.streamUrl.ifBlank { t.id }); put("title", t.title)
                    put("artist", t.artist); put("album", t.album); put("duration_ms", (t.durationSec * 1000.0).toLong().coerceAtLeast(0L))
                })
            }
        })
    }.toString()

    fun parseJson(raw: String): Pair<String, List<DesktopPortableTrack>> {
        val obj: JsonObject = Json.parseToJsonElement(raw).jsonObject
        val name = (obj["name"] as? JsonPrimitive)?.content?.ifBlank { "Imported" } ?: "Imported"
        val arr: JsonArray = obj["tracks"]?.jsonArray ?: return name to emptyList()
        val tracks = arr.mapNotNull { el ->
            val o = el.jsonObject
            val title = (o["title"] as? JsonPrimitive)?.content.orEmpty().trim()
            val uri = ((o["uri"] as? JsonPrimitive)?.content ?: (o["id"] as? JsonPrimitive)?.content).orEmpty().trim()
            if (title.isEmpty() && uri.isEmpty()) null
            else DesktopPortableTrack(uri, title.ifEmpty { uri }, (o["artist"] as? JsonPrimitive)?.content.orEmpty(), album = (o["album"] as? JsonPrimitive)?.content.orEmpty(), durationMs = (o["duration_ms"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L)
        }
        return name to tracks
    }

    fun formatBytesLabel(mb: Int): String = when {
        mb <= 0 -> "Unlimited"
        mb >= 1024 -> "${mb / 1024} GB"
        else -> "$mb MB"
    }

    fun utf8Size(s: String): Int = s.toByteArray(StandardCharsets.UTF_8).size
}
