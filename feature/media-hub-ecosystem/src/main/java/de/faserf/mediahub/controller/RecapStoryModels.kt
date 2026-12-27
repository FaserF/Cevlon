// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

/**
 * Pure JVM models and aggregator for interactive Recap Stories cards.
 */
enum class RecapStoryKind {
    SUMMARY,
    FAVORITES,
    LIBRARY,
    QUEUE,
    AUDIO_LAB,
}

data class RecapStoryCard(
    val id: String,
    val kind: RecapStoryKind,
    val eyebrow: String,
    val headline: String,
    val body: String,
    val metricValue: String,
    val metricLabel: String,
)

object RecapStoryAggregator {
    fun buildStories(state: NativePlayerUiState): List<RecapStoryCard> {
        val cards = mutableListOf<RecapStoryCard>()

        val summaryBody = state.replaySummary.trim().ifEmpty {
            if (state.track != null) {
                "Currently vibing to ${state.track.title} by ${state.track.artist.ifBlank { "Unknown" }}."
            } else {
                "Play tracks to unlock your personalized Replay summary."
            }
        }
        cards += RecapStoryCard(
            id = "summary",
            kind = RecapStoryKind.SUMMARY,
            eyebrow = "RECAP",
            headline = "Your Listening Story",
            body = summaryBody,
            metricValue = if (state.queueHistoryCount > 0) "${state.queueHistoryCount}" else "Live",
            metricLabel = if (state.queueHistoryCount > 0) "Saved Mixes" else "Session",
        )

        cards += RecapStoryCard(
            id = "favorites",
            kind = RecapStoryKind.FAVORITES,
            eyebrow = "LIKED",
            headline = "Saved Favorites",
            body = if (state.likedTrackIds.isEmpty()) {
                "Tap the heart on any track to build your Favorites highlight."
            } else {
                "You have ${state.likedTrackIds.size} liked tracks synced across devices."
            },
            metricValue = "${state.likedTrackIds.size}",
            metricLabel = "Tracks",
        )

        val totalSources = state.libraryTracks.size + state.localTracks.size
        cards += RecapStoryCard(
            id = "library",
            kind = RecapStoryKind.LIBRARY,
            eyebrow = "LIBRARY",
            headline = "Music Footprint",
            body = "${state.libraryTracks.size} cloud tracks, ${state.localTracks.size} local files, and ${state.radioStations.size} stations ready.",
            metricValue = "$totalSources",
            metricLabel = "Catalog",
        )

        if (state.queue.isNotEmpty()) {
            val topArtists = state.queue
                .map { it.artist.trim() }
                .filter { it.isNotEmpty() }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedByDescending { it.value }
                .take(2)
                .joinToString(" · ") { it.key }
            cards += RecapStoryCard(
                id = "queue",
                kind = RecapStoryKind.QUEUE,
                eyebrow = "UP NEXT",
                headline = "Active Queue Snapshot",
                body = if (topArtists.isNotEmpty()) "Heavy rotation: $topArtists." else "${state.queue.size} tracks queued for continuous playback.",
                metricValue = "${state.queue.size}",
                metricLabel = "In Queue",
            )
        }

        val eqName = state.eqPreset.name.ifBlank { "Flat" }
        val codec = state.codecBadge.ifBlank { state.musicBitratePreset.name }
        cards += RecapStoryCard(
            id = "audio_lab",
            kind = RecapStoryKind.AUDIO_LAB,
            eyebrow = "AUDIO LAB",
            headline = "Sound Profile",
            body = "EQ: $eqName · Route: ${state.activeAudioRoute.label} · Transition: ${state.transitionStyle.name}.",
            metricValue = codec.take(12),
            metricLabel = "Quality",
        )

        return cards
    }
}
