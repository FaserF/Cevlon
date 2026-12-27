// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import de.faserf.mediacore.sync.PlaybackTrack

/**
 * Pure JVM model builder for [FaserfCarBrowseScreen] (Android Auto).
 */
data class CarBrowseEntry(
    val id: String,
    val title: String,
    val subtitle: String,
    val isNowPlaying: Boolean = false,
)

object FaserfCarBrowseModel {
    const val MAX_ROWS = 6

    fun buildRows(
        currentTrack: PlaybackTrack?,
        isPlaying: Boolean,
        queue: List<PlaybackTrack>,
        libraryTracks: List<PlaybackTrack>,
    ): List<CarBrowseEntry> {
        val entries = mutableListOf<CarBrowseEntry>()
        if (currentTrack != null) {
            val stateLabel = if (isPlaying) "Playing" else "Paused"
            val artist = currentTrack.artist.ifBlank { "FaserF Media" }
            entries += CarBrowseEntry(
                id = "now:${currentTrack.id}",
                title = currentTrack.title.ifBlank { "Untitled" },
                subtitle = "$stateLabel · $artist",
                isNowPlaying = true,
            )
        }
        val candidates = (queue + libraryTracks)
            .filter { it.id != currentTrack?.id }
            .distinctBy { it.id }
            .take((MAX_ROWS - entries.size).coerceAtLeast(0))
        candidates.forEach { track ->
            entries += CarBrowseEntry(
                id = track.id,
                title = track.title.ifBlank { "Untitled" },
                subtitle = track.artist.ifBlank { "Library" },
                isNowPlaying = false,
            )
        }
        return entries
    }
}
