// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.deeplink.MusicDeepLinkKind
import de.faserf.mediahub.deeplink.MusicDeepLinkPreview
import de.faserf.mediahub.deeplink.MusicDeepLinkResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * Triggers the non-autoplaying deep-link preview sheet (`A2`) and hybrid Spotify Jam <-> Together
 * room bridge (`A1`).
 */
fun FaserfPlaybackController.openDeepLinkPreview(rawUrl: String) {
    val clean = rawUrl.trim()
    if (clean.isEmpty()) return
    _uiState.value = _uiState.value.copy(
        pendingDeepLinkUrl = clean,
        pendingDeepLinkPreview = null,
        isResolvingDeepLink = true,
    )
    scope.launch {
        val cfg = configStore.current
        val preview = MusicDeepLinkResolver.resolvePreview(
            rawUrl = clean,
            mediaHubUrl = cfg.mediaHubUrl,
            mediaHubToken = cfg.mediaHubToken,
            innerTube = innerTubeAudio,
        )
        _uiState.value = _uiState.value.copy(
            pendingDeepLinkPreview = preview,
            isResolvingDeepLink = false,
        )
    }
}

fun FaserfPlaybackController.dismissDeepLinkPreview() {
    _uiState.value = _uiState.value.copy(
        pendingDeepLinkUrl = null,
        pendingDeepLinkPreview = null,
        isResolvingDeepLink = false,
    )
}

fun FaserfPlaybackController.previewAsTrack(preview: MusicDeepLinkPreview): PlaybackTrack =
    preview.tracks.firstOrNull() ?: PlaybackTrack(
        id = if (preview.request.provider == "youtube_music") preview.request.id
        else "spotify:${preview.request.kind.name.lowercase()}:${preview.request.id}",
        uri = preview.canonicalUrl.ifBlank { preview.request.rawUrl },
        title = preview.title,
        artist = preview.artist,
        artworkUrl = preview.artworkUrl,
        source = preview.request.provider,
    )

fun FaserfPlaybackController.joinSpotifyJamHybrid(preview: MusicDeepLinkPreview, onJoined: () -> Unit = {}) {
    val req = preview.request
    scope.launch {
        val cfg = configStore.current
        var roomCode = "jam-${req.id.replace(Regex("[^A-Za-z0-9_-]"), "").take(20).ifBlank { "session" }}"
        var modeLabel = "Cevlon Together fallback"
        if (cfg.mediaHubUrl.isNotBlank()) {
            withContext(Dispatchers.IO) {
                runCatching {
                    val payload = JSONObject()
                        .put("session_id", req.id)
                        .put("raw_url", req.rawUrl)
                        .put("title", preview.title)
                        .put("kind", req.kind.name.lowercase())
                        .toString()
                        .toRequestBody("application/json; charset=utf-8".toMediaType())
                    val httpReq = Request.Builder()
                        .url("${cfg.mediaHubUrl.trimEnd('/')}/api/v1/together/spotify-jam")
                        .apply { if (cfg.mediaHubToken.isNotBlank()) header("Authorization", "Bearer ${cfg.mediaHubToken}") }
                        .post(payload)
                        .build()
                    de.faserf.ecosystem.http.FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 10_000)
                        .newCall(httpReq).execute().use { resp ->
                            if (resp.isSuccessful) {
                                val obj = JSONObject(resp.body?.string().orEmpty())
                                roomCode = obj.optString("room_code").ifBlank { roomCode }
                                modeLabel = if (obj.optString("mode") == "hybrid_connected") "Spotify Bridge + Together" else "Cevlon Together"
                            }
                        }
                }
            }
        }
        _uiState.value = _uiState.value.copy(
            togetherRoomCode = roomCode,
            statusMessage = "Joined $roomCode ($modeLabel)",
        )
        togetherClient.connect(roomCode)
        dismissDeepLinkPreview()
        onJoined()
    }
}
