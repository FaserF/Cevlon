// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import de.faserf.common.FaserfLogger
import de.faserf.mediacore.providers.DirectPlaylistSummary
import de.faserf.mediacore.providers.OfflineFeedSnapshot
import de.faserf.mediacore.sync.MediaHubShelf
import de.faserf.mediacore.sync.MediaHubTrack
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.accounts.HubAccountsClient
import de.faserf.mediahub.accounts.syncWithLocalVault
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Multi-provider catalog, offline-first snapshot, lyrics, SponsorBlock, extensions,
 * Together, and handoff actions kept separate from [FaserfPlaybackController].
 */
fun FaserfPlaybackController.refreshHomeAndLibrary() {
    val curState = _uiState.value
    if (curState.homeShelves.isEmpty() && curState.libraryTracks.isEmpty()) {
        directDeps.offlineSnapshot.load()?.let { snap ->
            _uiState.value = _uiState.value.copy(
                providerShelves = snap.homeShelves,
                homeShelves = snap.homeShelves.toMediaShelves(),
                libraryTracks = snap.libraryTracks,
                directPlaylists = snap.playlists,
                likedTrackIds = if (snap.likedTrackIds.isNotEmpty()) curState.likedTrackIds + snap.likedTrackIds else curState.likedTrackIds,
            )
        }
    }
    _uiState.value = _uiState.value.copy(isLoadingCatalog = true, catalogError = "")
    scope.launch {
        val useHub = directDeps.canUseHubSync()
        if (useHub) {
            runCatching {
                HubAccountsClient(configStore).syncWithLocalVault(
                    vault = directDeps.credentialVault,
                    deviceId = if (de.faserf.common.DeviceModeHelper.isTvHardware(appContext)) "android_tv" else "android_phone",
                )
            }.onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Vault sync skipped", it) }
        }
        val hasSpotify = directDeps.credentialVault.readSpotify()?.hasSession == true
        val hasYouTube = directDeps.credentialVault.readYouTube()?.hasSession == true

        val (directShelves, directLib, directPls, hubShelves, hubLegacyShelves, hubLib) = coroutineScope {
            val spShelvesJob = async {
                if (!hasSpotify) emptyList() else runCatching { directDeps.directSpotify.fetchHomeShelves() }
                    .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Direct Spotify shelves failed", it) }
                    .getOrDefault(emptyList())
            }
            val spLikedJob = async {
                if (!hasSpotify) emptyList() else runCatching { directDeps.directSpotify.fetchLikedTracks(2000) }
                    .getOrDefault(emptyList())
            }
            val spPlsJob = async {
                if (!hasSpotify) emptyList() else runCatching { directDeps.directSpotify.fetchUserPlaylists(200) }
                    .getOrDefault(emptyList())
            }
            val ytmShelvesJob = async {
                runCatching { directDeps.directYtm.fetchHomeShelves() }
                    .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Direct YTM shelves failed", it) }
                    .getOrDefault(emptyList())
            }
            val ytmLibJob = async {
                if (!hasYouTube) emptyList() else runCatching { directDeps.directYtm.fetchLibraryTracks() }
                    .getOrDefault(emptyList())
            }
            val ytmPlsJob = async {
                if (!hasYouTube) emptyList() else runCatching { directDeps.directYtm.fetchUserPlaylists() }
                    .getOrDefault(emptyList())
            }
            val hubHomeJob = async { if (useHub) api.home() else null }
            val hubLibJob = async { if (useHub) api.library() else null }
            val hubMultiJob = async {
                if (!useHub) emptyList() else runCatching { multiProviderApi.fetchHomeShelves() }
                    .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Multi-provider shelves failed", it) }
                    .getOrDefault(emptyList())
            }

            val mergedDirectShelves = (spShelvesJob.await() + ytmShelvesJob.await()).distinctBy { "${it.id}:${it.title}" }
            val mergedDirectLib = (spLikedJob.await() + ytmLibJob.await()).distinctBy { "${it.source}:${it.id}" }
            val mergedDirectPls = (spPlsJob.await() + ytmPlsJob.await()).distinctBy { "${it.provider}:${it.id}" }
            val hHome = hubHomeJob.await()
            val hLib = hubLibJob.await()
            CatalogFetchResult(
                directShelves = mergedDirectShelves,
                directLib = mergedDirectLib,
                directPls = mergedDirectPls,
                hubShelves = hubMultiJob.await(),
                hubLegacyShelves = if (hHome?.ok == true) MediaHubCatalogParser.parseHomeShelves(hHome.body) else emptyList(),
                hubLib = if (hLib?.ok == true) MediaHubCatalogParser.parseLibraryTracks(hLib.body) else emptyList(),
            )
        }

        val combinedProviderShelves = (directShelves + hubShelves).distinctBy { "${it.id}:${it.title}" }
        val combinedHomeShelves = (combinedProviderShelves.toMediaShelves() + hubLegacyShelves)
            .filter { it.items.isNotEmpty() }
            .distinctBy { it.title }
        val combinedLib = (directLib + hubLib).distinctBy { "${it.source}:${it.id}" }
        val gotFreshData = combinedHomeShelves.isNotEmpty() || combinedLib.isNotEmpty() || directPls.isNotEmpty()
        val suggestPwa = if (gotFreshData) {
            directDeps.failureTracker.recordSuccess()
            false
        } else if (!serverMusicRepo.isConfigured) {
            directDeps.failureTracker.recordFailure()
            directDeps.failureTracker.shouldSuggestEmergencyPwa()
        } else {
            directDeps.failureTracker.shouldSuggestEmergencyPwa()
        }

        val nextLiked = _uiState.value.likedTrackIds + directLib.map { it.id }
        val finalProviderShelves = if (gotFreshData) combinedProviderShelves else _uiState.value.providerShelves
        val finalHomeShelves = if (gotFreshData) combinedHomeShelves else _uiState.value.homeShelves
        val finalLib = if (gotFreshData) combinedLib else _uiState.value.libraryTracks
        val finalPls = if (directPls.isNotEmpty()) directPls else _uiState.value.directPlaylists

        if (gotFreshData) {
            directDeps.offlineSnapshot.save(
                OfflineFeedSnapshot(
                    homeShelves = finalProviderShelves,
                    libraryTracks = finalLib,
                    playlists = finalPls,
                    likedTrackIds = nextLiked,
                ),
            )
        }

        val err = if (!gotFreshData && finalHomeShelves.isEmpty() && !serverMusicRepo.isConfigured) {
            "No music sources returned items. Check Accounts or open Emergency Web Player."
        } else ""

        _uiState.value = _uiState.value.copy(
            homeShelves = finalHomeShelves,
            providerShelves = finalProviderShelves,
            libraryTracks = finalLib,
            directPlaylists = finalPls,
            likedTrackIds = nextLiked,
            isLoadingCatalog = false,
            catalogError = err,
            suggestEmergencyPwa = suggestPwa,
        )
        if (serverMusicRepo.isConfigured) refreshServerMusic()
    }
}

private data class CatalogFetchResult(
    val directShelves: List<MediaHubShelf>,
    val directLib: List<PlaybackTrack>,
    val directPls: List<DirectPlaylistSummary>,
    val hubShelves: List<MediaHubShelf>,
    val hubLegacyShelves: List<MediaShelf>,
    val hubLib: List<PlaybackTrack>,
)

private fun List<MediaHubShelf>.toMediaShelves(): List<MediaShelf> = map { shelf ->
    MediaShelf(id = shelf.id, title = shelf.title, items = shelf.items.map { it.toPlaybackTrack() })
}

fun FaserfPlaybackController.refreshServerMusic() {
    scope.launch {
        val snapshot = serverMusicRepo.loadOverview()
        _uiState.value = _uiState.value.copy(serverMusic = snapshot)
    }
}

fun FaserfPlaybackController.playServerInstantMix(seedItemId: String, label: String = "Instant Mix") {
    scope.launch {
        val mix = serverMusicRepo.getInstantMix(seedItemId)
        val first = mix.firstOrNull()
        if (first != null) {
            playTrack(first, mix)
            _uiState.value = _uiState.value.copy(statusMessage = "$label (${mix.size} tracks)")
        } else {
            _uiState.value = _uiState.value.copy(statusMessage = "No tracks returned for $label.")
        }
    }
}

fun FaserfPlaybackController.playServerAlbum(albumId: String) {
    scope.launch {
        val tracks = serverMusicRepo.getAlbumTracks(albumId)
        tracks.firstOrNull()?.let { playTrack(it, tracks) }
    }
}

fun FaserfPlaybackController.playServerArtist(artistId: String) {
    scope.launch {
        val tracks = serverMusicRepo.getArtistTracks(artistId)
        tracks.firstOrNull()?.let { playTrack(it, tracks) }
    }
}

fun FaserfPlaybackController.searchCatalog(
    query: String,
    providerFilter: MusicProviderFilter = _uiState.value.activeProviderFilter,
) {
    if (query.isBlank()) {
        _uiState.value = _uiState.value.copy(searchResults = emptyList())
        return
    }
    scope.launch {
        _uiState.value = _uiState.value.copy(isLoadingCatalog = true, catalogError = "")
        val needle = query.trim().lowercase()
        val hasSpotify = directDeps.credentialVault.readSpotify()?.hasSession == true
        val useHub = directDeps.canUseHubSync()

        val merged = coroutineScope {
            val spJob = async {
                if (!hasSpotify || (providerFilter != MusicProviderFilter.ALL && providerFilter != MusicProviderFilter.SPOTIFY)) {
                    emptyList()
                } else {
                    runCatching { directDeps.directSpotify.search(query, 25) }.getOrDefault(emptyList())
                }
            }
            val ytmJob = async {
                if (providerFilter != MusicProviderFilter.ALL && providerFilter != MusicProviderFilter.YOUTUBE_MUSIC) {
                    emptyList()
                } else {
                    runCatching { directDeps.directYtm.search(query, 25) }.getOrDefault(emptyList())
                }
            }
            val hubJob = async {
                if (!useHub) emptyList() else runCatching {
                    val multi = multiProviderApi.searchFiltered(query = query, limit = 30, source = providerFilter.apiProvider)
                    if (multi.items.isNotEmpty()) multi.items.map { it.toPlaybackTrack() }
                    else api.search(query).takeIf { it.ok }?.let { MediaHubCatalogParser.parseSearchTracks(it.body) }.orEmpty()
                }.getOrDefault(emptyList())
            }
            val localMatches = if (providerFilter == MusicProviderFilter.ALL || providerFilter == MusicProviderFilter.JELLYFIN_EMBY) {
                (_uiState.value.serverMusic.tracks + _uiState.value.libraryTracks).filter {
                    it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle) || it.album.lowercase().contains(needle)
                }
            } else emptyList()

            (spJob.await() + ytmJob.await() + hubJob.await() + localMatches).distinctBy { "${it.source}:${it.id}" }
        }

        val errMsg = if (merged.isEmpty() && providerFilter == MusicProviderFilter.SOUNDCLOUD && !useHub) {
            "SoundCloud search requires a connected Media Hub. Switch to All or YouTube Music."
        } else ""
        _uiState.value = _uiState.value.copy(searchResults = merged, isLoadingCatalog = false, catalogError = errMsg)
    }
}

internal suspend fun FaserfPlaybackController.fetchLyricsLinesOnly(track: PlaybackTrack): List<de.faserf.designsystem.lyrics.LyricLine> {
    playbackGuard.getCachedLyrics(track.artist, track.title).takeIf { it.isNotEmpty() }?.let { return it }
    val provider = MusicSourceProvider.fromRaw(track.source)
    var lines = when {
        provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY ->
            serverMusicRepo.fetchLyrics(track.id)
        directDeps.canUseHubSync() ->
            MusicQueueOperations.toDesignSystemLyrics(
                multiProviderApi.fetchLyrics(track.title, track.artist, track.durationMs, track.id),
            )
        else -> emptyList()
    }
    if (lines.isEmpty() && directDeps.allowExternalLyrics() && track.title.isNotBlank()) {
        val multi = directDeps.multiSourceLyrics.fetchLyrics(track.title, track.artist, track.album, track.durationMs)
        if (multi != null && multi.lines.isNotEmpty()) {
            lines = multi.lines.map { l ->
                de.faserf.designsystem.lyrics.LyricLine(startMs = l.startMs, endMs = l.endMs, text = l.text, words = emptyList())
            }
        }
    }
    playbackGuard.putCachedLyrics(track.artist, track.title, lines)
    return lines
}

internal suspend fun FaserfPlaybackController.prefetchLyricsForTrack(track: PlaybackTrack) {
    if (track.title.isBlank()) return
    runCatching { fetchLyricsLinesOnly(track) }
}

internal suspend fun FaserfPlaybackController.loadLyricsForTrack(track: PlaybackTrack) {
    val lines = fetchLyricsLinesOnly(track)
    if (_uiState.value.track?.id == track.id && lines.isNotEmpty()) {
        _uiState.value = _uiState.value.copy(lyrics = lines)
        val lrcText = lines.joinToString("\n") { ln ->
            val totalSec = (ln.startMs.coerceAtLeast(0L) / 1000L)
            "[%02d:%02d.%02d]%s".format(totalSec / 60L, totalSec % 60L, (ln.startMs.coerceAtLeast(0L) % 1000L) / 10L, ln.text)
        }
        parseAndStoreWordByWordLyrics(lrcText)
    }
}

suspend fun FaserfPlaybackController.fetchSearchSuggestions(query: String): List<String> {
    val q = query.trim()
    if (q.length < 2) return _uiState.value.recentSearches.take(6)
    val remote = runCatching { directDeps.directYtm.fetchSearchSuggestions(q) }.getOrDefault(emptyList())
    if (remote.isNotEmpty()) return remote.take(8)
    val localMatches = (
        _uiState.value.recentSearches +
            _uiState.value.libraryTracks.map { "${it.title} ${it.artist}".trim() }
        )
        .filter { it.contains(q, ignoreCase = true) }
        .distinct()
    return localMatches.take(8)
}

fun FaserfPlaybackController.dismissEmergencyPwaSuggestion() {
    directDeps.failureTracker.recordSuccess()
    _uiState.value = _uiState.value.copy(suggestEmergencyPwa = false)
}

internal suspend fun FaserfPlaybackController.loadSponsorSegmentsForTrack(track: PlaybackTrack) {
    if (!directDeps.allowSponsorBlock()) return
    val provider = MusicSourceProvider.fromRaw(track.source)
    if (provider != MusicSourceProvider.YOUTUBE_MUSIC) return
    val videoId = track.id.trim().takeIf { it.matches(Regex("^[A-Za-z0-9_-]{11}$")) } ?: return
    val segs = multiProviderApi.fetchSponsorSegments(videoId).map { it.toCoreSegment() }
    if (_uiState.value.track?.id == track.id && segs.isNotEmpty()) {
        _uiState.value = _uiState.value.copy(sponsorSegments = segs)
    }
}

fun FaserfPlaybackController.refreshExtensions() {
    scope.launch {
        val res = api.extensions()
        if (res.ok) _uiState.value = _uiState.value.copy(extensions = MediaHubCatalogParser.parseExtensions(res.body), catalogError = "")
        else _uiState.value = _uiState.value.copy(catalogError = "Plugins require Media Hub admin token (HTTP ${res.code}).")
    }
}

fun FaserfPlaybackController.toggleExtension(extId: String, enabled: Boolean) {
    scope.launch {
        val res = api.toggleExtension(extId, enabled)
        if (res.ok) refreshExtensions()
        else _uiState.value = _uiState.value.copy(statusMessage = "Plugin toggle failed (HTTP ${res.code}).")
    }
}

fun FaserfPlaybackController.updateAllExtensions() {
    scope.launch {
        val res = api.updateAllExtensions()
        _uiState.value = _uiState.value.copy(statusMessage = if (res.ok) "All plugins updated." else "Plugin update failed.")
        if (res.ok) refreshExtensions()
    }
}

fun FaserfPlaybackController.refreshTogetherRooms() {
    scope.launch {
        val res = api.togetherRooms()
        if (res.ok) _uiState.value = _uiState.value.copy(togetherRooms = MediaHubCatalogParser.parseTogetherRooms(res.body))
    }
}

fun FaserfPlaybackController.createTogetherRoom(name: String) {
    scope.launch {
        val res = api.createTogetherRoom(name.ifBlank { "Living Room" })
        if (res.ok) {
            val code = runCatching {
                val root = JSONObject(res.body)
                root.optString("code").ifBlank { root.optJSONObject("room")?.optString("room_id").orEmpty() }
            }.onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed to parse room code", it) }
                .getOrNull().orEmpty()
            _uiState.value = _uiState.value.copy(togetherRoomCode = code, statusMessage = "Room created: $code")
            if (code.isNotBlank()) togetherClient.connect(code)
            refreshTogetherRooms()
        }
    }
}

fun FaserfPlaybackController.joinTogetherRoom(roomId: String) {
    val cleanId = roomId.trim().uppercase()
    if (cleanId.isBlank()) return
    scope.launch {
        val res = api.joinTogetherRoom(cleanId)
        if (res.ok) {
            _uiState.value = _uiState.value.copy(togetherRoomCode = cleanId, statusMessage = "Joined room $cleanId")
            togetherClient.connect(cleanId)
        } else {
            _uiState.value = _uiState.value.copy(statusMessage = "Room $cleanId not found (HTTP ${res.code}).")
        }
    }
}

fun FaserfPlaybackController.leaveTogetherRoom() {
    togetherClient.disconnect()
    _uiState.value = _uiState.value.copy(togetherRoomCode = "", togetherConnected = false, statusMessage = "Left Together room.")
}

fun FaserfPlaybackController.refreshCastDevices() {
    scope.launch {
        val res = api.castDevices()
        if (res.ok) _uiState.value = _uiState.value.copy(castDevices = MediaHubCatalogParser.parseCastDevices(res.body))
    }
}

fun FaserfPlaybackController.castToDevice(deviceId: String) {
    val trackId = _uiState.value.track?.id ?: return
    scope.launch {
        val res = api.castPlay(JSONObject().put("device_id", deviceId).put("track_id", trackId))
        if (res.ok) setOutputMode(PlaybackOutputMode.SERVER_REMOTE)
    }
}

fun FaserfPlaybackController.sendHandoff(targetDevice: String, onResult: ((Boolean) -> Unit)? = null) {
    sendUniversalHandoff(targetDevice = targetDevice, onResult = onResult)
}

fun FaserfPlaybackController.flushOutboxAsync() {
    if (directDeps.isIncognito() || !directDeps.canUseHubSync() || outbox.size() == 0) return
    scope.launch {
        val res = api.syncOutbox(outbox.toBatchRequestJson())
        if (res.ok) {
            val ids = runCatching { JSONObject(res.body).optJSONArray("applied") }
                .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed to parse outbox ack", it) }
                .getOrNull()
                ?.let { arr -> (0 until arr.length()).mapNotNull { arr.optString(it).ifBlank { null } } }.orEmpty()
            if (ids.isNotEmpty()) outbox.acknowledge(ids)
        }
    }
}
