// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.plugin.InlinePreviewProvider
import de.faserf.plugin.InlinePreviewRequest
import de.faserf.plugin.InlinePreviewSpec
import java.net.URLEncoder

/**
 * Resolves muted HLS inline preview streams for Jellyfin/Emby items with
 * `suppressProgressReporting = true`, preserving exact resume position for seamless
 * fullscreen handoff into `CinemaPlayerActivity`.
 */
class JellyfinInlinePreviewProvider(
    private val vaultManagerProvider: () -> CinemaVaultManager?,
) : InlinePreviewProvider {
    override val providerSlug: String = SLUG

    override fun canHandle(request: InlinePreviewRequest): Boolean {
        val src = request.sourcePlugin.trim().lowercase()
        if (src == SLUG || src == "cinema" || src == "emby") return true
        return src.isEmpty() && request.itemId.isNotBlank() && request.trailerUrl.isBlank()
    }

    override suspend fun resolvePreview(request: InlinePreviewRequest): InlinePreviewSpec? {
        val targetId = request.episodeId?.takeIf { it.isNotBlank() } ?: request.itemId.trim()
        if (targetId.isEmpty()) return null
        val serverId = request.metadata["server_id"]?.takeIf { it.isNotBlank() }
        val vault = vaultManagerProvider()?.vault?.value ?: return null
        val server = serverId?.let { vault.findById(it) } ?: vault.activeServer ?: return null
        val baseUrl = server.preferredUrl?.trimEnd('/') ?: return null
        val token = server.token.orEmpty().trim()
        val encodedId = URLEncoder.encode(targetId, Charsets.UTF_8.name())
        val maxHeight = request.maxHeight.coerceIn(360, 1080)
        val startMs = request.resumePositionMs.coerceAtLeast(0L)
        val startTicks = startMs * 10_000L
        val query = buildList {
            if (token.isNotEmpty()) add("api_key=${URLEncoder.encode(token, Charsets.UTF_8.name())}")
            add("DeviceId=cevlon-tv-preview")
            add("MaxHeight=$maxHeight")
            add("StartTimeTicks=$startTicks")
            add("ReportProgress=false")
        }.joinToString("&")
        val directOverride = request.metadata["preview_stream_url"]?.trim().orEmpty()
        val streamUrl = if (directOverride.startsWith("http")) directOverride else "$baseUrl/Videos/$encodedId/master.m3u8?$query"
        val headers = if (token.isNotEmpty()) {
            de.faserf.common.JellyfinAuthHeaders.map(token, deviceId = "cevlon-tv-preview")
        } else {
            emptyMap()
        }
        val deepLink = buildString {
            append("faserf-app://cinema/play?id=")
            append(encodedId)
            if (server.id.isNotBlank()) {
                append("&server=")
                append(URLEncoder.encode(server.id, Charsets.UTF_8.name()))
            }
            if (startMs > 0L) append("&startMs=$startMs")
        }
        return InlinePreviewSpec(
            streamUrl = streamUrl,
            headers = headers,
            startPositionMs = startMs,
            isTrailer = false,
            suppressProgressReporting = true,
            fullscreenDeepLink = deepLink,
            providerSlug = SLUG,
        )
    }

    companion object {
        const val SLUG = "jellyfin"
    }
}
