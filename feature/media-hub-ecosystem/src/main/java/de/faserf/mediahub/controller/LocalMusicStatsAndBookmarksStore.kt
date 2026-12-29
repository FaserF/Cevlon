// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Timestamped bookmark inside a music track, mix, or podcast episode. */
data class AudioBookmark(
    val id: String,
    val trackId: String,
    val title: String,
    val positionMs: Long,
    val note: String = "",
    val createdAtMs: Long = System.currentTimeMillis(),
)

/** Persistent offline listening stat entry synced later to Cevlon Hub. */
data class PlayStatEvent(
    val eventId: String,
    val trackId: String,
    val title: String,
    val artist: String,
    val listenedMs: Long,
    val timestampMs: Long,
)

data class LocalStatsSummary(
    val totalPlays7d: Int = 0,
    val totalMinutes7d: Int = 0,
    val topArtist: String = "",
    val topTrack: String = "",
)

data class PersistedQueueSnapshot(
    val trackIds: List<String> = emptyList(),
    val activeIndex: Int = 0,
    val positionMs: Long = 0L,
)

/**
 * UTF-8 JSON persistence for local listening stats (feeding Recap Stories offline),
 * audio/podcast bookmarks, and per-track lyrics sync offsets.
 */
class LocalMusicStatsAndBookmarksStore(context: Context) {
    private val file = File(context.applicationContext.filesDir, "music_stats_bookmarks.json")
    private val lock = Any()

    private var playEvents = mutableListOf<PlayStatEvent>()
    private var bookmarks = mutableListOf<AudioBookmark>()
    private var lyricsOffsets = mutableMapOf<String, Long>()
    private var pendingSyncIds = mutableSetOf<String>()
    private var smartPlaylistsJson: String = "[]"
    private var queueSnapshot: PersistedQueueSnapshot = PersistedQueueSnapshot()

    init {
        load()
    }

    fun recordPlay(trackId: String, title: String, artist: String, listenedMs: Long) {
        if (trackId.isBlank() || listenedMs < 10_000L) return
        synchronized(lock) {
            val ev = PlayStatEvent(
                eventId = UUID.randomUUID().toString(),
                trackId = trackId,
                title = title,
                artist = artist,
                listenedMs = listenedMs,
                timestampMs = System.currentTimeMillis(),
            )
            playEvents += ev
            pendingSyncIds += ev.eventId
            if (playEvents.size > 1_000) playEvents = playEvents.takeLast(1_000).toMutableList()
            saveLocked()
        }
    }

    fun summary(rangeMs: Long = 7L * 86_400_000L): LocalStatsSummary = synchronized(lock) {
        val cutoff = System.currentTimeMillis() - rangeMs
        val recent = playEvents.filter { it.timestampMs >= cutoff }
        if (recent.isEmpty()) return@synchronized LocalStatsSummary()
        val topArtist = recent.filter { it.artist.isNotBlank() }
            .groupingBy { it.artist }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
        val topTrack = recent.filter { it.title.isNotBlank() }
            .groupingBy { it.title }.eachCount().maxByOrNull { it.value }?.key.orEmpty()
        val mins = (recent.sumOf { it.listenedMs } / 60_000L).toInt()
        LocalStatsSummary(recent.size, mins, topArtist, topTrack)
    }

    fun drainUnsyncedEvents(): List<PlayStatEvent> = synchronized(lock) {
        playEvents.filter { it.eventId in pendingSyncIds }
    }

    fun markEventsSynced(ids: Collection<String>) = synchronized(lock) {
        if (pendingSyncIds.removeAll(ids.toSet())) saveLocked()
    }

    fun addBookmark(trackId: String, title: String, positionMs: Long, note: String = ""): AudioBookmark = synchronized(lock) {
        val bm = AudioBookmark(
            id = UUID.randomUUID().toString(),
            trackId = trackId,
            title = title,
            positionMs = positionMs.coerceAtLeast(0L),
            note = note.trim(),
        )
        bookmarks.add(0, bm)
        saveLocked()
        bm
    }

    fun removeBookmark(id: String) = synchronized(lock) {
        if (bookmarks.removeAll { it.id == id }) saveLocked()
    }

    fun bookmarksForTrack(trackId: String): List<AudioBookmark> = synchronized(lock) {
        if (trackId.isBlank()) bookmarks.toList() else bookmarks.filter { it.trackId == trackId }
    }

    fun getLyricsOffsetMs(trackId: String): Long = synchronized(lock) {
        lyricsOffsets[trackId] ?: 0L
    }

    fun setLyricsOffsetMs(trackId: String, offsetMs: Long): Long = synchronized(lock) {
        val clamped = offsetMs.coerceIn(-10_000L, 10_000L)
        if (trackId.isNotBlank()) {
            lyricsOffsets[trackId] = clamped
            saveLocked()
        }
        clamped
    }

    fun getSmartPlaylistsJson(): String = synchronized(lock) { smartPlaylistsJson }

    fun setSmartPlaylistsJson(json: String) = synchronized(lock) {
        smartPlaylistsJson = json.ifBlank { "[]" }
        saveLocked()
    }

    fun saveQueueSnapshot(trackIds: List<String>, activeIndex: Int, positionMs: Long) = synchronized(lock) {
        queueSnapshot = PersistedQueueSnapshot(trackIds, activeIndex.coerceAtLeast(0), positionMs.coerceAtLeast(0L))
        saveLocked()
    }

    fun loadQueueSnapshot(): PersistedQueueSnapshot = synchronized(lock) { queueSnapshot }

    fun exportBackupJson(audioLabJson: String = "{}"): String = synchronized(lock) {
        de.faserf.mediacore.metadata.MusicStateBackupCodec.encode(
            de.faserf.mediacore.metadata.MusicStateBackupSnapshot(
                bookmarksJson = runCatching {
                    JSONArray().apply {
                        bookmarks.forEach {
                            put(JSONObject().put("id", it.id).put("trackId", it.trackId).put("title", it.title).put("positionMs", it.positionMs).put("note", it.note))
                        }
                    }.toString()
                }.getOrDefault("[]"),
                lyricsOffsetsJson = JSONObject().apply { lyricsOffsets.forEach { (k, v) -> put(k, v) } }.toString(),
                smartPlaylistsJson = smartPlaylistsJson,
                audioLabJson = audioLabJson,
            ),
        )
    }

    fun importBackupJson(rawJson: String): Boolean = synchronized(lock) {
        val snap = de.faserf.mediacore.metadata.MusicStateBackupCodec.decode(rawJson) ?: return@synchronized false
        runCatching {
            val bmArr = JSONArray(snap.bookmarksJson)
            for (i in 0 until bmArr.length()) {
                val o = bmArr.getJSONObject(i)
                val id = o.optString("id")
                if (id.isNotBlank() && bookmarks.none { it.id == id }) {
                    bookmarks += AudioBookmark(id, o.optString("trackId"), o.optString("title"), o.optLong("positionMs"), o.optString("note"))
                }
            }
            val offObj = JSONObject(snap.lyricsOffsetsJson)
            offObj.keys().forEach { k -> lyricsOffsets[k] = offObj.optLong(k, 0L) }
            smartPlaylistsJson = snap.smartPlaylistsJson.ifBlank { "[]" }
            saveLocked()
            true
        }.getOrDefault(false)
    }

    private fun load() = synchronized(lock) {
        if (!file.isFile) return@synchronized
        runCatching {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            root.optJSONArray("events")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    playEvents += PlayStatEvent(
                        o.optString("eventId"),
                        o.optString("trackId"),
                        o.optString("title"),
                        o.optString("artist"),
                        o.optLong("listenedMs"),
                        o.optLong("timestampMs"),
                    )
                }
            }
            root.optJSONArray("bookmarks")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    bookmarks += AudioBookmark(
                        o.optString("id"),
                        o.optString("trackId"),
                        o.optString("title"),
                        o.optLong("positionMs"),
                        o.optString("note"),
                        o.optLong("createdAtMs"),
                    )
                }
            }
            root.optJSONObject("lyricsOffsets")?.let { obj ->
                obj.keys().forEach { k -> lyricsOffsets[k] = obj.optLong(k, 0L) }
            }
            root.optJSONArray("pendingSyncIds")?.let { arr ->
                for (i in 0 until arr.length()) pendingSyncIds += arr.optString(i)
            }
        }
    }

    private fun saveLocked() {
        runCatching {
            val root = JSONObject()
                .put(
                    "events",
                    JSONArray().apply {
                        playEvents.forEach {
                            put(
                                JSONObject()
                                    .put("eventId", it.eventId)
                                    .put("trackId", it.trackId)
                                    .put("title", it.title)
                                    .put("artist", it.artist)
                                    .put("listenedMs", it.listenedMs)
                                    .put("timestampMs", it.timestampMs),
                            )
                        }
                    },
                )
                .put(
                    "bookmarks",
                    JSONArray().apply {
                        bookmarks.forEach {
                            put(
                                JSONObject()
                                    .put("id", it.id)
                                    .put("trackId", it.trackId)
                                    .put("title", it.title)
                                    .put("positionMs", it.positionMs)
                                    .put("note", it.note)
                                    .put("createdAtMs", it.createdAtMs),
                            )
                        }
                    },
                )
                .put("lyricsOffsets", JSONObject().apply { lyricsOffsets.forEach { (k, v) -> put(k, v) } })
                .put("pendingSyncIds", JSONArray(pendingSyncIds.toList()))
            file.writeText(root.toString(), Charsets.UTF_8)
        }
    }
}
