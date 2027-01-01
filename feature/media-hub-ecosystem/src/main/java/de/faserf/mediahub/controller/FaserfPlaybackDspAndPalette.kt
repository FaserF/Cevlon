// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import android.graphics.drawable.BitmapDrawable
import android.os.Bundle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import de.faserf.cinemaproto.api.MusicBitratePreset
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.palette.ArtworkPaletteExtractor
import de.faserf.designsystem.palette.FaserfArtworkPalette
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.EqBand
import de.faserf.mediacore.engine.EqPreset
import de.faserf.mediacore.engine.KaraokeMode
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediacore.queue.QueueDragMath
import de.faserf.mediacore.resolvers.WaterfallStreamResolver
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.service.FaserfMediaLibraryService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal data class ResolvedPlayback(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val tier: de.faserf.mediacore.resolvers.StreamSourceTier = de.faserf.mediacore.resolvers.StreamSourceTier.OFFLINE_CACHE,
    val mimeType: String = "",
)

internal fun buildEqPreset(name: String, gains: DoubleArray, preampDb: Double = 0.0): EqPreset = EqPreset(
    name = name,
    preampDb = preampDb,
    bands = BiquadFilterMath.ISO_10_BAND_HZ.mapIndexed { idx, freq ->
        EqBand(freqHz = freq, gainDb = gains.getOrElse(idx) { 0.0 })
    },
)

/**
 * Cohesive helpers for [FaserfPlaybackController]: DSP/Custom-EQ/Dual-Deck/Header/Volume commands,
 * Coil artwork palette sampling, stream resolution, 100ms ticker, and WS snapshot guard.
 */
internal fun sendDspCommand(
    mediaController: MediaController?,
    enabled: Boolean,
    preset: EqPreset,
    skipSilence: Boolean,
    linearGain: Double = 1.0,
    dspSceneId: String = "",
    autoEqId: String = "",
    karaokeMode: KaraokeMode = KaraokeMode.OFF,
    bypassDsp: Boolean = false,
) {
    val mc = mediaController ?: return
    val args = Bundle().apply {
        putBoolean(FaserfMediaLibraryService.EXTRA_DSP_ENABLED, enabled && !bypassDsp)
        putString(FaserfMediaLibraryService.EXTRA_EQ_PRESET, preset.name)
        putString(FaserfMediaLibraryService.EXTRA_EQ_GAINS_JSON, MediaHubDspEngine.encodeEqGainsJson(preset))
        putDouble(FaserfMediaLibraryService.EXTRA_EQ_PREAMP_DB, preset.preampDb)
        putBoolean(FaserfMediaLibraryService.EXTRA_SKIP_SILENCE, skipSilence)
        putDouble(FaserfMediaLibraryService.EXTRA_LINEAR_GAIN, linearGain)
        putString(FaserfMediaLibraryService.EXTRA_DSP_SCENE_ID, dspSceneId)
        putString(FaserfMediaLibraryService.EXTRA_AUTO_EQ_ID, autoEqId)
        putString(FaserfMediaLibraryService.EXTRA_KARAOKE_MODE, karaokeMode.name)
    }
    runCatching { mc.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_SET_DSP, Bundle.EMPTY), args) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending DSP command", it) }
}

internal fun sendRhythmDspCommand(
    mediaController: MediaController?,
    replayGainLinear: Float,
    adaptiveDrcEnabled: Boolean,
    monoFoldEnabled: Boolean,
    bassBoostDb: Float,
    hapticsEnabled: Boolean,
    surroundDownmixEnabled: Boolean,
    sampleRateCapHz: Int,
) {
    val mc = mediaController ?: return
    val args = Bundle().apply {
        putFloat(FaserfMediaLibraryService.EXTRA_REPLAY_GAIN_LINEAR, replayGainLinear)
        putBoolean(FaserfMediaLibraryService.EXTRA_ADAPTIVE_DRC, adaptiveDrcEnabled)
        putBoolean(FaserfMediaLibraryService.EXTRA_MONO_FOLD, monoFoldEnabled)
        putFloat(FaserfMediaLibraryService.EXTRA_BASS_BOOST_DB, bassBoostDb)
        putBoolean(FaserfMediaLibraryService.EXTRA_HAPTICS_ENABLED, hapticsEnabled)
        putBoolean(FaserfMediaLibraryService.EXTRA_SURROUND_DOWNMIX, surroundDownmixEnabled)
        putInt(FaserfMediaLibraryService.EXTRA_SAMPLE_RATE_CAP_HZ, sampleRateCapHz.coerceAtLeast(0))
    }
    runCatching { mc.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_SET_RHYTHM_DSP, Bundle.EMPTY), args) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending Rhythm DSP command", it) }
}

internal fun sendPreloadNextCommand(
    mediaController: MediaController?,
    track: PlaybackTrack,
    url: String,
    speed: Float,
    pitch: Float,
    cacheKey: String = "",
) {
    val mc = mediaController ?: return
    if (url.isBlank()) return
    val args = Bundle().apply {
        putString(FaserfMediaLibraryService.EXTRA_TRACK_ID, track.id)
        putString(FaserfMediaLibraryService.EXTRA_URL, url)
        putString(FaserfMediaLibraryService.EXTRA_TITLE, track.title)
        putString(FaserfMediaLibraryService.EXTRA_ARTIST, track.artist)
        putString(FaserfMediaLibraryService.EXTRA_ARTWORK_URL, track.artworkUrl)
        if (cacheKey.isNotBlank()) putString(FaserfMediaLibraryService.EXTRA_CACHE_KEY, cacheKey)
        putFloat(FaserfMediaLibraryService.EXTRA_SPEED, speed)
        putFloat(FaserfMediaLibraryService.EXTRA_PITCH, pitch)
    }
    runCatching { mc.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_PRELOAD_NEXT, Bundle.EMPTY), args) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending preload command", it) }
}

internal fun sendStartCrossfadeCommand(
    mediaController: MediaController?,
    durationMs: Long,
    style: TransitionStyle,
    curveName: String = "EQUAL_POWER",
) {
    val mc = mediaController ?: return
    val args = Bundle().apply {
        putLong(FaserfMediaLibraryService.EXTRA_CROSSFADE_MS, durationMs)
        putString(FaserfMediaLibraryService.EXTRA_TRANSITION_STYLE, style.name)
        putString(FaserfMediaLibraryService.EXTRA_CROSSFADE_CURVE, curveName)
    }
    runCatching { mc.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_START_CROSSFADE, Bundle.EMPTY), args) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending crossfade command", it) }
}

internal fun sendHeadersCommand(
    mediaController: MediaController?,
    url: String,
    headers: Map<String, String>,
) {
    if (mediaController == null || url.isBlank() || headers.isEmpty()) return
    val json = JSONObject(headers).toString()
    val args = Bundle().apply {
        putString(FaserfMediaLibraryService.EXTRA_URL, url)
        putString(FaserfMediaLibraryService.EXTRA_HEADERS_JSON, json)
    }
    runCatching { mediaController.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_SET_HEADERS, Bundle.EMPTY), args) }
        .onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending headers command", it) }
}

internal fun sendVolumeCommand(mediaController: MediaController?, volume: Float) {
    val mc = mediaController ?: return
    val clamped = volume.coerceIn(0f, 1f)
    val args = Bundle().apply { putFloat(FaserfMediaLibraryService.EXTRA_VOLUME, clamped) }
    runCatching {
        mc.volume = clamped
        mc.sendCustomCommand(SessionCommand(FaserfMediaLibraryService.CMD_SET_VOLUME, Bundle.EMPTY), args)
    }.onFailure { FaserfLogger.w(FaserfPlaybackController.TAG, "Failed sending volume command", it) }
}

internal suspend fun sampleArtworkPalette(context: Context, artworkUrl: String): FaserfArtworkPalette? {
    val clean = artworkUrl.trim()
    if (clean.isBlank()) return null
    ArtworkPaletteExtractor.getCached(clean)?.let { return it }
    return withContext(Dispatchers.IO) {
        runCatching {
            val request = ImageRequest.Builder(context)
                .data(clean)
                .size(200, 200)
                .allowHardware(false)
                .build()
            val result = context.imageLoader.execute(request)
            val bitmap = ((result as? SuccessResult)?.drawable as? BitmapDrawable)?.bitmap
                ?: return@runCatching null
            ArtworkPaletteExtractor.fromBitmap(bitmap, cacheKey = clean)
        }.onFailure {
            FaserfLogger.w(FaserfPlaybackController.TAG, "Artwork palette extraction failed", it)
        }.getOrNull()
    }
}

internal fun FaserfPlaybackController.launchPaletteSample(track: PlaybackTrack) {
    val url = track.artworkUrl
    if (url.isBlank()) return
    scope.launch {
        val palette = sampleArtworkPalette(appContext, url) ?: return@launch
        if (_uiState.value.track?.id == track.id) {
            _uiState.value = _uiState.value.copy(palette = palette)
        }
    }
}

internal fun FaserfPlaybackController.computeNextQueueIndex(delta: Int): Int? {
    val ui = _uiState.value
    val list = ui.queue
    if (list.isEmpty()) return null
    val idx = list.indexOfFirst { it.id == ui.track?.id }.takeIf { it >= 0 } ?: 0
    if (ui.shuffle && list.size > 1) {
        val queueKey = list.joinToString(",") { it.id }.hashCode()
        val existing = directDeps.activeShuffleOrder
        val order = if (existing == null || directDeps.activeShuffleQueueKey != queueKey || existing.size != list.size) {
            de.faserf.mediacore.queue.SmartShuffleEngine.create(
                artists = list.map { it.artist },
                anchorIndex = idx,
            ).also {
                directDeps.activeShuffleOrder = it
                directDeps.activeShuffleQueueKey = queueKey
            }
        } else existing
        val nextIdx = if (delta >= 0) order.nextIndex(idx) else order.previousIndex(idx)
        return nextIdx.takeIf { it in list.indices } ?: ((idx + delta) % list.size + list.size) % list.size
    }
    return ((idx + delta) % list.size + list.size) % list.size
}

internal fun FaserfPlaybackController.pushDspState() {
    val ui = _uiState.value
    val cfg = ui.audioLab
    val eqActive = ui.eqPreset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 }
    val effKaraoke = if (cfg.vocalSuppress && cfg.karaokeMode == KaraokeMode.OFF) {
        KaraokeMode.MID_SIDE_DSP
    } else {
        OnnxAudioSeparationProvider.resolveMode(cfg.karaokeMode)
    }
    val decision = MediaHubDspEngine.decideOutputPipeline(
        context = appContext,
        eqActive = eqActive,
        dspSceneId = cfg.dspSceneId,
        karaokeMode = effKaraoke,
        crossfadeActive = ui.transitionStyle != TransitionStyle.CUT && deckStateMachine.config.crossfadeSeconds > 0,
        bitPerfectRequested = cfg.bitPerfectUsb,
        offloadRequested = cfg.hardwareOffload,
    )
    sendDspCommand(
        mediaController = mediaController,
        enabled = eqActive || ui.transitionStyle != TransitionStyle.CUT || effKaraoke != KaraokeMode.OFF,
        preset = ui.eqPreset,
        skipSilence = ui.skipSilence,
        linearGain = if (cfg.softLimiterEnabled) 0.96 else 1.0,
        dspSceneId = cfg.dspSceneId,
        autoEqId = cfg.autoEqProfileId,
        karaokeMode = effKaraoke,
        bypassDsp = decision.bypassDsp,
    )
    pushRhythmDspState()
}

internal fun FaserfPlaybackController.startSocketObserver() {
    scope.launch {
        socket.state.collect { snap ->
            val cur = _uiState.value
            val localActive = cur.outputMode == PlaybackOutputMode.LOCAL_MEDIA3 &&
                (mediaController?.isPlaying == true || (cur.track != null && cur.isPlaying))
            val (reconciledIds, nextPending) = QueueDragMath.reconcile(
                snap.queue.map { it.id }, pendingMove, System.currentTimeMillis(),
            )
            pendingMove = nextPending
            val byId = (snap.queue + cur.queue).associateBy { it.id }
            val nextQueue = reconciledIds.mapNotNull { byId[it] }.ifEmpty { snap.queue.ifEmpty { cur.queue } }
            if (localActive) {
                _uiState.value = cur.copy(queue = nextQueue)
                return@collect
            }
            val track = snap.track ?: cur.track
            progressClock.update(snap.positionMs, snap.durationMs, snap.isPlaying, cur.playbackSpeed)
            _positionMsFlow.value = snap.positionMs
            _uiState.value = cur.copy(
                track = track, isPlaying = snap.isPlaying,
                positionMs = snap.positionMs, durationMs = snap.durationMs,
                queue = nextQueue, shuffle = snap.shuffle, repeatMode = snap.repeat,
            )
            drawSignal.invalidate()
        }
    }
}

private data class PodcastTickKey(val trackId: String, val uri: String, val base: String, val token: String)

internal fun FaserfPlaybackController.launchTickerLoop() = scope.launch {
    var crossfadeTriggeredForId = ""
    var lastPodKey: PodcastTickKey? = null
    var lastPodReportedMs = -1L
    var lastPodReportedDone = false
    while (_uiState.value.isPlaying) {
        val ui = _uiState.value
        val isLocal = ui.outputMode == PlaybackOutputMode.LOCAL_MEDIA3
        val mc = mediaController
        val pos = (if (isLocal && mc != null) mc.currentPosition else progressClock.currentPositionMs()).coerceAtLeast(0L)
        val dur = (if (isLocal && mc != null && mc.duration > 0L) mc.duration else ui.durationMs).coerceAtLeast(0L)
        progressClock.update(pos, dur, true, ui.playbackSpeed)
        _positionMsFlow.value = pos
        drawSignal.invalidate()
        if (dur > 0L && dur != ui.durationMs) {
            _uiState.value = _uiState.value.copy(durationMs = dur)
        }
        if (isLocal && ui.audioLab.abLoop.isActive) {
            val loopStart = ui.audioLab.abLoop.loopJumpTarget(pos)
            if (loopStart != null) { seekToMs(loopStart); continue }
        }
        if (isLocal && configStore.current.sponsorBlockEnabled && ui.sponsorSegments.isNotEmpty()) {
            val skipTo = WaterfallStreamResolver.findSkipTargetMs(pos, ui.sponsorSegments)
            if (skipTo != null && skipTo != lastSkippedTargetMs) {
                lastSkippedTargetMs = skipTo
                seekToMs(skipTo)
                _uiState.value = _uiState.value.copy(statusMessage = "Skipped SponsorBlock segment")
            }
        }
        val cfMs = deckStateMachine.config.crossfadeSeconds.coerceIn(0, 12) * 1000L
        val curId = ui.track?.id.orEmpty()
        if (!curId.startsWith("pod:") || dur <= 0L || (isLocal && (mc == null || mc.currentMediaItem?.mediaId != curId))) {
            lastPodKey = null
            lastPodReportedMs = -1L
            lastPodReportedDone = false
        } else {
            val cfg = configStore.current
            val hubBase = cfg.mediaHubUrl.trim().trimEnd('/')
            val hubToken = cfg.mediaHubToken.trim()
            val podKey = PodcastTickKey(curId, ui.track?.uri.orEmpty(), hubBase, hubToken)
            val isNowDone = de.faserf.mediahub.state.PodcastCompletionPolicy.isCompleted(pos, dur)
            if (podKey != lastPodKey) {
                lastPodKey = podKey
                lastPodReportedMs = pos.coerceAtLeast(0L)
                lastPodReportedDone = if (isNowDone) reportPodcastProgress(curId.removePrefix("pod:"), pos, dur, ui.track?.uri.orEmpty(), hubBase, hubToken) else false
            } else if (pos > 0L && (kotlin.math.abs(pos - lastPodReportedMs) >= 10_000L || (isNowDone && !lastPodReportedDone))) {
                if (reportPodcastProgress(curId.removePrefix("pod:"), pos, dur, ui.track?.uri.orEmpty(), hubBase, hubToken)) {
                    lastPodReportedMs = pos
                    lastPodReportedDone = isNowDone
                }
            }
        }
        if (isLocal && cfMs > 0L && dur > cfMs + 2_000L && ui.sleepTimerRemainingSec == 0 && curId != crossfadeTriggeredForId) {
            val remaining = dur - pos
            val deckSnap = deckStateMachine.tick(pos, dur, System.currentTimeMillis())
            if (deckSnap.isCrossfading && remaining in 1L..cfMs) {
                crossfadeTriggeredForId = curId
                sendStartCrossfadeCommand(mc, cfMs, ui.transitionStyle, ui.crossfadeCurveName)
            }
        }
        delay(if (uiTickerForeground) 100L else 1_000L)
    }
}

internal fun FaserfPlaybackController.handleTrackEndedInternal() {
    val ui = _uiState.value
    val cur = ui.track ?: return
    recordPlayIfThresholdMet(ui.durationMs.coerceAtLeast(progressClock.currentPositionMs()))
    if (cur.id.startsWith("pod:")) {
        val mc = mediaController
        val mcDur = if (ui.outputMode == PlaybackOutputMode.LOCAL_MEDIA3 && mc != null && mc.currentMediaItem?.mediaId == cur.id) mc.duration else 0L
        val metaDur = mcDur.takeIf { it > 0L } ?: cur.durationMs.takeIf { it > 0L } ?: ui.durationMs
        if (metaDur > 0L) reportPodcastProgress(cur.id.removePrefix("pod:"), metaDur, metaDur, cur.uri)
    }
    if (MediaHubDspEngine.sleepTimerEngine.onTrackEnded()) {
        _uiState.value = ui.copy(isPlaying = false, sleepTimerEndOfTrack = false, statusMessage = "Sleep timer paused at end of track.")
        return
    }
    when (ui.repeatMode) {
        "one" -> {
            mediaController?.repeatMode = androidx.media3.common.Player.REPEAT_MODE_ONE
            seekToMs(0L)
            mediaController?.play()
        }
        "all" -> {
            if (ui.queue.size <= 1) {
                seekToMs(0L); mediaController?.play()
            } else {
                computeNextQueueIndex(1)?.let { playTrack(ui.queue[it], ui.queue) }
            }
        }
        else -> {
            mediaController?.repeatMode = androidx.media3.common.Player.REPEAT_MODE_OFF
            val nextIdx = if (ui.shuffle && ui.queue.size > 1) {
                computeNextQueueIndex(1)
            } else {
                val idx = ui.queue.indexOfFirst { it.id == cur.id }
                if (idx in 0 until ui.queue.lastIndex) idx + 1 else null
            }
            if (nextIdx != null) {
                playTrack(ui.queue[nextIdx], ui.queue)
            } else {
                progressClock.update(ui.durationMs, ui.durationMs, false, ui.playbackSpeed)
                _uiState.value = ui.copy(isPlaying = false, positionMs = ui.durationMs)
                sendVolumeCommand(mediaController, 1f)
                drawSignal.invalidate()
            }
        }
    }
}

internal fun FaserfPlaybackController.launchSleepTimer(minutes: Int): kotlinx.coroutines.Job? {
    val mins = minutes.coerceAtLeast(0)
    val now = System.currentTimeMillis()
    if (mins == 0) {
        MediaHubDspEngine.sleepTimerEngine.cancel()
        deckStateMachine.config = deckStateMachine.config.copy(sleepTimerEndEpochMs = null)
        _uiState.value = _uiState.value.copy(sleepTimerMinutes = 0, sleepTimerRemainingSec = 0)
        sendVolumeCommand(mediaController, 1f)
        return null
    }
    MediaHubDspEngine.sleepTimerEngine.startMinutes(mins, now)
    deckStateMachine.config = deckStateMachine.config.copy(sleepTimerEndEpochMs = now + mins * 60_000L)
    _uiState.value = _uiState.value.copy(sleepTimerMinutes = mins, sleepTimerRemainingSec = mins * 60)
    return scope.launch {
        while (true) {
            val snap = MediaHubDspEngine.sleepTimerEngine.tick(System.currentTimeMillis())
            _uiState.value = _uiState.value.copy(sleepTimerRemainingSec = (snap.remainingMs / 1_000L).toInt())
            if (snap.shouldPause) {
                if (_uiState.value.isPlaying) togglePlayPause()
                sendVolumeCommand(mediaController, 1f)
                _uiState.value = _uiState.value.copy(sleepTimerMinutes = 0, statusMessage = "Sleep timer paused playback.")
                break
            }
            if (snap.gainMultiplier < 0.999f) {
                sendVolumeCommand(mediaController, snap.gainMultiplier.coerceIn(0.02f, 1f))
            }
            delay(1_000L)
        }
    }
}

internal fun FaserfPlaybackController.castCurrentQueueInternal(
    peer: de.faserf.cast.discovery.CastServiceAnnouncement,
) {
    val snap = _uiState.value
    castBridge.connect(peer)
    val access = de.faserf.mediahub.cast.MusicCastPayloadBuilder.buildServerAccess(
        serverConfig = serverMusicRepo.currentConfig(),
        fallbackBaseUrl = configStore.current.mediaHubUrl,
        fallbackToken = configStore.current.mediaHubToken,
    ) ?: run {
        _uiState.value = snap.copy(statusMessage = "Configure Media Hub or Jellyfin/Emby to cast queue.")
        return
    }
    val pos = progressClock.currentPositionMs().coerceAtLeast(snap.positionMs)
    val result = castBridge.castMusicQueue(access, snap.queue, snap.track?.id, pos, snap.shuffle, snap.track?.title)
    _uiState.value = snap.copy(
        statusMessage = result.fold(
            onSuccess = { "Casting ${it.trackIds.size} tracks to ${peer.name}" },
            onFailure = { "Queued cast connection to ${peer.name}" },
        ),
    )
}
