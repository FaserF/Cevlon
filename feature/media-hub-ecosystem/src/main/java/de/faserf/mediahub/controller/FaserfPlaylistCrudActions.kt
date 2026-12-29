// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.providers.OfflineFeedSnapshot
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.launch

/**
 * Direct on-device Spotify / YouTube Music playlist CRUD, likes, tier refresh,
 * and Up-Next radio actions separated from [FaserfPlaybackController].
 */
fun FaserfPlaybackController.recheckAccountTiers() {
    scope.launch {
        _uiState.value = _uiState.value.copy(statusMessage = "Checking account tiers...")
        val sp = if (directDeps.credentialVault.readSpotify()?.hasSession == true) {
            runCatching { directDeps.directSpotify.refreshAccountProfile() }.getOrNull()
        } else null
        val yt = if (directDeps.credentialVault.readYouTube()?.hasSession == true) {
            runCatching { directDeps.directYtm.refreshAccountProfile() }.getOrNull()
        } else null
        val parts = buildList {
            sp?.let { add("Spotify: ${FreeTierContentPolicy.badgeLabel(it.effectiveTier)}") }
            yt?.let { add("YT: ${FreeTierContentPolicy.badgeLabel(it.effectiveTier)}") }
        }
        _uiState.value = _uiState.value.copy(
            statusMessage = parts.joinToString(" · ").ifBlank { "No signed-in provider accounts." },
        )
        refreshHomeAndLibrary()
    }
}

fun FaserfPlaybackController.createDirectPlaylist(
    provider: MusicSourceProvider,
    name: String,
    description: String = "",
) {
    val clean = name.trim()
    if (clean.isBlank()) return
    scope.launch {
        val created = when (provider) {
            MusicSourceProvider.SPOTIFY -> directDeps.directSpotify.createPlaylist(clean, description)
            MusicSourceProvider.YOUTUBE_MUSIC -> directDeps.directYtm.createPlaylist(clean, description)
            else -> null
        }
        if (created != null) {
            val nextPls = (listOf(created) + _uiState.value.directPlaylists).distinctBy { "${it.provider}:${it.id}" }
            _uiState.value = _uiState.value.copy(
                directPlaylists = nextPls,
                statusMessage = "Created playlist: ${created.title}",
            )
            persistCurrentFeedSnapshot()
        } else {
            _uiState.value = _uiState.value.copy(statusMessage = "Could not create playlist on ${provider.displayName}.")
        }
    }
}

fun FaserfPlaybackController.addTrackToDirectPlaylist(
    provider: MusicSourceProvider,
    playlistId: String,
    track: PlaybackTrack,
) {
    scope.launch {
        val ok = when (provider) {
            MusicSourceProvider.SPOTIFY -> directDeps.directSpotify.addTracksToPlaylist(playlistId, listOf(track.id))
            MusicSourceProvider.YOUTUBE_MUSIC -> directDeps.directYtm.editPlaylistTracks(playlistId, addVideoIds = listOf(track.id))
            else -> false
        }
        _uiState.value = _uiState.value.copy(
            statusMessage = if (ok) "Added '${track.title}' to playlist." else "Failed adding to playlist.",
        )
    }
}

fun FaserfPlaybackController.removeTrackFromDirectPlaylist(
    provider: MusicSourceProvider,
    playlistId: String,
    trackId: String,
    setVideoId: String = "",
) {
    scope.launch {
        val ok = when (provider) {
            MusicSourceProvider.SPOTIFY -> directDeps.directSpotify.removeTracksFromPlaylist(playlistId, listOf(trackId))
            MusicSourceProvider.YOUTUBE_MUSIC -> if (setVideoId.isNotBlank()) {
                directDeps.directYtm.editPlaylistTracks(playlistId, removeSetVideoIds = listOf(trackId to setVideoId))
            } else false
            else -> false
        }
        _uiState.value = _uiState.value.copy(
            statusMessage = if (ok) "Removed track from playlist." else "Failed removing track.",
        )
    }
}

fun FaserfPlaybackController.toggleDirectTrackLike(track: PlaybackTrack) {
    val cur = _uiState.value.likedTrackIds
    val liked = track.id !in cur
    _uiState.value = _uiState.value.copy(
        likedTrackIds = if (liked) cur + track.id else cur - track.id,
        statusMessage = if (liked) "Saved to Liked Songs" else "Removed from Liked Songs",
    )
    if (directDeps.isIncognito()) return
    scope.launch {
        val provider = MusicSourceProvider.fromRaw(track.source)
        val ok = when (provider) {
            MusicSourceProvider.SPOTIFY -> directDeps.directSpotify.setTrackLiked(track.id, liked)
            MusicSourceProvider.YOUTUBE_MUSIC -> directDeps.directYtm.setTrackLiked(track.id, liked)
            else -> false
        }
        if (!ok && directDeps.canUseHubSync()) syncLikeToServer(track, liked)
        persistCurrentFeedSnapshot()
    }
}

fun FaserfPlaybackController.loadDirectUpNextRadio(seedTrack: PlaybackTrack) {
    scope.launch {
        val related = runCatching {
            directDeps.directYtm.fetchUpNextAndRelated(seedTrack.id, limit = 20)
        }.getOrDefault(emptyList())
        if (related.isNotEmpty()) {
            _uiState.value = _uiState.value.copy(
                relatedTracks = related,
                statusMessage = "Loaded ${related.size} Up Next recommendations",
            )
        }
    }
}

private fun FaserfPlaybackController.persistCurrentFeedSnapshot() {
    val ui = _uiState.value
    directDeps.offlineSnapshot.save(
        OfflineFeedSnapshot(
            homeShelves = ui.providerShelves,
            libraryTracks = ui.libraryTracks,
            playlists = ui.directPlaylists,
            likedTrackIds = ui.likedTrackIds,
        ),
    )
}
