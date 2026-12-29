// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.mediacore.metadata.ArtistMetadataClient
import de.faserf.mediacore.metadata.EnrichedArtistInfo
import de.faserf.mediacore.playlist.FolderTreeBuilder
import de.faserf.mediacore.playlist.MusicFolderNode
import de.faserf.mediacore.playlist.SmartMatchMode
import de.faserf.mediacore.playlist.SmartPlaylistDefinition
import de.faserf.mediacore.playlist.SmartPlaylistEvaluator
import de.faserf.mediacore.playlist.SmartPlaylistRule
import de.faserf.mediacore.playlist.SmartRuleField
import de.faserf.mediacore.playlist.SmartTrackCandidate
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

private val artistInfoCache = ConcurrentHashMap<String, EnrichedArtistInfo>()
@Volatile private var lastQueueRestored = false

fun defaultSmartPlaylistPresets(): List<SmartPlaylistDefinition> = listOf(
    SmartPlaylistDefinition(
        id = "liked_favorites",
        name = "Liked Favorites",
        matchMode = SmartMatchMode.ALL,
        rules = listOf(SmartPlaylistRule(SmartRuleField.LIKED_ONLY, "true")),
        limit = 50,
    ),
    SmartPlaylistDefinition(
        id = "deep_cuts_4m",
        name = "Long Cuts (4m+)",
        matchMode = SmartMatchMode.ALL,
        rules = listOf(SmartPlaylistRule(SmartRuleField.MIN_DURATION_MS, "240000")),
        limit = 40,
    ),
    SmartPlaylistDefinition(
        id = "local_library",
        name = "Local & Offline Files",
        matchMode = SmartMatchMode.ANY,
        rules = listOf(
            SmartPlaylistRule(SmartRuleField.SOURCE, "local"),
            SmartPlaylistRule(SmartRuleField.SOURCE, "jellyfin"),
        ),
        limit = 60,
    ),
)

fun FaserfPlaybackController.evaluateSmartPlaylist(definition: SmartPlaylistDefinition): List<PlaybackTrack> {
    val cur = _uiState.value
    val pool = (cur.libraryTracks + cur.serverMusic.tracks + cur.localTracks.map { loc ->
        PlaybackTrack(loc.id, loc.uri, loc.title, loc.artist, "Local Audio", "", loc.durationMs, "local")
    }).distinctBy { it.id }
    val candidates = pool.map { t ->
        SmartTrackCandidate(
            id = t.id, title = t.title, artist = t.artist, source = t.source,
            durationMs = t.durationMs, liked = t.id in cur.likedTrackIds, path = t.uri,
        )
    }
    val byId = pool.associateBy { it.id }
    return SmartPlaylistEvaluator.evaluate(candidates, definition).mapNotNull { byId[it.id] }
}

fun FaserfPlaybackController.buildLocalFolderTree(): List<MusicFolderNode> {
    val paths = _uiState.value.localTracks.map { it.uri }.filter { it.isNotBlank() }
    return FolderTreeBuilder.build(paths)
}

fun FaserfPlaybackController.tracksInFolder(folderPath: String): List<PlaybackTrack> {
    val norm = folderPath.replace('\\', '/').trim('/')
    return _uiState.value.localTracks
        .filter { loc -> loc.uri.replace('\\', '/').contains(norm, ignoreCase = true) }
        .map { loc -> PlaybackTrack(loc.id, loc.uri, loc.title, loc.artist, "Local Audio", "", loc.durationMs, "local") }
}

fun FaserfPlaybackController.restoreLastQueueIfIdle() {
    if (lastQueueRestored) return
    val cur = _uiState.value
    if (cur.track != null || cur.queue.isNotEmpty()) {
        lastQueueRestored = true
        return
    }
    val snap = rhythmStore().loadQueueSnapshot()
    if (snap.trackIds.isEmpty()) return
    val pool = (cur.libraryTracks + cur.serverMusic.tracks).associateBy { it.id }
    val restored = snap.trackIds.mapNotNull { pool[it] }
    if (restored.isEmpty()) return
    lastQueueRestored = true
    val active = restored.getOrNull(snap.activeIndex.coerceIn(0, restored.lastIndex)) ?: restored.first()
    _uiState.value = cur.copy(
        queue = restored,
        track = active,
        positionMs = snap.positionMs.coerceAtLeast(0L),
        isPlaying = false,
    )
}

fun FaserfPlaybackController.enrichArtistMetadataIfNeeded(artistName: String, trackIdForArtwork: String = "") {
    val clean = artistName.trim()
    if (clean.isBlank()) return
    val key = clean.lowercase()
    if (artistInfoCache.containsKey(key)) return
    scope.launch(Dispatchers.IO) {
        val info = runCatching { ArtistMetadataClient.fetchEnrichedArtist(clean) }.getOrNull() ?: return@launch
        artistInfoCache[key] = info
        if (info.pictureUrl.isNotBlank() && trackIdForArtwork.isNotBlank()) {
            val cur = _uiState.value
            val t = cur.track
            if (t != null && t.id == trackIdForArtwork && t.artworkUrl.isBlank()) {
                _uiState.value = cur.copy(track = t.copy(artworkUrl = info.pictureUrl))
            }
        }
    }
}

fun FaserfPlaybackController.recordPlayIfThresholdMet(listenedMs: Long) {
    if (listenedMs >= 15_000L) {
        recordAndSyncLocalPlay(listenedMs)
    }
}

fun FaserfPlaybackController.syncSmartPlaylistsToHub() {
    val hub = configStore.current.mediaHubUrl.trimEnd('/')
    val token = configStore.current.mediaHubToken
    if (hub.isBlank() || token.isBlank()) return
    val presetsJson = JSONArray().apply {
        defaultSmartPlaylistPresets().forEach { def ->
            put(
                JSONObject()
                    .put("id", def.id)
                    .put("name", def.name)
                    .put("match_mode", def.matchMode.name)
                    .put("limit", def.limit),
            )
        }
    }
    rhythmStore().setSmartPlaylistsJson(presetsJson.toString())
    scope.launch(Dispatchers.IO) {
        runCatching {
            val conn = (URL("$hub/api/v1/music/smart-playlists").openConnection() as HttpURLConnection).apply {
                requestMethod = "PUT"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 8_000
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Authorization", "Bearer $token")
            }
            conn.outputStream.use {
                it.write(JSONObject().put("playlists", presetsJson).toString().toByteArray(Charsets.UTF_8))
            }
            conn.disconnect()
        }
    }
}
