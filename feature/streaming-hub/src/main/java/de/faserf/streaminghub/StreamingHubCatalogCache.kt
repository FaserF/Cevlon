// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.streaminghub

import de.faserf.streaming.StreamingService
import de.faserf.streaming.StreamingSource
import de.faserf.streaming.StreamingTitle
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

/**
 * Local disk cache for remote trending/discover Streaming Hub titles plus
 * user-friendly mapping for raw DNS/network exceptions.
 */
internal object StreamingHubCatalogCache {
    const val CACHE_FILE_NAME = "streaming_catalog_cache.json"
    private const val MAX_CACHED_TITLES = 60

    fun formatFriendlyError(error: Throwable?, showingCached: Boolean): String? {
        if (error == null) return null
        val msg = error.message.orEmpty()
        val isDnsOrNet = error is UnknownHostException ||
            error is ConnectException ||
            error is SocketTimeoutException ||
            msg.contains("Unable to resolve host", ignoreCase = true) ||
            msg.contains("Failed to connect", ignoreCase = true) ||
            msg.contains("timeout", ignoreCase = true)
        return when {
            isDnsOrNet && showingCached ->
                "Could not reach Seerr / Media-Hub server. Showing cached titles — check Plugin Settings or retry."
            isDnsOrNet ->
                "Could not reach Seerr / Media-Hub server. Check server URL in Plugin Settings or retry."
            msg.contains("Neither Seerr proxy nor TMDB", ignoreCase = true) ->
                "Streaming Hub is not configured yet. Add Seerr, Media-Hub, or a TMDB token in Plugin Settings."
            msg.isNotBlank() && showingCached -> "$msg (showing cached titles)"
            msg.isNotBlank() -> msg
            else -> "Could not refresh Streaming Hub catalog."
        }
    }

    fun load(file: File?): List<StreamingTitle> {
        if (file == null || !file.isFile) return emptyList()
        return runCatching {
            val arr = JSONArray(file.readText(Charsets.UTF_8))
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val svc = StreamingService.fromId(obj.optString("service")) ?: continue
                    val title = obj.optString("title").trim()
                    if (title.isEmpty()) continue
                    add(
                        StreamingTitle(
                            id = obj.optString("id").ifBlank { "cache:${svc.id}:${title.lowercase()}" },
                            title = title,
                            subtitle = obj.optString("subtitle"),
                            service = svc,
                            source = StreamingSource.TMDB_TRENDING,
                            posterUrl = obj.optString("poster_url").ifBlank { null },
                            backdropUrl = obj.optString("backdrop_url").ifBlank { null },
                            deepLinkUri = obj.optString("deep_link_uri").ifBlank { null },
                            webUrl = obj.optString("web_url").ifBlank { null },
                            lastInteractionMs = obj.optLong("last_interaction_ms", 0L),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun save(file: File?, entries: List<StreamingTitle>) {
        if (file == null || entries.isEmpty()) return
        runCatching {
            file.parentFile?.mkdirs()
            val arr = JSONArray()
            entries.take(MAX_CACHED_TITLES).forEach { title ->
                arr.put(
                    JSONObject()
                        .put("id", title.id)
                        .put("title", title.title)
                        .put("subtitle", title.subtitle)
                        .put("service", title.service.id)
                        .put("poster_url", title.posterUrl ?: JSONObject.NULL)
                        .put("backdrop_url", title.backdropUrl ?: JSONObject.NULL)
                        .put("deep_link_uri", title.deepLinkUri ?: JSONObject.NULL)
                        .put("web_url", title.webUrl ?: JSONObject.NULL)
                        .put("last_interaction_ms", title.lastInteractionMs),
                )
            }
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(arr.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }
}
