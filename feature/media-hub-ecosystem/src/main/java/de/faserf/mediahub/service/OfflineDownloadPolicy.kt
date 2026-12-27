// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

/**
 * Pure JVM policy helper for offline track downloads backed by [ExoDownloadService].
 */
data class OfflineDownloadSpec(
    val downloadId: String,
    val url: String,
    val title: String,
    val artist: String,
)

object OfflineDownloadPolicy {
    private val safeIdRegex = Regex("[^A-Za-z0-9._-]")

    fun sanitizeDownloadId(rawTrackId: String): String {
        val cleaned = rawTrackId.trim().replace(safeIdRegex, "_").trim('_')
        return if (cleaned.isNotEmpty()) cleaned.take(96) else "track_unknown"
    }

    fun isSupportedStreamUrl(rawUrl: String): Boolean {
        val u = rawUrl.trim().lowercase()
        return u.startsWith("https://") || u.startsWith("http://")
    }

    fun buildSpec(
        trackId: String,
        streamUrl: String,
        title: String,
        artist: String = "",
    ): OfflineDownloadSpec? {
        if (!isSupportedStreamUrl(streamUrl)) return null
        val safeTitle = title.trim().ifEmpty { "Unknown Track" }
        return OfflineDownloadSpec(
            downloadId = sanitizeDownloadId(trackId),
            url = streamUrl.trim(),
            title = safeTitle,
            artist = artist.trim(),
        )
    }
}
