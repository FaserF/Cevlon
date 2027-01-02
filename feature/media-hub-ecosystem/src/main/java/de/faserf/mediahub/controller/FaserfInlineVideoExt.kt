// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import android.view.TextureView
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.net.URLEncoder
import kotlin.math.abs

enum class InlineVideoStatus { IDLE, LOADING, READY, UNAVAILABLE }

data class InlineVideoSession(
    val trackId: String = "",
    val videoUrl: String = "",
    val headers: Map<String, String> = emptyMap(),
    val aspectRatio: Float = 16f / 9f,
    val status: InlineVideoStatus = InlineVideoStatus.IDLE,
    val error: String = "",
)

private val YT_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")
private val YT_URL_ID_REGEX = Regex("""(?:[?&]v=|youtu\.be/|/shorts/|/embed/)([A-Za-z0-9_-]{11})""")
private val DIRECT_VIDEO_EXT_REGEX = Regex("""\.(mp4|webm|mkv|m3u8)$""", RegexOption.IGNORE_CASE)
private const val PIPED_FALLBACK_BASE = "https://pipedapi.kavin.rocks"
private const val SYNC_DRIFT_THRESHOLD_MS = 450L

internal fun isEligibleForInlineVideo(track: PlaybackTrack): Boolean =
    track.id.isNotBlank() && MusicSourceProvider.fromRaw(track.source) != MusicSourceProvider.RADIO

internal fun isDirectVideoStreamUrl(url: String): Boolean {
    val clean = url.trim().substringBefore('?').substringBefore('#')
    return clean.startsWith("http", ignoreCase = true) && DIRECT_VIDEO_EXT_REGEX.containsMatchIn(clean)
}

internal fun extractYouTubeVideoId(rawId: String, uri: String = ""): String? {
    val trimmed = rawId.trim()
    val stripped = when {
        trimmed.startsWith("yt:", ignoreCase = true) -> trimmed.substringAfter(':').trim()
        trimmed.startsWith("youtube:", ignoreCase = true) -> trimmed.substringAfter(':').trim()
        trimmed.startsWith("ytm:", ignoreCase = true) -> trimmed.substringAfter(':').trim()
        else -> trimmed
    }
    if (YT_ID_REGEX.matches(stripped)) return stripped
    YT_URL_ID_REGEX.find(uri)?.groupValues?.getOrNull(1)?.let { return it }
    YT_URL_ID_REGEX.find(trimmed)?.groupValues?.getOrNull(1)?.let { return it }
    return null
}

internal fun resolveHubVideoUrl(
    recommendedOrRaw: String,
    mediaHubUrl: String,
    mediaHubToken: String,
    extraHeaders: Map<String, String> = emptyMap(),
): Pair<String, Map<String, String>>? {
    val raw = recommendedOrRaw.trim()
    if (raw.isBlank()) return null
    val hub = mediaHubUrl.trim().trimEnd('/')
    val tok = mediaHubToken.trim()
    val headers = LinkedHashMap<String, String>(extraHeaders)
    val url = when {
        raw.startsWith("/") && hub.isNotBlank() -> {
            if (tok.isNotBlank() && headers.keys.none { it.equals("Authorization", ignoreCase = true) }) {
                headers["Authorization"] = "Bearer $tok"
            }
            "$hub$raw"
        }
        raw.startsWith("http", ignoreCase = true) -> {
            if (hub.isNotBlank() && raw.startsWith(hub, ignoreCase = true) && tok.isNotBlank() &&
                headers.keys.none { it.equals("Authorization", ignoreCase = true) }
            ) {
                headers["Authorization"] = "Bearer $tok"
            }
            raw
        }
        else -> return null
    }
    return url to headers
}

internal fun parseResolvedVideoStream(
    jsonText: String,
    mediaHubUrl: String,
    mediaHubToken: String,
): Pair<String, Map<String, String>>? {
    val obj = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
    val extra = LinkedHashMap<String, String>()
    obj.optJSONObject("headers")?.let { hdr ->
        hdr.keys().forEach { k ->
            val v = hdr.optString(k).trim()
            if (v.isNotBlank()) extra[k] = v
        }
    }
    val candidates = listOf(
        obj.optString("recommended_stream_url"),
        obj.optString("hls_manifest_url"),
        obj.optString("hlsManifestUrl"),
        obj.optString("hls"),
        obj.optString("stream_url"),
        obj.optString("streamUrl"),
    )
    for (cand in candidates) {
        resolveHubVideoUrl(cand, mediaHubUrl, mediaHubToken, extra)?.let { return it }
    }
    for (arrKey in listOf("video_streams", "videoStreams", "formats")) {
        val arr = obj.optJSONArray(arrKey) ?: continue
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val mime = f.optString("mime_type", f.optString("mimeType"))
            if (f.optBoolean("is_audio_only", false) || mime.startsWith("audio/", ignoreCase = true)) continue
            val candidateUrl = f.optString("url")
            if (candidateUrl.isNotBlank()) {
                resolveHubVideoUrl(candidateUrl, mediaHubUrl, mediaHubToken, extra)?.let { return it }
            }
        }
    }
    return null
}

internal fun pickBestSearchVideoId(jsonText: String, targetDurationMs: Long): String? {
    val root = runCatching { JSONObject(jsonText) }.getOrNull() ?: return null
    val items: JSONArray = root.optJSONArray("items") ?: return null
    var bestId: String? = null
    var bestDiff = Long.MAX_VALUE
    for (i in 0 until items.length()) {
        val it = items.optJSONObject(i) ?: continue
        val vid = extractYouTubeVideoId(
            it.optString("video_id").ifBlank { it.optString("videoId").ifBlank { it.optString("id") } },
            it.optString("watch_url").ifBlank { it.optString("url") },
        ) ?: continue
        val durMs = when {
            it.has("duration_ms") -> it.optLong("duration_ms", 0L)
            it.has("duration") -> it.optLong("duration", 0L) * 1000L
            else -> 0L
        }
        val diff = if (targetDurationMs > 0L && durMs > 0L) abs(durMs - targetDurationMs) else i.toLong()
        if (diff < bestDiff) {
            bestDiff = diff
            bestId = vid
        }
    }
    return bestId
}

@UnstableApi
object InlineMusicVideoPool {
    private const val TAG = "InlineMusicVideoPool"
    private val _state = MutableStateFlow(InlineVideoSession())
    val state: StateFlow<InlineVideoSession> = _state.asStateFlow()

    @Volatile private var currentHeaders: Map<String, String> = emptyMap()
    private var player: ExoPlayer? = null
    private var boundViewRef: WeakReference<TextureView>? = null
    private var loadSeq = 0L

    private fun getOrCreate(context: Context): ExoPlayer {
        player?.let { return it }
        synchronized(this) {
            player?.let { return it }
            val appCtx = context.applicationContext
            val okHttp = FaserfHttpPool.client(connectTimeoutMs = 8_000, readTimeoutMs = 20_000)
                .newBuilder()
                .addInterceptor { chain ->
                    val req = chain.request()
                    val b = req.newBuilder()
                    currentHeaders.forEach { (k, v) -> if (req.header(k) == null) b.header(k, v) }
                    chain.proceed(b.build())
                }.build()
            val ds = OkHttpDataSource.Factory(okHttp)
            return ExoPlayer.Builder(appCtx)
                .setMediaSourceFactory(DefaultMediaSourceFactory(ds))
                .build()
                .apply {
                    volume = 0f
                    addListener(object : Player.Listener {
                        override fun onPlaybackStateChanged(playbackState: Int) {
                            if (playbackState == Player.STATE_READY) {
                                _state.update { if (it.videoUrl.isNotBlank()) it.copy(status = InlineVideoStatus.READY) else it }
                            }
                        }

                        override fun onVideoSizeChanged(videoSize: VideoSize) {
                            if (videoSize.width > 0 && videoSize.height > 0) {
                                val ratio = (videoSize.width.toFloat() * videoSize.pixelWidthHeightRatio) / videoSize.height.toFloat()
                                _state.update { it.copy(aspectRatio = ratio.coerceIn(0.6f, 2.4f)) }
                            }
                        }

                        override fun onPlayerError(error: PlaybackException) {
                            FaserfLogger.w(TAG, "Inline music video error: ${error.errorCodeName}", error)
                            _state.update { it.copy(status = InlineVideoStatus.UNAVAILABLE, error = error.errorCodeName) }
                        }
                    })
                    player = this
                }
        }
    }

    fun markLoading(trackId: String) {
        loadSeq++
        _state.value = InlineVideoSession(trackId = trackId, status = InlineVideoStatus.LOADING)
    }

    fun markUnavailable(trackId: String, reason: String = "") {
        _state.value = InlineVideoSession(trackId = trackId, status = InlineVideoStatus.UNAVAILABLE, error = reason)
    }

    fun load(context: Context, trackId: String, videoUrl: String, headers: Map<String, String>, startPosMs: Long, isPlaying: Boolean, speed: Float) {
        currentHeaders = headers
        val p = getOrCreate(context)
        val same = _state.value.trackId == trackId && _state.value.videoUrl == videoUrl && _state.value.status == InlineVideoStatus.READY
        if (same) { syncClock(startPosMs, isPlaying, speed); return }
        _state.value = InlineVideoSession(trackId = trackId, videoUrl = videoUrl, headers = headers, status = InlineVideoStatus.LOADING)
        p.setMediaItem(MediaItem.fromUri(videoUrl), startPosMs.coerceAtLeast(0L))
        p.playbackParameters = PlaybackParameters(speed.coerceIn(0.5f, 3.0f), 1.0f)
        p.volume = 0f
        p.playWhenReady = isPlaying
        p.prepare()
        boundViewRef?.get()?.let { p.setVideoTextureView(it) }
    }

    fun attachTextureView(context: Context, view: TextureView) {
        val p = getOrCreate(context)
        val prev = boundViewRef?.get()
        if (prev !== view) {
            if (prev != null) p.clearVideoTextureView(prev)
            boundViewRef = WeakReference(view)
            p.setVideoTextureView(view)
        }
    }

    fun detachTextureView(view: TextureView) {
        if (boundViewRef?.get() === view) {
            player?.clearVideoTextureView(view)
            boundViewRef = null
        }
    }

    fun syncClock(audioPosMs: Long, isPlaying: Boolean, speed: Float) {
        val p = player ?: return
        if (_state.value.status != InlineVideoStatus.READY && _state.value.status != InlineVideoStatus.LOADING) return
        if (p.playWhenReady != isPlaying) p.playWhenReady = isPlaying
        val clampedSpeed = speed.coerceIn(0.5f, 3.0f)
        if (abs(p.playbackParameters.speed - clampedSpeed) > 0.01f) {
            p.playbackParameters = PlaybackParameters(clampedSpeed, 1.0f)
        }
        if (p.playbackState == Player.STATE_READY && abs(p.currentPosition - audioPosMs) > SYNC_DRIFT_THRESHOLD_MS) {
            p.seekTo(audioPosMs.coerceAtLeast(0L))
        }
    }

    fun stopAndClear() {
        loadSeq++
        currentHeaders = emptyMap()
        player?.let { p ->
            boundViewRef?.get()?.let { p.clearVideoTextureView(it) }
            p.stop()
            p.clearMediaItems()
        }
        boundViewRef = null
        _state.value = InlineVideoSession()
    }
}

private suspend fun resolveInlineMusicVideo(
    track: PlaybackTrack,
    mediaHubUrl: String,
    mediaHubToken: String,
): Pair<String, Map<String, String>>? = withContext(Dispatchers.IO) {
    if (!isEligibleForInlineVideo(track)) return@withContext null
    if (isDirectVideoStreamUrl(track.uri)) return@withContext track.uri.trim() to emptyMap()
    val http = FaserfHttpPool.client(connectTimeoutMs = 6_000, readTimeoutMs = 15_000)
    val hub = mediaHubUrl.trim().trimEnd('/')
    val tok = mediaHubToken.trim()

    fun getBody(url: String, useAuth: Boolean): String? = runCatching {
        val req = Request.Builder().url(url).apply {
            if (useAuth && tok.isNotBlank()) header("Authorization", "Bearer $tok")
        }.build()
        http.newCall(req).execute().use { r -> if (r.isSuccessful) r.body?.string() else null }
    }.getOrNull()

    var videoId = extractYouTubeVideoId(track.id, track.uri)
    if (videoId == null) {
        val query = "${track.artist} ${track.title} official video".trim()
        val q = URLEncoder.encode(query, "UTF-8")
        if (hub.isNotBlank()) {
            getBody("$hub/api/v1/video/search?q=$q&limit=3", true)?.let { videoId = pickBestSearchVideoId(it, track.durationMs) }
        }
        if (videoId == null) {
            videoId = InlineVideoInnerTubeFallback.searchVideoId(http, query, track.durationMs)
        }
        if (videoId == null) {
            getBody("$PIPED_FALLBACK_BASE/search?q=$q&filter=videos", false)?.let { videoId = pickBestSearchVideoId(it, track.durationMs) }
        }
    }
    val vid = videoId ?: return@withContext null
    if (hub.isNotBlank()) {
        getBody("$hub/api/v1/video/resolve?id=$vid&max_height=720", true)?.let { body ->
            parseResolvedVideoStream(body, hub, tok)?.let { return@withContext it }
        }
    }
    InlineVideoInnerTubeFallback.resolveDirectVideo(http, vid, maxHeight = 720)?.let { return@withContext it }
    getBody("$PIPED_FALLBACK_BASE/streams/$vid", false)?.let { body ->
        parseResolvedVideoStream(body, "", "")?.let { return@withContext it }
    }
    null
}

@androidx.annotation.OptIn(UnstableApi::class)
fun FaserfPlaybackController.setSongVideoMode(mode: PlayerVisualMode) {
    setVisualMode(mode)
    if (mode != PlayerVisualMode.VIDEO) {
        InlineMusicVideoPool.stopAndClear()
        return
    }
    val track = _uiState.value.track ?: return
    if (!isEligibleForInlineVideo(track)) {
        _uiState.update { it.copy(visualMode = PlayerVisualMode.AUDIO, statusMessage = "No music video for live radio") }
        InlineMusicVideoPool.stopAndClear()
        return
    }
    val cur = InlineMusicVideoPool.state.value
    if (cur.trackId == track.id && (cur.status == InlineVideoStatus.READY || cur.status == InlineVideoStatus.LOADING)) return
    InlineMusicVideoPool.markLoading(track.id)
    val hub = configStore.current.mediaHubUrl
    val tok = configStore.current.mediaHubToken
    scope.launch {
        val resolved = resolveInlineMusicVideo(track, hub, tok)
        if (_uiState.value.visualMode != PlayerVisualMode.VIDEO || _uiState.value.track?.id != track.id) return@launch
        if (resolved == null) {
            InlineMusicVideoPool.markUnavailable(track.id, "not_found")
            _uiState.update { it.copy(visualMode = PlayerVisualMode.AUDIO, statusMessage = "No music video found — continuing audio") }
            return@launch
        }
        val startMs = progressClock.currentPositionMs().coerceAtLeast(_uiState.value.positionMs)
        InlineMusicVideoPool.load(appContext, track.id, resolved.first, resolved.second, startMs, _uiState.value.isPlaying, _uiState.value.playbackSpeed)
    }
}
