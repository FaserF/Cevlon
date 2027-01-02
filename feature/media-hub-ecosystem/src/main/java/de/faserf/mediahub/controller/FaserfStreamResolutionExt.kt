// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.PlaybackParameters
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.cache.TrackCacheKeyPolicy
import de.faserf.mediacore.resolvers.StreamSourceTier
import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.service.FaserfMediaLibraryService
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import org.json.JSONObject

/**
 * Hedged waterfall stream resolution, deterministic cache-keyed Media3 loading,
 * and position-preserving error recovery (1 same-tier refresh before tier blacklist).
 */
internal suspend fun FaserfPlaybackController.resolvePlayableUrl(
    track: PlaybackTrack,
    bitrate: MusicBitratePreset,
    skipTiers: Set<StreamSourceTier> = emptySet(),
): ResolvedPlayback? {
    val enriched = if (track.title.isBlank() || track.artist.isBlank()) innerTubeAudio.normalizeSpotifyTrack(track) else track
    val provider = MusicSourceProvider.fromRaw(enriched.source)
    // Live radio stations must play strictly via their direct HTTPS stream URL and never fall back to Jellyfin/InnerTube.
    if (provider == MusicSourceProvider.RADIO) {
        return resolveOfflineDirectTier(enriched)
    }
    val order = WaterfallStreamResolver.HYBRID_AUDIO_WATERFALL_ORDER.filterNot { it in skipTiers }

    if (StreamSourceTier.OFFLINE_CACHE in order) {
        resolveOfflineDirectTier(enriched)?.let { return it }
    }

    val triedTiers = mutableSetOf<StreamSourceTier>()
    val allowJellyfin = StreamSourceTier.JELLYFIN_DIRECT in order &&
        (provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY || serverMusicRepo.isConfigured)
    val allowInnerTube = StreamSourceTier.INNERTUBE_DIRECT in order
    if (allowJellyfin && allowInnerTube && provider != MusicSourceProvider.JELLYFIN && provider != MusicSourceProvider.EMBY) {
        triedTiers.add(StreamSourceTier.JELLYFIN_DIRECT)
        triedTiers.add(StreamSourceTier.INNERTUBE_DIRECT)
        hedgedJellyfinOrInnerTube(enriched, bitrate)?.let { return it }
    }

    for (tier in order) {
        if (tier == StreamSourceTier.OFFLINE_CACHE || tier in triedTiers) continue
        val hit = when (tier) {
            StreamSourceTier.JELLYFIN_DIRECT -> resolveJellyfinTier(enriched, provider, bitrate)
            StreamSourceTier.MEDIA_HUB_SERVER -> resolveHubTier(enriched, provider, bitrate)
            StreamSourceTier.INNERTUBE_DIRECT -> resolveInnerTubeTier(enriched)
            else -> null
        }
        if (hit != null && hit.url.isNotBlank()) return hit
    }
    return null
}

/** Gives Jellyfin a 600 ms head start before racing InnerTube audio in parallel. */
private suspend fun FaserfPlaybackController.hedgedJellyfinOrInnerTube(
    enriched: PlaybackTrack,
    bitrate: MusicBitratePreset,
): ResolvedPlayback? = coroutineScope {
    val jfDeferred = async { resolveJellyfinTier(enriched, MusicSourceProvider.fromRaw(enriched.source), bitrate) }
    val ytDeferred = async {
        delay(600L)
        resolveInnerTubeTier(enriched)
    }
    val winner = select<ResolvedPlayback?> {
        jfDeferred.onAwait { res ->
            if (res != null && res.url.isNotBlank()) {
                ytDeferred.cancel()
                res
            } else null
        }
        ytDeferred.onAwait { res ->
            if (res != null && res.url.isNotBlank()) {
                jfDeferred.cancel()
                res
            } else null
        }
    }
    if (winner != null) return@coroutineScope winner
    val other = if (jfDeferred.isCompleted) ytDeferred.await() else jfDeferred.await()
    other?.takeIf { it.url.isNotBlank() }
}

private val NON_DIRECT_WEB_HOSTS = listOf(
    "youtube.com/",
    "youtu.be/",
    "open.spotify.com/",
    "spotify.com/",
)

internal fun isDirectPlayableMediaUri(raw: String): Boolean {
    if (raw.isBlank()) return false
    val lower = raw.lowercase()
    if (lower.startsWith("file://") || lower.startsWith("content://")) return true
    if (!lower.startsWith("http://") && !lower.startsWith("https://")) return false
    return NON_DIRECT_WEB_HOSTS.none { lower.contains(it) }
}

private fun resolveOfflineDirectTier(enriched: PlaybackTrack): ResolvedPlayback? {
    val direct = enriched.streamUrl.ifBlank { enriched.uri }
    return if (isDirectPlayableMediaUri(direct)) {
        ResolvedPlayback(direct, tier = StreamSourceTier.OFFLINE_CACHE)
    } else {
        null
    }
}

private suspend fun FaserfPlaybackController.resolveJellyfinTier(
    enriched: PlaybackTrack,
    provider: MusicSourceProvider,
    bitrate: MusicBitratePreset,
): ResolvedPlayback? = when {
    provider == MusicSourceProvider.JELLYFIN || provider == MusicSourceProvider.EMBY ->
        serverMusicRepo.buildStreamUrlResolved(enriched.id, bitrate)?.let { ResolvedPlayback(it, tier = StreamSourceTier.JELLYFIN_DIRECT) }
    serverMusicRepo.isConfigured && enriched.title.isNotBlank() -> {
        val match = serverMusicRepo.searchTracks(enriched.title, limit = 5).firstOrNull { cand ->
            enriched.artist.isBlank() || cand.artist.contains(enriched.artist, ignoreCase = true)
        }
        match?.let { m ->
            serverMusicRepo.buildStreamUrlResolved(m.id, bitrate)?.let { ResolvedPlayback(it, tier = StreamSourceTier.JELLYFIN_DIRECT) }
        }
    }
    else -> null
}

private suspend fun FaserfPlaybackController.resolveHubTier(
    enriched: PlaybackTrack,
    provider: MusicSourceProvider,
    bitrate: MusicBitratePreset,
): ResolvedPlayback? {
    if (!directDeps.canUseHubStreamResolve()) return null
    return try {
        val resolved = multiProviderApi.resolveStreamUrl(
            trackId = enriched.id,
            provider = provider,
            qualityKbps = bitrate.toKbpsOrDefault(),
            title = enriched.title,
            artist = enriched.artist,
            album = enriched.album,
            durationMs = enriched.durationMs,
            trackUri = enriched.uri,
        )
        val url = resolved?.url?.takeIf { it.isNotBlank() }
            ?: resolved?.proxyFallbackUrl?.takeIf { it.isNotBlank() }
            ?: return null
        ResolvedPlayback(url = url, headers = resolved?.headers.orEmpty(), tier = StreamSourceTier.MEDIA_HUB_SERVER, mimeType = resolved?.mimeType.orEmpty())
    } catch (ce: kotlinx.coroutines.CancellationException) {
        throw ce
    } catch (_: Exception) {
        null
    }
}

private suspend fun FaserfPlaybackController.resolveInnerTubeTier(enriched: PlaybackTrack): ResolvedPlayback? =
    innerTubeAudio.resolveAudioStream(
        videoIdOrQuery = enriched.id,
        artist = enriched.artist,
        title = enriched.title,
        targetDurationMs = enriched.durationMs,
    )?.let { yt -> ResolvedPlayback(url = yt.url, headers = yt.headers, tier = StreamSourceTier.INNERTUBE_DIRECT, mimeType = yt.mimeType) }

internal fun FaserfPlaybackController.loadTrackIntoMediaController(
    track: PlaybackTrack,
    resolved: ResolvedPlayback,
    startPositionMs: Long = 0L,
) {
    val mc = mediaController
    if (mc == null) {
        pendingMediaLoad = track to resolved
        return
    }
    sendHeadersCommand(mc, resolved.url, resolved.headers)
    sendVolumeCommand(mc, 1f)
    val extras = Bundle().apply {
        if (resolved.headers.isNotEmpty()) {
            putString(FaserfMediaLibraryService.EXTRA_HEADERS_JSON, JSONObject(resolved.headers).toString())
        }
    }
    val bitrateKbps = _uiState.value.musicBitratePreset.toKbpsOrDefault()
    val cacheKey = TrackCacheKeyPolicy.keyFor(track.source, track.id, bitrateKbps)
    val isLiveRadio = MusicSourceProvider.fromRaw(track.source) == MusicSourceProvider.RADIO
    val item = MediaItem.Builder()
        .setMediaId(track.id)
        .setUri(resolved.url)
        .apply {
            // Only force explicit MIME type for adaptive manifests; let ExoPlayer auto-sniff progressive audio.
            val m = resolved.mimeType.trim()
            if (m.equals("application/x-mpegURL", ignoreCase = true) || m.equals("application/dash+xml", ignoreCase = true)) {
                setMimeType(m)
            }
            // Never cache unbounded live radio streams under a track disk cache key.
            if (!isLiveRadio) setCustomCacheKey(cacheKey)
        }
        .setRequestMetadata(MediaItem.RequestMetadata.Builder().setExtras(extras).build())
        .setMediaMetadata(
            MediaMetadata.Builder()
                .setTitle(track.title)
                .setArtist(track.artist)
                .setAlbumTitle(track.album)
                .setArtworkUri(track.artworkUrl.takeIf { it.isNotBlank() }?.let(Uri::parse))
                .build(),
        ).build()
    if (startPositionMs > 0L) mc.setMediaItem(item, startPositionMs) else mc.setMediaItem(item)
    mc.playbackParameters = PlaybackParameters(_uiState.value.playbackSpeed, _uiState.value.playbackPitch)
    pushDspState()
    mc.prepare()
    mc.play()
}

internal fun isNonRecoverableDeviceAudioError(errorCode: Int): Boolean =
    errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DECODER_INIT_FAILED ||
        errorCode == PlaybackException.ERROR_CODE_DECODER_QUERY_FAILED

internal fun FaserfPlaybackController.handlePlaybackErrorWithRecovery(error: PlaybackException) {
    val curTrack = _uiState.value.track ?: return
    val resumePosMs = (mediaController?.currentPosition?.takeIf { it > 0L } ?: _positionMsFlow.value).coerceAtLeast(0L)
    FaserfLogger.w(FaserfPlaybackController.TAG, "Audio playback error for '${curTrack.title}' at ${resumePosMs}ms: ${error.message}", error)
    if (isNonRecoverableDeviceAudioError(error.errorCode)) {
        directDeps.failureTracker.recordFailure()
        val suggestPwa = directDeps.failureTracker.shouldSuggestEmergencyPwa()
        playbackGuard.resetSkips()
        progressClock.update(resumePosMs, _uiState.value.durationMs, false, _uiState.value.playbackSpeed)
        _uiState.value = _uiState.value.copy(
            isPlaying = false,
            positionMs = resumePosMs,
            suggestEmergencyPwa = suggestPwa,
            statusMessage = "Audio output error (${error.errorCodeName}) — tap Retry",
        )
        drawSignal.invalidate()
        return
    }
    val gen = playbackGuard.currentGeneration()
    scope.launch {
        val bitrate = MusicNetworkBitratePolicy.resolveEffectivePreset(appContext, manualBitrateOverride)
        val allowSameTierRefresh = directDeps.sameTierRetriedForTrackId != curTrack.id
        val skipSet = if (allowSameTierRefresh) {
            directDeps.sameTierRetriedForTrackId = curTrack.id
            emptySet()
        } else {
            failedTiersForCurrentTrack
        }
        val retry = resolvePlayableUrl(curTrack, bitrate, skipTiers = skipSet)
        if (!playbackGuard.isCurrentGeneration(gen)) return@launch
        if (retry != null && retry.url.isNotBlank()) {
            failedTiersForCurrentTrack.add(retry.tier)
            _uiState.value = _uiState.value.copy(statusMessage = "Recovering via ${retry.tier.name}...")
            loadTrackIntoMediaController(curTrack, retry, startPositionMs = resumePosMs)
        } else {
            directDeps.failureTracker.recordFailure()
            val suggestPwa = directDeps.failureTracker.shouldSuggestEmergencyPwa()
            skipUnavailableOrFail(
                trackTitle = curTrack.title,
                fallbackStatus = if (suggestPwa) {
                    "Native playback failed. Tap Emergency Web Player to continue."
                } else {
                    "Playback failed: ${error.errorCodeName}"
                },
                suggestPwa = suggestPwa,
                resumePosMs = resumePosMs,
            )
        }
    }
}
