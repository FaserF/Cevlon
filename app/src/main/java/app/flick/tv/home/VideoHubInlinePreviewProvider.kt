// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.InlinePreviewRequest
import de.faserf.plugin.InlinePreviewSpec
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videohub.VideoHubController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Resolves muted recommendation YouTube trailers via Media Hub `/api/v1/media/preview/resolve`
 * with automatic fallback to the local `VideoHubController` gateway extractor.
 */
class VideoHubInlinePreviewProvider(
    private val configProvider: () -> FaserfRuntimeConfig,
    private val videoHubControllerProvider: () -> VideoHubController?,
    private val httpClient: OkHttpClient = defaultClient,
) : InlinePreviewProvider {
    override val providerSlug: String = SLUG

    override fun canHandle(request: InlinePreviewRequest): Boolean {
        val src = request.sourcePlugin.trim().lowercase()
        if (src == SLUG || src == "youtube" || src == "seerr" || src == "streamhub_ai") return true
        return request.trailerUrl.isNotBlank()
    }

    override suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec? {
        val cfg = configProvider()
        val videoId = extractVideoId(request.trailerUrl.ifBlank { request.itemId })
        val maxHeight = request.maxHeight.coerceIn(360, 1080)
        val resumeMs = request.resumePositionMs.coerceAtLeast(0L)

        // 1. Try unified Media Hub preview resolver when configured.
        if (cfg.mediaHubUrl.isNotBlank() && cfg.mediaHubToken.isNotBlank()) {
            val remote = resolveViaMediaHub(cfg, request, videoId, maxHeight, resumeMs)
            if (remote != null) return remote
        }

        // 2. Fallback to local VideoHub extractor gateway for YouTube video IDs.
        if (videoId.isNotBlank()) {
            val ctrl = videoHubControllerProvider()
            val settings = VideoSettingsConfig.fromJson(cfg.videoSettingsJson)
            val bundle = runCatching {
                ctrl?.resolvePlaybackBundle(videoId, settings)
            }.onFailure { err ->
                FaserfLogger.d(TAG, "Local trailer resolve failed for $videoId: ${err.message}")
            }.getOrNull()
            val streamUrl = bundle?.hlsManifestUrl?.takeIf { it.startsWith("http") }
                ?: bundle?.videoStreams?.firstOrNull { it.url.startsWith("http") }?.url
            if (streamUrl != null) {
                val baseLink = request.metadata["fullscreen_deep_link"]
                    ?.takeIf { it.isNotBlank() }
                    ?: "faserf-app://video/play?videoId=${enc(videoId)}"
                return InlinePreviewSpec(
                    streamUrl = streamUrl,
                    startPositionMs = 0L,
                    isTrailer = true,
                    suppressProgressReporting = true,
                    fullscreenDeepLink = baseLink,
                    providerSlug = SLUG,
                )
            }
        }
        return null
    }

    private suspend fun resolveViaMediaHub(
        cfg: FaserfRuntimeConfig,
        request: InlinePreviewRequest,
        videoId: String,
        maxHeight: Int,
        resumeMs: Long,
    ): InlinePreviewSpec? = withContext(Dispatchers.IO) {
        runCatching {
            val base = cfg.mediaHubUrl.trimEnd('/')
            val src = request.sourcePlugin.ifBlank { SLUG }
            val query = buildList {
                add("item_id=${enc(request.itemId.ifBlank { videoId })}")
                add("source_plugin=${enc(src)}")
                add("media_kind=${enc(request.mediaKind)}")
                if (request.trailerUrl.isNotBlank()) add("trailer_url=${enc(request.trailerUrl)}")
                if (resumeMs > 0L) add("resume_position_ms=$resumeMs")
                add("max_height=$maxHeight")
            }.joinToString("&")
            val req = Request.Builder()
                .url("$base/api/v1/media/preview/resolve?$query")
                .header("Accept", "application/json")
                .header("Authorization", "Bearer ${cfg.mediaHubToken.trim()}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val json = JSONObject(resp.body?.string().orEmpty())
                if (!json.optBoolean("preview_available", false)) return@use null
                val streamUrl = json.optString("preview_stream_url").trim()
                if (!streamUrl.startsWith("http")) return@use null
                val fallbackFrames = mutableListOf<String>()
                json.optJSONObject("storyboard")?.optJSONArray("frames")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        arr.optString(i).takeIf { it.startsWith("http") }?.let(fallbackFrames::add)
                    }
                }
                InlinePreviewSpec(
                    streamUrl = streamUrl,
                    startPositionMs = resumeMs.coerceAtLeast(0L),
                    isTrailer = request.mediaKind.equals("trailer", ignoreCase = true) || request.trailerUrl.isNotBlank(),
                    suppressProgressReporting = true,
                    fullscreenDeepLink = json.optString("fullscreen_deep_link"),
                    handoffToken = json.optString("handoff_token"),
                    fallbackFrames = fallbackFrames,
                    providerSlug = SLUG,
                )
            }
        }.onFailure { err ->
            FaserfLogger.d(TAG, "Media Hub preview resolve failed: ${err.message}")
        }.getOrNull()
    }

    private fun extractVideoId(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        val patterns = listOf(
            Regex("""[?&]v=([A-Za-z0-9_-]{6,16})"""),
            Regex("""youtu\.be/([A-Za-z0-9_-]{6,16})"""),
            Regex("""/embed/([A-Za-z0-9_-]{6,16})"""),
            Regex("""^([A-Za-z0-9_-]{11})$"""),
        )
        return patterns.firstNotNullOfOrNull { it.find(text)?.groupValues?.getOrNull(1) }.orEmpty()
    }

    private fun enc(value: String): String = URLEncoder.encode(value, Charsets.UTF_8.name())

    companion object {
        const val SLUG = "video-hub"
        private const val TAG = "VideoHubPreview"
        private val defaultClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(6, TimeUnit.SECONDS)
                .readTimeout(10, TimeUnit.SECONDS)
                .build()
        }
    }
}
