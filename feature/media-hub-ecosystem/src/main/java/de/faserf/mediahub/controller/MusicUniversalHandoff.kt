package de.faserf.mediahub.controller

import androidx.compose.ui.graphics.toArgb
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.handoff.UniversalHandoffBridgeHost
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * Builds rich `MUSIC_AUDIO` [UniversalHandoffPayload] snapshots for the active track & queue,
 * dispatching through [UniversalHandoffBridgeHost] when bound (no silent legacy fallback).
 */
fun FaserfPlaybackController.buildUniversalMusicPayload(
    positionOverrideMs: Long? = null,
    targetDeviceHint: String? = null,
): UniversalHandoffPayload? {
    val snap = _uiState.value
    val active = snap.track ?: return null
    val queue = snap.queue.ifEmpty { listOf(active) }
    val startIndex = queue.indexOfFirst { it.id == active.id }.takeIf { it >= 0 } ?: 0
    val pos = (positionOverrideMs ?: progressClock.currentPositionMs().coerceAtLeast(snap.positionMs))
        .coerceAtLeast(0L)
    val meta = JSONArray().apply {
        queue.forEach { t ->
            put(
                JSONObject()
                    .put("id", t.id)
                    .put("title", t.title)
                    .put("artist", t.artist)
                    .put("album", t.album)
                    .put("artworkUrl", t.artworkUrl)
                    .put("streamUrl", t.uri)
                    .put("durationMs", t.durationMs)
                    .put("source", t.source),
            )
        }
    }
    return UniversalHandoffPayload(
        kind = HandoffContentKind.MUSIC_AUDIO,
        title = active.title.ifBlank { "Music" },
        subtitle = active.artist,
        artworkUrl = active.artworkUrl,
        streamUrl = active.uri,
        contentType = "audio/mpeg",
        positionMs = pos,
        durationMs = snap.durationMs.coerceAtLeast(active.durationMs),
        isPlaying = snap.isPlaying,
        itemId = active.id,
        trackIds = queue.map { it.id },
        startIndex = startIndex,
        shuffle = snap.shuffle,
        repeatMode = snap.repeatMode,
        provider = active.source.ifBlank { snap.activeProviderFilter.name.lowercase() },
        lyricsOffsetMs = 0L,
        paletteArgb = snap.palette.dominant.toArgb(),
        tracksMetaJson = meta.toString(),
        togetherRoomId = snap.togetherRoomCode.takeIf { it.isNotBlank() },
        virtualAppId = "music_hub",
        virtualAppStateJson = targetDeviceHint?.takeIf { it.isNotBlank() }?.let {
            JSONObject().put("targetHint", it).toString()
        },
    )
}

/**
 * Sends a rich `MUSIC_AUDIO` handoff via [UniversalHandoffBridgeHost] when bound.
 * Falls back to legacy `MediaHubHandoffClient.postHandoff` only when no bridge host is bound.
 */
fun FaserfPlaybackController.sendUniversalHandoff(
    targetDevice: String,
    onResult: ((Boolean) -> Unit)? = null,
) {
    val bridge = UniversalHandoffBridgeHost.instance
    val snap = _uiState.value
    val pos = progressClock.currentPositionMs().coerceAtLeast(snap.positionMs)
    if (bridge != null) {
        val payload = buildUniversalMusicPayload(positionOverrideMs = pos, targetDeviceHint = targetDevice)
        if (payload == null) {
            _uiState.value = snap.copy(statusMessage = "Nothing playing to hand off.")
            onResult?.invoke(false)
            return
        }
        bridge.requestHandoff(payload = payload, titleOverride = payload.title)
        _uiState.value = snap.copy(statusMessage = "Handoff opened for ${payload.title}")
        onResult?.invoke(true)
        return
    }
    scope.launch {
        val res = MediaHubHandoffClient.postHandoff(
            configStore.current.mediaHubUrl,
            configStore.current.mediaHubToken,
            targetDevice,
            snap.track,
            pos,
            snap.durationMs,
            snap.isPlaying,
        )
        _uiState.value = _uiState.value.copy(statusMessage = res.message)
        onResult?.invoke(res.ok)
    }
}

/**
 * Resumes full queue, track metadata, position, shuffle/repeat, and optional Together room from
 * an incoming Spotify-Connect-style `MUSIC_AUDIO` [UniversalHandoffPayload].
 */
fun FaserfPlaybackController.resumeFromUniversalHandoff(payload: UniversalHandoffPayload) {
    connect()
    val parsedQueue = buildList<de.faserf.mediacore.sync.PlaybackTrack> {
        val metaRaw = payload.tracksMetaJson.orEmpty()
        if (metaRaw.isNotBlank()) {
            runCatching {
                val arr = JSONArray(metaRaw)
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id").ifBlank { obj.optString("uri") }.ifBlank { continue }
                    add(
                        de.faserf.mediacore.sync.PlaybackTrack(
                            id = id,
                            uri = obj.optString("streamUrl", obj.optString("stream_url", obj.optString("uri", id))),
                            title = obj.optString("title", "Track"),
                            artist = obj.optString("artist", ""),
                            album = obj.optString("album", ""),
                            artworkUrl = obj.optString("artworkUrl", obj.optString("artwork_url", "")),
                            durationMs = obj.optLong("durationMs", obj.optLong("duration_ms", 0L)).coerceAtLeast(0L),
                            source = obj.optString("source", payload.provider),
                        ),
                    )
                }
            }
        }
    }
    val queue = if (parsedQueue.isNotEmpty()) {
        parsedQueue
    } else {
        val fallbackId = payload.itemId?.takeIf { it.isNotBlank() }
            ?: payload.streamUrl.takeIf { it.isNotBlank() }
            ?: payload.title
        listOf(
            de.faserf.mediacore.sync.PlaybackTrack(
                id = fallbackId,
                uri = payload.streamUrl.ifBlank { fallbackId },
                title = payload.title.ifBlank { "Music" },
                artist = payload.subtitle,
                artworkUrl = payload.artworkUrl,
                durationMs = payload.durationMs.coerceAtLeast(0L),
                source = payload.provider.orEmpty(),
            ),
        )
    }
    val idx = payload.startIndex.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
    val target = queue[idx]
    val resumePosMs = payload.positionMs.coerceAtLeast(0L)
    val shouldPlay = payload.isPlaying
    playTrack(target, queue)
    scope.launch {
        kotlinx.coroutines.delay(900L)
        if (resumePosMs > 500L) seekToMs(resumePosMs)
        if (!shouldPlay && _uiState.value.isPlaying) togglePlayPause()
    }
    payload.togetherRoomId?.takeIf { it.isNotBlank() }?.let { roomCode ->
        joinTogetherRoom(roomCode)
    }
}

/**
 * Starts a synchronized Together Mode listening room for the currently playing track.
 */
fun FaserfPlaybackController.startTogetherForCurrentTrack() {
    val snap = _uiState.value
    val track = snap.track ?: return
    val pos = progressClock.currentPositionMs().coerceAtLeast(snap.positionMs)
    val bridge = UniversalHandoffBridgeHost.instance
    if (bridge != null) {
        bridge.startTogetherRoom(
            mediaKind = "music",
            itemId = track.id,
            title = track.title.ifBlank { "Music" },
            positionMs = pos,
        )
        _uiState.value = snap.copy(statusMessage = "Together room requested for ${track.title}")
    } else {
        createTogetherRoom(track.title.ifBlank { "Living Room" })
    }
}

/**
 * Reconstructs the full track queue & playback state from an incoming [UniversalHandoffPayload]
 * and resumes seamlessly at `payload.positionMs`.
 */
fun FaserfPlaybackController.resumeFromUniversalHandoff(payload: UniversalHandoffPayload): Boolean {
    val parsedQueue = parseQueueFromHandoffPayload(payload)
    val queue = parsedQueue.ifEmpty {
        val fallbackId = payload.itemId?.takeIf { it.isNotBlank() } ?: payload.streamUrl.ifBlank { payload.title }
        if (fallbackId.isBlank()) return false
        listOf(
            de.faserf.mediacore.sync.PlaybackTrack(
                id = fallbackId,
                uri = payload.streamUrl,
                title = payload.title.ifBlank { "Music" },
                artist = payload.subtitle,
                artworkUrl = payload.artworkUrl,
                durationMs = payload.durationMs.coerceAtLeast(0L),
                source = payload.provider.orEmpty(),
                streamUrl = payload.streamUrl,
            ),
        )
    }
    val idx = payload.startIndex.coerceIn(0, queue.lastIndex)
    val target = queue[idx]
    val nextRepeat = payload.repeatMode?.lowercase()?.takeIf { it in setOf("off", "all", "one") }
        ?: _uiState.value.repeatMode
    _uiState.value = _uiState.value.copy(
        shuffle = payload.shuffle,
        repeatMode = nextRepeat,
        togetherRoomCode = payload.togetherRoomId.orEmpty().ifBlank { _uiState.value.togetherRoomCode },
    )
    playTrack(target, queue)
    val startMs = payload.positionMs.coerceAtLeast(0L)
    if (startMs > 0L || !payload.isPlaying) {
        scope.launch {
            var waited = 0
            while (waited < 24 && (_uiState.value.track?.id != target.id || _uiState.value.durationMs <= 0L)) {
                kotlinx.coroutines.delay(200L)
                waited++
            }
            if (startMs > 0L) seekToMs(startMs)
            if (!payload.isPlaying && _uiState.value.isPlaying) togglePlayPause()
        }
    }
    return true
}

private fun parseQueueFromHandoffPayload(payload: UniversalHandoffPayload): List<de.faserf.mediacore.sync.PlaybackTrack> {
    val raw = payload.tracksMetaJson?.takeIf { it.isNotBlank() } ?: return emptyList()
    return runCatching {
        val arr = JSONArray(raw)
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id").ifBlank { continue }
                val stream = o.optString("streamUrl", o.optString("stream_url"))
                add(
                    de.faserf.mediacore.sync.PlaybackTrack(
                        id = id,
                        uri = stream,
                        title = o.optString("title", "Track"),
                        artist = o.optString("artist"),
                        album = o.optString("album"),
                        artworkUrl = o.optString("artworkUrl", o.optString("artwork_url")),
                        durationMs = o.optLong("durationMs", o.optLong("duration_ms", 0L)).coerceAtLeast(0L),
                        source = o.optString("source", payload.provider.orEmpty()),
                        streamUrl = stream,
                    ),
                )
            }
        }
    }.getOrDefault(emptyList())
}
