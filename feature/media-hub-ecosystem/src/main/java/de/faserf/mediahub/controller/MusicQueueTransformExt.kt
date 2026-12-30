// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.mediacore.sync.PlaybackTrack

/** Applies pure [MusicQueueOperations] transforms anchored to the active track. */
fun FaserfPlaybackController.applyQueueTransform(op: String) {
    val snap = uiState.value
    val active = snap.track
    val activeIdx = if (active == null) -1 else snap.queue.indexOfFirst { it.id == active.id }
    val transformed: List<PlaybackTrack> = when (op.lowercase()) {
        "dedupe" -> MusicQueueOperations.deduplicate(snap.queue, active?.id)
        "sort_title" -> MusicQueueOperations.sortUpcoming(snap.queue, activeIdx, "title")
        "sort_artist" -> MusicQueueOperations.sortUpcoming(snap.queue, activeIdx, "artist")
        "reverse" -> MusicQueueOperations.reverseUpcoming(snap.queue, activeIdx)
        "shuffle_upcoming" -> MusicQueueOperations.shuffleUpcomingOnly(snap.queue, activeIdx)
        else -> return
    }
    if (transformed.isNotEmpty()) {
        playTrack(active ?: transformed.first(), transformed)
    }
}
