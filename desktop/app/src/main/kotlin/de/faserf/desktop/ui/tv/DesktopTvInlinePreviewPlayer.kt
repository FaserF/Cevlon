// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.DesktopMpvHost
import de.faserf.desktop.MpvLibrary
import de.faserf.desktop.ui.EmbeddedMpvVideoPlane
import de.faserf.tvui.LocalTvPlatformBridge
import de.faserf.tvui.preview.TvActivePreviewState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.awt.GraphicsEnvironment
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

/** Resolved server inline preview payload from `/api/v1/media/preview/resolve`. */
data class ResolvedTvPreviewEndpoint(
    val previewStreamUrl: String = "",
    val trailerUrl: String? = null,
    val storyboardFrames: List<String> = emptyList(),
    val startPositionMs: Long = 0L,
)

/** Authenticated client calling `/api/v1/media/preview/resolve` with in-memory caching. */
class DesktopTvPreviewResolver(
    private val http: OkHttpClient,
    private val baseUrlProvider: () -> String,
    private val tokenProvider: () -> String,
) {
    private val cache = ConcurrentHashMap<String, ResolvedTvPreviewEndpoint>()

    suspend fun resolve(
        itemId: String,
        sourcePlugin: String = "jellyfin",
        mediaKind: String = "video",
        trailerUrl: String = "",
        resumePositionMs: Long = 0L,
        maxHeight: Int = 720,
        serverId: String = "",
    ): ResolvedTvPreviewEndpoint? {
        val base = baseUrlProvider().trim().trimEnd('/')
        val token = tokenProvider().trim()
        if (base.isBlank() || token.isBlank() || itemId.isBlank()) return null
        val clampedHeight = maxHeight.coerceIn(360, 1080)
        val cacheKey = "$base|$sourcePlugin|$serverId|$itemId|$clampedHeight"
        cache[cacheKey]?.let { return it }

        return withContext(Dispatchers.IO) {
            runCatching {
                val enc = { s: String -> URLEncoder.encode(s, Charsets.UTF_8) }
                val query = buildList {
                    add("source_plugin=${enc(sourcePlugin)}")
                    add("item_id=${enc(itemId)}")
                    add("media_kind=${enc(mediaKind)}")
                    add("resume_position_ms=${resumePositionMs.coerceAtLeast(0L)}")
                    add("max_height=$clampedHeight")
                    if (trailerUrl.isNotBlank()) add("trailer_url=${enc(trailerUrl)}")
                    if (serverId.isNotBlank()) add("server_id=${enc(serverId)}")
                }.joinToString("&")
                val req = Request.Builder()
                    .url("$base/api/v1/media/preview/resolve?$query")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val body = resp.body?.string().orEmpty()
                    val json = JSONObject(body)
                    val available = json.optBoolean("preview_available", false)
                    val rawStream = json.optString("preview_stream_url").trim()
                    val streamUrl = normalizePreviewUrl(rawStream, base)
                    val frames = buildList {
                        val sb = json.optJSONObject("storyboard")
                        val arr = sb?.optJSONArray("frames")
                        if (arr != null) {
                            for (i in 0 until arr.length()) {
                                val frame = normalizePreviewUrl(arr.optString(i).trim(), base)
                                if (frame.isNotBlank()) add(frame)
                            }
                        }
                    }
                    if (!available && streamUrl.isBlank() && frames.isEmpty()) return@use null
                    ResolvedTvPreviewEndpoint(
                        previewStreamUrl = streamUrl,
                        trailerUrl = trailerUrl.takeIf { it.startsWith("http") },
                        storyboardFrames = frames,
                        startPositionMs = json.optLong("start_position_ms", resumePositionMs).coerceAtLeast(0L),
                    ).also { cache[cacheKey] = it }
                }
            }.onFailure { err ->
                DesktopLog.d(TAG) { "Inline preview resolve failed for '$itemId': ${err.message}" }
            }.getOrNull()
        }
    }

    private fun normalizePreviewUrl(raw: String, baseUrl: String): String = when {
        raw.isBlank() -> ""
        raw.startsWith("http://", ignoreCase = true) || raw.startsWith("https://", ignoreCase = true) -> raw
        raw.startsWith("/") -> "$baseUrl$raw"
        else -> raw
    }

    companion object {
        private const val TAG = "DesktopTvPreviewResolver"
    }
}

/** Observed progress snapshot reported by [DesktopTvInlinePreviewPlayer]. */
data class DesktopPreviewPlaybackSnapshot(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val usingNativeMpv: Boolean = false,
)

/**
 * Single shared muted libmpv preview controller for Desktop TV mode.
 *
 * Keeps inline preview playback isolated from fullscreen `controller.mpvHost`, embeds via
 * `wid=<hwnd>` when a native AWT Canvas HWND is available, and never fakes `isPlaying = true`
 * when headless or when libmpv is unavailable.
 */
class DesktopTvInlinePreviewPlayer(
    private val mpvAvailableProvider: () -> Boolean = { MpvLibrary.resolve() != null },
    private val mpvHostFactory: () -> DesktopMpvHost = { DesktopMpvHost.fromBundledLibrary() },
) : AutoCloseable {
    private val lock = Any()
    private var mpvHost: DesktopMpvHost? = null

    @Volatile var activeItemId: String? = null
        private set
    @Volatile var activeStreamUrl: String = ""
        private set
    @Volatile var activeHwnd: Long = 0L
        private set
    @Volatile var usingNativeMpv: Boolean = false
        private set
    @Volatile var lastStartMs: Long = 0L
        private set
    @Volatile var startedAtMs: Long = 0L
        private set

    fun start(
        itemId: String,
        streamUrl: String,
        hwnd: Long,
        startPositionMs: Long = 0L,
        maxHeight: Int = 720,
        headers: Map<String, String> = emptyMap(),
    ): Boolean = synchronized(lock) {
        if (itemId.isBlank() || streamUrl.isBlank()) {
            release()
            return false
        }
        if (activeItemId == itemId && activeStreamUrl == streamUrl && activeHwnd == hwnd && usingNativeMpv && mpvHost?.isInitialized == true) {
            return true
        }
        releaseLocked()
        activeItemId = itemId
        activeStreamUrl = streamUrl
        activeHwnd = hwnd
        lastStartMs = startPositionMs.coerceAtLeast(0L)
        startedAtMs = System.currentTimeMillis()

        // Avoid spawning a detached floating mpv window without an embedded native HWND.
        if (hwnd == 0L || !mpvAvailableProvider()) {
            usingNativeMpv = false
            return false
        }
        return runCatching {
            val host = mpvHostFactory()
            val clampedHeight = maxHeight.coerceIn(360, 1080)
            host.initialize(
                hwnd = hwnd,
                extraOptions = mapOf(
                    "mute" to "yes",
                    "volume" to "0",
                    "osd-bar" to "no",
                    "osd-level" to "0",
                    "loop-file" to "inf",
                    "ytdl-format" to "best[height<=$clampedHeight]",
                ),
                audioOnly = false,
            )
            if (headers.isNotEmpty()) {
                val framed = headers.entries
                    .filter { it.key.isNotBlank() && it.value.isNotBlank() }
                    .joinToString(",") { (k, v) ->
                        val entry = "$k: $v"
                        if (entry.contains(',') || entry.contains('%') || entry.contains('"')) {
                            "%${entry.toByteArray(Charsets.UTF_8).size}%$entry"
                        } else {
                            entry
                        }
                    }
                if (framed.isNotEmpty()) host.setProperty("http-header-fields", framed)
            }
            host.loadMedia(streamUrl, startSeconds = lastStartMs / 1000.0)
            mpvHost = host
            usingNativeMpv = true
            true
        }.getOrElse { err ->
            DesktopLog.w(TAG, err) { "Inline libmpv preview unavailable for '$itemId'; falling back to storyboard metadata" }
            usingNativeMpv = false
            false
        }
    }

    fun pollProgress(): DesktopPreviewPlaybackSnapshot = synchronized(lock) {
        val host = mpvHost
        if (!usingNativeMpv || host == null || !host.isInitialized) {
            return DesktopPreviewPlaybackSnapshot(
                positionMs = lastStartMs,
                durationMs = 0L,
                isPlaying = false,
                isBuffering = false,
                usingNativeMpv = false,
            )
        }
        val obs = host.pollObservedState()
        val posMs = obs.timePosSeconds?.let { (it * 1000.0).toLong().coerceAtLeast(0L) } ?: lastStartMs
        val durMs = obs.durationSeconds?.let { (it * 1000.0).toLong().coerceAtLeast(0L) } ?: 0L
        val isPlaying = obs.paused == false && obs.timePosSeconds != null
        val isBuffering = obs.timePosSeconds == null && !obs.eofReached
        return DesktopPreviewPlaybackSnapshot(
            positionMs = posMs,
            durationMs = durMs,
            isPlaying = isPlaying,
            isBuffering = isBuffering,
            usingNativeMpv = true,
        )
    }

    fun releaseIfActive(itemId: String) = synchronized(lock) {
        if (activeItemId == itemId) releaseLocked()
    }

    fun release() = synchronized(lock) { releaseLocked() }

    override fun close() = release()

    private fun releaseLocked() {
        runCatching { mpvHost?.close() }
        mpvHost = null
        activeItemId = null
        activeStreamUrl = ""
        activeHwnd = 0L
        usingNativeMpv = false
        lastStartMs = 0L
        startedAtMs = 0L
    }

    companion object {
        private const val TAG = "DesktopTvInlinePreviewPlayer"
    }
}

/**
 * Compose binding rendering [TvActivePreviewState] through a single muted [DesktopTvInlinePreviewPlayer]
 * or smoothly cycling storyboard frames when headless / libmpv is unavailable (never faking playback).
 */
@Composable
fun DesktopTvInlinePreviewSlot(
    player: DesktopTvInlinePreviewPlayer,
    state: TvActivePreviewState,
    maxHeight: Int,
    onProgress: (positionMs: Long, durationMs: Long, isPlaying: Boolean, isBuffering: Boolean) -> Unit,
    fallbackFramesProvider: (String?) -> List<String> = { emptyList() },
    modifier: Modifier = Modifier,
) {
    val itemId = state.activeItemId ?: return
    if (state.streamUrl.isBlank()) return

    val canTryNative = remember { !GraphicsEnvironment.isHeadless() && MpvLibrary.resolve() != null }
    var hwnd by remember(itemId) { mutableLongStateOf(0L) }
    var nativeActive by remember(itemId, state.streamUrl) { mutableStateOf(false) }
    var frameIndex by remember(itemId) { mutableIntStateOf(0) }
    val frames = remember(itemId, state.fallbackFrames) {
        state.fallbackFrames.ifEmpty { fallbackFramesProvider(itemId) }
    }

    LaunchedEffect(player, itemId, state.streamUrl, state.headers, state.startPositionMs, maxHeight, hwnd, canTryNative) {
        if (canTryNative && hwnd != 0L) {
            nativeActive = player.start(
                itemId = itemId,
                streamUrl = state.streamUrl,
                hwnd = hwnd,
                startPositionMs = state.startPositionMs,
                maxHeight = maxHeight,
                headers = state.headers,
            )
        } else {
            nativeActive = false
            player.release()
            onProgress(state.startPositionMs, 0L, false, false)
        }
    }

    LaunchedEffect(player, itemId, nativeActive, frames) {
        if (nativeActive) {
            while (true) {
                val snap = player.pollProgress()
                onProgress(snap.positionMs, snap.durationMs, snap.isPlaying, snap.isBuffering)
                delay(400L)
            }
        } else if (frames.isNotEmpty()) {
            while (true) {
                delay(1800L)
                frameIndex = (frameIndex + 1) % frames.size
                onProgress(state.startPositionMs, 0L, false, false)
            }
        }
    }

    DisposableEffect(player, itemId) {
        onDispose {
            player.releaseIfActive(itemId)
        }
    }

    Box(modifier = modifier.fillMaxSize().background(Color.Black)) {
        if (canTryNative) {
            EmbeddedMpvVideoPlane(
                modifier = Modifier.fillMaxSize(),
                onHwndReady = { readyHwnd -> hwnd = readyHwnd },
            )
        }
        if (!nativeActive && frames.isNotEmpty()) {
            val bridge = LocalTvPlatformBridge.current
            bridge.AsyncImage(
                model = frames[frameIndex % frames.size],
                contentDescription = "Preview storyboard",
                modifier = Modifier.fillMaxSize(),
                contentScale = ContentScale.Crop,
                fallback = {},
            )
            Text(
                text = "Storyboard",
                color = Color.White,
                fontSize = 11.sp,
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(8.dp)
                    .background(Color.Black.copy(alpha = 0.65f), RoundedCornerShape(4.dp))
                    .padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}
