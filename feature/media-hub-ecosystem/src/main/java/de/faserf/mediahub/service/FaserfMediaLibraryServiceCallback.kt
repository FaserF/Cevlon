// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.SettableFuture
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.toPlaybackTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap

internal data class DspCommandRequest(
    val enabled: Boolean,
    val presetName: String,
    val gainsJson: String,
    val preampDb: Double,
    val dspSceneId: String,
    val autoEqId: String,
    val karaokeMode: String,
    val skipSilence: Boolean,
    val linearGain: Double,
)

internal data class RhythmDspCommandRequest(
    val replayGainLinear: Float,
    val adaptiveDrcEnabled: Boolean,
    val monoFoldEnabled: Boolean,
    val bassBoostDb: Float,
    val hapticsEnabled: Boolean,
    val surroundDownmixEnabled: Boolean,
    val sampleRateCapHz: Int,
)

/**
 * Enhanced Media3 `MediaLibrarySession.Callback` powering Android Auto (`<uses name="media"/>`):
 * - Browse root including Radio & Local Audio folders
 * - Voice/text search via `onSearch` & `onGetSearchResult`
 * - Custom actions: Like, Shuffle, Repeat, Start Radio, Preload Next, Crossfade, and full Custom EQ DSP
 */
@UnstableApi
internal class FaserfLibraryCallback(
    private val controllerProvider: () -> FaserfPlaybackController,
    private val onApplyDsp: (DspCommandRequest) -> Unit,
    private val onApplyRhythmDsp: (RhythmDspCommandRequest) -> Unit = {},
    private val onRegisterHeaders: (url: String, headersJson: String) -> Unit,
    private val onSetVolume: (Float) -> Unit,
    private val onPreloadNext: (item: MediaItem, speed: Float, pitch: Float) -> Unit = { _, _, _ -> },
    private val onStartCrossfade: (
        durationMs: Long,
        styleName: String,
        curveName: String,
        outgoingBpm: Double?,
        outgoingKey: String?,
        incomingBpm: Double?,
        incomingKey: String?,
    ) -> Unit = { _, _, _, _, _, _, _ -> },
) : MediaLibraryService.MediaLibrarySession.Callback {

    private val rootItem = MediaItem.Builder()
        .setMediaId(FaserfMediaLibraryService.ROOT_ID)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle("FaserF Media Hub")
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .build(),
        )
        .build()

    private val rootChildren = ImmutableList.of(
        folder("for_you", "For You"),
        folder("liked_songs", "Liked Songs"),
        folder("server_music", "Jellyfin & Emby"),
        folder("radio", "Live Radio"),
        folder("local_audio", "Local Audio"),
        folder("queue", "Up Next Queue"),
        folder("offline_downloads", "Offline Downloads"),
    )

    private fun aggregateAllTracks(ctrl: FaserfPlaybackController): List<PlaybackTrack> {
        val ui = ctrl.uiState.value
        val radioTracks = ui.radioStations.map { st ->
            PlaybackTrack(
                id = "radio:${st.stationUuid}",
                uri = st.streamUrl,
                title = st.name,
                artist = st.country.ifBlank { "Live Radio" },
                album = "Radio",
                artworkUrl = st.favicon,
                source = "radio",
            )
        }
        val localTracks = ui.localTracks.map { loc ->
            PlaybackTrack(
                id = loc.id,
                uri = loc.uri,
                title = loc.title,
                artist = loc.artist,
                album = "Local Audio",
                durationMs = loc.durationMs,
                source = "local",
            )
        }
        return (ui.queue + ui.libraryTracks + ui.serverMusic.tracks + ui.searchResults +
            ui.homeShelves.flatMap { it.items } + radioTracks + localTracks)
            .distinctBy { it.id }
    }

    override fun onConnect(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
    ): MediaSession.ConnectionResult = MediaSession.ConnectionResult.AcceptedResultBuilder(session)
        .setAvailableSessionCommands(
            MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(SessionCommand(FaserfMediaLibraryService.CMD_SET_DSP, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_SET_RHYTHM_DSP, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_SET_HEADERS, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_SET_VOLUME, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_PRELOAD_NEXT, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_START_CROSSFADE, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_TOGGLE_LIKE, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_TOGGLE_SHUFFLE, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_CYCLE_REPEAT, Bundle.EMPTY))
                .add(SessionCommand(FaserfMediaLibraryService.CMD_START_RADIO, Bundle.EMPTY))
                .build(),
        )
        .build()

    override fun onCustomCommand(
        session: MediaSession,
        controller: MediaSession.ControllerInfo,
        customCommand: SessionCommand,
        args: Bundle,
    ): ListenableFuture<SessionResult> {
        val ctrl = controllerProvider()
        when (customCommand.customAction) {
            FaserfMediaLibraryService.CMD_SET_DSP -> onApplyDsp(
                DspCommandRequest(
                    enabled = args.getBoolean(FaserfMediaLibraryService.EXTRA_DSP_ENABLED, false),
                    presetName = args.getString(FaserfMediaLibraryService.EXTRA_EQ_PRESET).orEmpty(),
                    gainsJson = args.getString(FaserfMediaLibraryService.EXTRA_EQ_GAINS_JSON).orEmpty(),
                    preampDb = args.getDouble(FaserfMediaLibraryService.EXTRA_EQ_PREAMP_DB, 0.0),
                    dspSceneId = args.getString(FaserfMediaLibraryService.EXTRA_DSP_SCENE_ID).orEmpty(),
                    autoEqId = args.getString(FaserfMediaLibraryService.EXTRA_AUTO_EQ_ID).orEmpty(),
                    karaokeMode = args.getString(FaserfMediaLibraryService.EXTRA_KARAOKE_MODE).orEmpty(),
                    skipSilence = args.getBoolean(FaserfMediaLibraryService.EXTRA_SKIP_SILENCE, false),
                    linearGain = args.getDouble(FaserfMediaLibraryService.EXTRA_LINEAR_GAIN, 1.0),
                ),
            )
            FaserfMediaLibraryService.CMD_SET_RHYTHM_DSP -> onApplyRhythmDsp(
                RhythmDspCommandRequest(
                    replayGainLinear = args.getFloat(FaserfMediaLibraryService.EXTRA_REPLAY_GAIN_LINEAR, 1.0f),
                    adaptiveDrcEnabled = args.getBoolean(FaserfMediaLibraryService.EXTRA_ADAPTIVE_DRC, false),
                    monoFoldEnabled = args.getBoolean(FaserfMediaLibraryService.EXTRA_MONO_FOLD, false),
                    bassBoostDb = args.getFloat(FaserfMediaLibraryService.EXTRA_BASS_BOOST_DB, 0.0f),
                    hapticsEnabled = args.getBoolean(FaserfMediaLibraryService.EXTRA_HAPTICS_ENABLED, false),
                    surroundDownmixEnabled = args.getBoolean(FaserfMediaLibraryService.EXTRA_SURROUND_DOWNMIX, true),
                    sampleRateCapHz = args.getInt(FaserfMediaLibraryService.EXTRA_SAMPLE_RATE_CAP_HZ, 0),
                ),
            )
            FaserfMediaLibraryService.CMD_SET_HEADERS -> {
                val url = args.getString(FaserfMediaLibraryService.EXTRA_URL).orEmpty()
                val json = args.getString(FaserfMediaLibraryService.EXTRA_HEADERS_JSON).orEmpty()
                if (url.isNotBlank() && json.isNotBlank()) onRegisterHeaders(url, json)
            }
            FaserfMediaLibraryService.CMD_SET_VOLUME -> onSetVolume(args.getFloat(FaserfMediaLibraryService.EXTRA_VOLUME, 1f))
            FaserfMediaLibraryService.CMD_PRELOAD_NEXT -> {
                val url = args.getString(FaserfMediaLibraryService.EXTRA_URL).orEmpty()
                if (url.isNotBlank()) {
                    val cacheKey = args.getString(FaserfMediaLibraryService.EXTRA_CACHE_KEY).orEmpty()
                    val item = MediaItem.Builder()
                        .setMediaId(args.getString(FaserfMediaLibraryService.EXTRA_TRACK_ID).orEmpty())
                        .setUri(url)
                        .apply { if (cacheKey.isNotBlank()) setCustomCacheKey(cacheKey) }
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(args.getString(FaserfMediaLibraryService.EXTRA_TITLE).orEmpty())
                                .setArtist(args.getString(FaserfMediaLibraryService.EXTRA_ARTIST).orEmpty())
                                .setArtworkUri(args.getString(FaserfMediaLibraryService.EXTRA_ARTWORK_URL)?.takeIf { it.isNotBlank() }?.let(Uri::parse))
                                .build(),
                        )
                        .build()
                    onPreloadNext(
                        item,
                        args.getFloat(FaserfMediaLibraryService.EXTRA_SPEED, 1f),
                        args.getFloat(FaserfMediaLibraryService.EXTRA_PITCH, 1f),
                    )
                }
            }
            FaserfMediaLibraryService.CMD_START_CROSSFADE -> onStartCrossfade(
                args.getLong(FaserfMediaLibraryService.EXTRA_CROSSFADE_MS, 4_000L),
                args.getString(FaserfMediaLibraryService.EXTRA_TRANSITION_STYLE).orEmpty(),
                args.getString(FaserfMediaLibraryService.EXTRA_CROSSFADE_CURVE).orEmpty().ifBlank { "EQUAL_POWER" },
                args.getDouble(FaserfMediaLibraryService.EXTRA_OUTGOING_BPM, -1.0).takeIf { it > 0.0 },
                args.getString(FaserfMediaLibraryService.EXTRA_OUTGOING_KEY)?.takeIf { it.isNotBlank() },
                args.getDouble(FaserfMediaLibraryService.EXTRA_INCOMING_BPM, -1.0).takeIf { it > 0.0 },
                args.getString(FaserfMediaLibraryService.EXTRA_INCOMING_KEY)?.takeIf { it.isNotBlank() },
            )
            FaserfMediaLibraryService.CMD_TOGGLE_LIKE -> ctrl.toggleLikeTrack()
            FaserfMediaLibraryService.CMD_TOGGLE_SHUFFLE -> ctrl.toggleShuffle()
            FaserfMediaLibraryService.CMD_CYCLE_REPEAT -> ctrl.cycleRepeatMode()
            FaserfMediaLibraryService.CMD_START_RADIO -> {
                val first = ctrl.uiState.value.radioStations.firstOrNull()
                if (first != null) {
                    val tr = PlaybackTrack("radio:${first.stationUuid}", first.streamUrl, first.name, first.country.ifBlank { "Live Radio" }, "Radio", first.favicon, 0L, "radio")
                    ctrl.playTrack(tr, listOf(tr))
                } else {
                    ctrl.refreshRadioTop()
                }
            }
            else -> return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
        }
        return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
    }

    override fun onGetLibraryRoot(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<MediaItem>> =
        Futures.immediateFuture(LibraryResult.ofItem(rootItem, params))

    override fun onGetChildren(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        parentId: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        if (parentId == FaserfMediaLibraryService.ROOT_ID) {
            return Futures.immediateFuture(LibraryResult.ofItemList(rootChildren, params))
        }
        val ctrl = controllerProvider()
        val ui = ctrl.uiState.value
        val tracks: List<PlaybackTrack> = when (parentId) {
            "for_you" -> ui.homeShelves.flatMap { it.items }.ifEmpty { ui.queue }
            "liked_songs" -> aggregateAllTracks(ctrl).filter { it.id in ui.likedTrackIds }
            "server_music" -> ui.serverMusic.tracks
            "radio" -> ui.radioStations.map { st ->
                PlaybackTrack("radio:${st.stationUuid}", st.streamUrl, st.name, st.country.ifBlank { "Live Radio" }, "Radio", st.favicon, 0L, "radio")
            }
            "local_audio" -> ui.localTracks.map { loc ->
                PlaybackTrack(loc.id, loc.uri, loc.title, loc.artist, "Local Audio", "", loc.durationMs, "local")
            }
            "queue" -> ui.queue
            "offline_downloads" -> aggregateAllTracks(ctrl).filter {
                it.uri.startsWith("file://") || it.uri.startsWith("content://")
            }
            else -> emptyList()
        }
        val safePageSize = pageSize.coerceIn(1, 100)
        val fromIdx = (page * safePageSize).coerceAtLeast(0)
        val pageSlice = if (fromIdx < tracks.size) tracks.subList(fromIdx, (fromIdx + safePageSize).coerceAtMost(tracks.size)) else emptyList()
        return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(pageSlice.map { toMediaItem(ctrl, it) }), params))
    }

    private val remoteSearchCache = ConcurrentHashMap<String, List<PlaybackTrack>>()

    override fun onSearch(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<Void>> {
        val ctrl = controllerProvider()
        val key = query.trim().lowercase()
        val localCount = filterTracksByQuery(ctrl, query).size
        session.notifySearchResultChanged(browser, query, localCount, params)
        if (key.isNotEmpty()) {
            ctrl.scope.launch {
                val trimmed = query.trim()
                val directSp = if (ctrl.directDeps.credentialVault.readSpotify()?.hasSession == true) {
                    runCatching { ctrl.directDeps.directSpotify.search(trimmed, 15) }.getOrDefault(emptyList())
                } else emptyList()
                val directYt = runCatching { ctrl.directDeps.directYtm.search(trimmed, 15) }.getOrDefault(emptyList())
                val innerTube = if (directSp.isEmpty() && directYt.isEmpty()) {
                    runCatching { ctrl.innerTubeAudio.searchSongs(trimmed, 15) }.getOrDefault(emptyList())
                } else emptyList()
                val hubRemote = if (ctrl.directDeps.canUseHubSync()) {
                    runCatching {
                        ctrl.multiProviderApi.searchFiltered(
                            query = trimmed,
                            limit = 20,
                            source = ctrl.uiState.value.activeProviderFilter.apiProvider,
                        ).items.map { it.toPlaybackTrack() }
                    }.getOrDefault(emptyList())
                } else emptyList()
                val remote = (directSp + directYt + innerTube + hubRemote).distinctBy { it.id }
                if (remote.isNotEmpty()) {
                    remoteSearchCache[key] = remote
                    val merged = (remote + filterTracksByQuery(ctrl, query)).distinctBy { it.id }
                    session.notifySearchResultChanged(browser, query, merged.size, params)
                }
            }
        }
        return Futures.immediateFuture(LibraryResult.ofVoid(params))
    }

    override fun onGetSearchResult(
        session: MediaLibraryService.MediaLibrarySession,
        browser: MediaSession.ControllerInfo,
        query: String,
        page: Int,
        pageSize: Int,
        params: MediaLibraryService.LibraryParams?,
    ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> {
        val ctrl = controllerProvider()
        val key = query.trim().lowercase()
        val remote = remoteSearchCache[key].orEmpty()
        val matches = (remote + filterTracksByQuery(ctrl, query)).distinctBy { it.id }
        val safePageSize = pageSize.coerceIn(1, 100)
        val fromIdx = (page * safePageSize).coerceAtLeast(0)
        val slice = if (fromIdx < matches.size) matches.subList(fromIdx, (fromIdx + safePageSize).coerceAtMost(matches.size)) else emptyList()
        return Futures.immediateFuture(LibraryResult.ofItemList(ImmutableList.copyOf(slice.map { toMediaItem(ctrl, it) }), params))
    }

    private fun filterTracksByQuery(ctrl: FaserfPlaybackController, query: String): List<PlaybackTrack> {
        val needle = query.trim().lowercase()
        if (needle.isEmpty()) return emptyList()
        return aggregateAllTracks(ctrl).filter {
            it.title.lowercase().contains(needle) || it.artist.lowercase().contains(needle) || it.album.lowercase().contains(needle)
        }
    }

    private val resolveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun release() {
        resolveScope.cancel()
    }

    override fun onAddMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
    ): ListenableFuture<MutableList<MediaItem>> {
        val ctrl = controllerProvider()
        val snapshot = mediaItems.toList()
        val future = SettableFuture.create<MutableList<MediaItem>>()
        resolveScope.launch {
            runCatching { snapshot.map { resolveIncomingItem(ctrl, it) }.toMutableList() }
                .onSuccess { future.set(it) }
                .onFailure { future.setException(it) }
        }
        return future
    }

    override fun onSetMediaItems(
        mediaSession: MediaSession,
        controller: MediaSession.ControllerInfo,
        mediaItems: MutableList<MediaItem>,
        startIndex: Int,
        startPositionMs: Long,
    ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val ctrl = controllerProvider()
        val snapshot = mediaItems.toList()
        val future = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        resolveScope.launch {
            runCatching {
                val resolved = snapshot.map { resolveIncomingItem(ctrl, it) }
                val safeIndex = if (resolved.isEmpty()) 0 else startIndex.coerceIn(0, resolved.lastIndex)
                MediaSession.MediaItemsWithStartPosition(resolved, safeIndex, startPositionMs.coerceAtLeast(0L))
            }.onSuccess { future.set(it) }
                .onFailure { future.setException(it) }
        }
        return future
    }

    private suspend fun resolveIncomingItem(ctrl: FaserfPlaybackController, item: MediaItem): MediaItem {
        val existingUri = item.localConfiguration?.uri
        val hdrJson = item.requestMetadata.extras?.getString(FaserfMediaLibraryService.EXTRA_HEADERS_JSON)
        if (existingUri != null && existingUri.toString().isNotBlank()) {
            if (!hdrJson.isNullOrBlank()) onRegisterHeaders(existingUri.toString(), hdrJson)
            return item
        }
        val id = item.mediaId.trim()
        if (id.isBlank()) return item
        aggregateAllTracks(ctrl).firstOrNull { it.id == id }?.let { return toMediaItem(ctrl, it) }
        val fallbackStream = runCatching {
            ctrl.multiProviderApi.resolveStreamUrl(trackId = id, provider = MusicSourceProvider.ALL)
        }.onFailure { FaserfLogger.w(TAG, "Failed resolving mediaId=$id", it) }.getOrNull()
        val fallbackUrl = fallbackStream?.url?.takeIf { it.isNotBlank() } ?: ctrl.api.audioStreamUrl(id)
        if (!fallbackStream?.headers.isNullOrEmpty()) {
            onRegisterHeaders(fallbackUrl, org.json.JSONObject(fallbackStream!!.headers).toString())
        }
        return item.buildUpon().setUri(fallbackUrl).build()
    }

    private fun toMediaItem(ctrl: FaserfPlaybackController, track: PlaybackTrack): MediaItem {
        val provider = MusicSourceProvider.fromRaw(track.source)
        val uri = when {
            track.uri.startsWith("file://") || track.uri.startsWith("content://") -> track.uri
            track.uri.startsWith("http://") || track.uri.startsWith("https://") -> track.uri
            provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY -> {
                val effectiveBitrate = de.faserf.mediahub.controller.MusicNetworkBitratePolicy.resolveEffectivePreset(ctrl.appContext, ctrl.manualBitrateOverride)
                ctrl.serverMusicRepo.buildStreamUrl(track.id, effectiveBitrate) ?: ctrl.api.audioStreamUrl(track.id)
            }
            else -> ctrl.api.audioStreamUrl(track.id)
        }
        val artworkUri = resolveLocalArtworkUri(ctrl, track)
            ?: track.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse)
        val cacheKey = de.faserf.mediacore.cache.TrackCacheKeyPolicy.keyFor(track.source, track.id, 0)
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(uri)
            .setCustomCacheKey(cacheKey)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setAlbumTitle(track.album)
                    .setArtworkUri(artworkUri)
                    .setIsBrowsable(false)
                    .setIsPlayable(true)
                    .build(),
            )
            .build()
    }

    private fun resolveLocalArtworkUri(ctrl: FaserfPlaybackController, track: PlaybackTrack): Uri? {
        val safeKey = track.id.replace(Regex("[^a-zA-Z0-9._-]"), "")
        if (safeKey.isBlank()) return null
        val cachedFile = java.io.File(ctrl.appContext.cacheDir, "faserf_artwork/$safeKey")
        return if (cachedFile.isFile) {
            Uri.parse("content://${ctrl.appContext.packageName}.artwork/$safeKey")
        } else null
    }

    private fun folder(id: String, title: String): MediaItem = MediaItem.Builder()
        .setMediaId(id)
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(title)
                .setIsBrowsable(true)
                .setIsPlayable(false)
                .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                .build(),
        )
        .build()

    private companion object {
        const val TAG = "FaserfLibraryCallback"
    }
}
