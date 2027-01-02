// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.Context
import android.view.SurfaceView
import android.view.Window
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cinema.engine.AmbientLightingController
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.CinemaPlaybackDiagnostics
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.ShaderPresetManager
import de.faserf.cinema.engine.mpv.CinemaSubtitleFontAssets
import de.faserf.cinema.engine.mpv.EngineState
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.ShaderPreset as EngineShaderPreset
import de.faserf.cinema.engine.mpv.ShaderRenderer
import de.faserf.cinema.engine.mpv.TrackInfo
import de.faserf.cinema.engine.mpv.VideoLayout
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinema.state.WatchPartySessionCoordinator
import de.faserf.cinema.state.WatchPartySyncCommand
import de.faserf.cinema.watchnext.CinemaWatchNextSyncWorker
import de.faserf.cinemaproto.api.BifArchive
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSegmentType
import de.faserf.cinemaproto.api.MediaServerApiClient
import de.faserf.cinemaproto.api.TrickplayManifest
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.engine.FaserfMediaSessionController
import kotlinx.coroutines.CancellationException; import kotlinx.coroutines.CoroutineScope; import kotlinx.coroutines.Dispatchers; import kotlinx.coroutines.Job; import kotlinx.coroutines.SupervisorJob; import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Dual-engine (MPV default + Media3 fallback) playback orchestrator for [CinemaPlayerActivity].
 * Quality switching, subtitle hot-attach, and Emby BIF scrub helpers live in [CinemaSubtitleAndQualityOps].
 */
internal class CinemaPlayerController(
    private val context: Context,
    private val scope: CoroutineScope,
    private val windowProvider: () -> Window,
    val isTvMode: Boolean,
    initialUseMedia3Engine: Boolean,
    val vaultManager: CinemaVaultManager,
    val settingsStore: CinemaSettingsStore,
    val offlineStore: CinemaOfflineStore,
    val coordinator: CinemaSessionCoordinator,
    val uiState: MutableStateFlow<CinemaPlayerUiState>,
    private val onLaunchExternal: (url: String, title: String, pkg: String) -> Unit,
    private val onUpdateMediaSession: (title: String, subtitle: String, isPlaying: Boolean, isBuffering: Boolean, posMs: Long, speed: Float, stopped: Boolean) -> Unit,
) {
    private val sidecarFetcher = SidecarSubtitleFetcher(context, coordinator.httpClient)
    private val syncOffsetStore = ScopedSyncOffsetStore(context)
    private val dismissedSkipIds = mutableSetOf<String>()
    private val resilience = CinemaPlayerResilienceBridge(
        onReloadAt = { resumeMs -> lastLoadRequest?.let { dispatchLoad(it.copy(startSeconds = resumeMs / 1000.0, autoPlay = true)) } },
        onForceError = { msg, offerTranscode -> uiState.update { it.copy(isLoading = false, isBuffering = false, error = if (offerTranscode) "$msg (Try Transcode)" else msg) } },
    )
    var useMedia3Engine: Boolean = initialUseMedia3Engine; private set
    var mpvEngine: CinemaMpvEngine? = null; private set
    var media3Player: CinemaMedia3Player? = null; private set
    var mpvView: MpvVideoView? = null; private set
    var media3View: SurfaceView? = null; private set
    private var lastLoadRequest: LoadRequest? = null; private var hasRenderedFirstFrame = false; private var fallbackAttempted = false
    lateinit var playbackOutput: CinemaPlaybackOutput; private set
    private lateinit var shaderManager: ShaderPresetManager
    lateinit var ambientLighting: AmbientLightingController; private set
    private var activeRequest: CinemaPlayerLaunchRequest? = null; private var activeClient: MediaServerApiClient? = null
    private var activeResolvedItemId: String? = null; private var activeMediaSourceId: String? = null
    private var activePlaySessionId: String? = null
    private var suppressPartyBroadcast = false; private var partySyncJob: Job? = null
    private var activeSeriesId: String? = null; private var activeTrickplay: TrickplayManifest? = null
    private val liveOps = CinemaLiveTvSessionOps(
        context = context, scope = scope, vaultManager = vaultManager, settingsStore = settingsStore,
        playbackOutput = { playbackOutputOrNull() }, isTvMode = isTvMode,
        onApplyLiveOutcome = ::applyLiveOutcome, onLaunchExternal = onLaunchExternal,
        onError = { msg -> uiState.update { it.copy(isLoading = false, error = msg) } },
    )
    private var activeBifArchive: BifArchive? = null; private var activeStreamUrl: String? = null
    private var activeAuthHeaders: Map<String, String> = emptyMap(); private var activeAudioStreamIndex: Int? = null; private var activeSubtitleStreamIndex: Int? = null
    private var knownExternalSubIndices: Set<Int> = emptySet(); private var tracksAppliedForItemId: String? = null
    private var nextEpisodeFetchedForItemId: String? = null; private var nextEpisodeCancelled = false; private var lastReportedPaused = false
    private var standbyController: FaserfMediaSessionController? = null
    private var progressJob: Job? = null; private var sleepJob: Job? = null; private var nextEpisodeCountdownJob: Job? = null; private var firstFrameWatchdogJob: Job? = null
    fun ambientLightingOrNull(): AmbientLightingController? = if (::ambientLighting.isInitialized) ambientLighting else null
    fun playbackOutputOrNull(): CinemaPlaybackOutput? = if (::playbackOutput.isInitialized) playbackOutput else null

    fun initEngines() {
        val s = settingsStore.current
        val fonts = CinemaSubtitleFontAssets.extract(context)
        CinemaPlaybackDiagnostics.read(context)
        if (useMedia3Engine) {
            media3Player = CinemaMedia3Player(context, coordinator.httpClient).also { m3 ->
                media3View = SurfaceView(context).also(m3::attach)
                m3.setListener(::onEngineState)
            }
        } else {
            val engine = CinemaMpvEngine(context = context, config = settingsStore.toEngineConfig(), tv = isTvMode, subtitleFonts = fonts, events = resilience.engineEvents())
            mpvEngine = engine
            mpvView = MpvVideoView(context).also(engine::attach)
            playbackOutput = CinemaPlaybackOutput(context, engine.mpv, windowProvider) { sw -> uiState.update { it.copy(isDisplaySwitching = sw) } }
            shaderManager = ShaderPresetManager.forAndroid(context, ShaderRenderer.OPENGL_ES)
            ambientLighting = AmbientLightingController(engine, shaderManager.shaderFiles, settingsStore::setAmbientLightingEnabled, scope).apply { saved = settingsStore.ambientLightingEnabled.value }
            CinemaSubtitleAndQualityOps.applyInitialEngineAudioAndSubtitleStyle(engine, s)
            runCatching { CinemaSubtitleAndQualityOps.applySpatialAudioTier(engine, context) }
            engine.setListener(::onEngineState)
        }
        standbyController = FaserfMediaSessionController(
            context = context,
            onPausePlayback = {
                if (!uiState.value.isPaused) {
                    setPaused(true)
                    FaserfLogger.i(TAG, "Paused Cinema playback on TV standby/HDMI disconnect")
                }
            },
            onSuspendPolling = { progressJob?.cancel() },
            onResumePolling = { if (activeResolvedItemId != null && !uiState.value.isPaused) startProgressLoop() },
        ).also { it.start() }
        partySyncJob?.cancel()
        partySyncJob = scope.launch {
            var tempoResetJob: Job? = null
            val applyTempSpeed: (Double) -> Unit = { spd -> if (useMedia3Engine) media3Player?.setSpeed(spd) else mpvEngine?.setSpeed(spd) }
            val resetAfter: (Long) -> Unit = { ms -> tempoResetJob?.cancel(); tempoResetJob = launch { delay(ms); applyTempSpeed(uiState.value.speed) } }
            WatchPartySessionCoordinator.syncCommands.collect { cmd ->
                suppressPartyBroadcast = true
                try {
                    val pos = uiState.value.positionMs; val paused = uiState.value.isPaused; val spd = uiState.value.speed
                    when (cmd) {
                        is WatchPartySyncCommand.Play -> { tempoResetJob?.cancel(); WatchTogetherSyncPolicy.evaluate(pos, cmd.positionMs, false).applyTo(pos, false, spd, ::seekToMs, applyTempSpeed, resetAfter); setPaused(false) }
                        is WatchPartySyncCommand.Pause -> { tempoResetJob?.cancel(); applyTempSpeed(spd); seekToMs(cmd.positionMs); setPaused(true) }
                        is WatchPartySyncCommand.Seek -> { tempoResetJob?.cancel(); WatchTogetherSyncPolicy.evaluate(pos, cmd.positionMs, false).applyTo(pos, paused, spd, ::seekToMs, applyTempSpeed, resetAfter) }
                        is WatchPartySyncCommand.LoadMedia -> { tempoResetJob?.cancel(); applyTempSpeed(spd); cmd.descriptor.sourceItemId?.let { id ->
                            handleLaunch(CinemaPlayerLaunchRequest(serverId = cmd.descriptor.sourceServerId, itemId = id, title = cmd.descriptor.title, startMs = cmd.positionMs))
                        } }
                    }
                } finally {
                    suppressPartyBroadcast = false
                }
            }
        }
    }

    fun handleLaunch(req: CinemaPlayerLaunchRequest) {
        activeRequest = req; dismissedSkipIds.clear(); activeBifArchive = null; resilience.resetForNewItem()
        tracksAppliedForItemId = null; nextEpisodeFetchedForItemId = null; nextEpisodeCancelled = false
        nextEpisodeCountdownJob?.cancel()
        uiState.update { it.copy(title = req.title.orEmpty(), isLive = req.isLive, isLoading = true, error = null, episodeContinuity = null, nextEpisodePrompt = null, bifFrame = null, chapterTrickplayCrops = emptyList()) }
        scope.launch {
            try { if (!req.localFilePath.isNullOrBlank()) playLocalFile(req) else playRemote(req) }
            catch (ex: CancellationException) { throw ex }
            catch (ex: Exception) { FaserfLogger.e(TAG, "Failed to start Cinema playback", ex); uiState.update { it.copy(isLoading = false, error = ex.message ?: "Playback failed") } }
        }
    }

    private fun playLocalFile(req: CinemaPlayerLaunchRequest) {
        val path = req.localFilePath ?: return
        activeStreamUrl = path; activeResolvedItemId = req.itemId
        dispatchLoad(LoadRequest(url = path, title = req.title, startSeconds = req.startMs / 1000.0))
        onUpdateMediaSession(req.title.orEmpty(), "", true, false, req.startMs, 1f, false)
        uiState.update { it.copy(isLoading = false, fileInfoSummary = "Offline file") }
    }

    private suspend fun playRemote(req: CinemaPlayerLaunchRequest) {
        if (req.isLive) { liveOps.zap(req); return }
        when (val outcome = CinemaPlayerMediaLoader.resolveRemote(req, vaultManager, settingsStore, playbackOutputOrNull(), isTvMode, context)) {
            is RemoteLoadOutcome.LaunchExternal -> onLaunchExternal(outcome.url, outcome.title, outcome.packageName)
            is RemoteLoadOutcome.LiveReady -> applyLiveOutcome(req, outcome)
            is RemoteLoadOutcome.ItemReady -> {
                activeClient = outcome.client; activeResolvedItemId = outcome.resolvedItemId
                activeMediaSourceId = outcome.mediaSourceId; activePlaySessionId = outcome.playSessionId
                activeSeriesId = outcome.seriesId; activeTrickplay = outcome.trickplayManifest
                activeStreamUrl = outcome.loadRequest.url; activeAuthHeaders = outcome.authHeaders
                knownExternalSubIndices = outcome.externalSubtitles.map { it.streamIndex }.toSet()
                dispatchLoad(outcome.loadRequest)
                val savedAud = syncOffsetStore.resolveOffset(true, outcome.resolvedItemId, outcome.seriesId)
                val savedSub = syncOffsetStore.resolveOffset(false, outcome.resolvedItemId, outcome.seriesId)
                if (savedAud != 0) mpvEngine?.setAudioDelay(savedAud / 1000.0)
                if (savedSub != 0) mpvEngine?.setSubtitleDelay(savedSub / 1000.0)
                onUpdateMediaSession(outcome.title, outcome.subtitle, true, false, req.startMs, 1f, false)
                val chapterCrops = CinemaChapterThumbnails.computeChapterCrops(outcome.chapters.map { it.startPositionMs }, outcome.client.transport.currentBaseUrl, outcome.trickplayManifest, outcome.client.config.token)
                uiState.update {
                    it.copy(
                        title = outcome.title, subtitle = outcome.subtitle, isLoading = false, chapters = outcome.chapters, chapterTrickplayCrops = chapterCrops, segments = outcome.segments,
                        trickplayAuthHeaders = outcome.authHeaders, fileInfoSummary = outcome.fileInfoSummary, activeShader = settingsStore.current.shaderPreset, audioOffsetMs = savedAud, subtitleOffsetMs = savedSub,
                        serverId = outcome.client.serverId, itemId = outcome.resolvedItemId, tmdbId = outcome.tmdbId, imdbId = outcome.imdbId, mediaType = outcome.mediaType,
                    )
                }
                if (outcome.trickplayManifest == null) scope.launch { activeBifArchive = CinemaSubtitleAndQualityOps.fetchEmbyBifArchive(outcome.client, outcome.resolvedItemId, outcome.mediaSourceId) }
                outcome.seriesId?.takeIf { it.isNotBlank() }?.let { sid ->
                    scope.launch {
                        val (_, continuity) = CinemaPlayerRemoteOps.resolveEpisodeContinuity(outcome.client, sid, outcome.resolvedItemId)
                        if (activeResolvedItemId == outcome.resolvedItemId && continuity != null) {
                            uiState.update { it.copy(episodeContinuity = continuity) }
                        }
                    }
                }
                fetchAndAttachExternalSubtitles(outcome.loadRequest.url, outcome.authHeaders, outcome.externalSubtitles)
                outcome.client.playback.reportPlaying(outcome.resolvedItemId, outcome.mediaSourceId, outcome.playSessionId, req.startMs, isPaused = false)
                startProgressLoop()
            }
        }
    }

    private fun dispatchLoad(request: LoadRequest) {
        lastLoadRequest = request; hasRenderedFirstFrame = false; firstFrameWatchdogJob?.cancel()
        if (useMedia3Engine) media3Player?.load(request) else {
            mpvEngine?.load(request)
            firstFrameWatchdogJob = scope.launch { delay(10_000L); if (!hasRenderedFirstFrame && !uiState.value.isPaused && !fallbackAttempted) maybeFallbackToMedia3("First frame timeout") }
        }
    }

    private fun maybeFallbackToMedia3(errorText: String): Boolean {
        if (useMedia3Engine || fallbackAttempted || hasRenderedFirstFrame) return false
        val req = lastLoadRequest ?: return false
        fallbackAttempted = true
        FaserfLogger.w(TAG, "MPV failed before first frame ($errorText); auto-falling back to Media3")
        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            mpvEngine?.setListener(null); mpvEngine?.release(); mpvEngine = null; useMedia3Engine = true
            val m3 = media3Player ?: CinemaMedia3Player(context, coordinator.httpClient).also { created ->
                media3View = SurfaceView(context).also(created::attach)
                created.setListener(::onEngineState)
                media3Player = created
            }
            uiState.update { it.copy(activeEngineLabel = "Media3", error = null, isLoading = true) }
            m3.load(req)
        }
        return true
    }

    private fun fetchAndAttachExternalSubtitles(streamUrl: String, headers: Map<String, String>, subs: List<ExternalSubtitleDescriptor>) {
        if (subs.isEmpty()) return
        scope.launch { subs.forEach { sub -> sidecarFetcher.fetch(sub.url, streamUrl, headers)?.let { attachSubtitleTrack(it, sub, sub.isDefault) } } }
    }

    private fun attachSubtitleTrack(localPath: String, sub: ExternalSubtitleDescriptor, select: Boolean) {
        if (useMedia3Engine) media3Player?.addExternalSubtitle(localPath, sub.title, sub.language) else mpvEngine?.addExternalSubtitle(localPath, sub.title, sub.language, select = select)
    }

    private fun onEngineState(state: EngineState) {
        val posMs = (state.positionSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val durMs = (state.durationSeconds * 1000.0).toLong().coerceAtLeast(0L)
        val errMsg = state.error; if (errMsg != null && maybeFallbackToMedia3(errMsg)) return
        resilience.onProgress(state)
        if (resilience.handlePotentialSpuriousEof(state, uiState.value.isLive, uiState.value.activeQualityId == "direct", !activeRequest?.localFilePath.isNullOrBlank())) return
        val displayErr = errMsg?.let { resilience.classifyError(it, uiState.value.activeQualityId == "direct").kind.userMessage }
        if (state.positionSeconds > 0.05 || (state.loaded && !state.buffering && state.error == null && !state.paused)) { hasRenderedFirstFrame = true; firstFrameWatchdogJob?.cancel() }
        standbyController?.notifyPlaybackState(!state.paused && state.loaded)
        if (state.loaded && !useMedia3Engine && ::ambientLighting.isInitialized) ambientLighting.onFirstFrame()
        if (state.tracks.isNotEmpty()) maybeApplyTracksOnce(state.tracks)

        val s = settingsStore.current
        val skip = if (hasRenderedFirstFrame || state.positionSeconds > 0.05) CinemaPlayerStateLogic.activeSkipPrompt(posMs, uiState.value.segments, dismissedSkipIds, s.skipIntroMode, s.skipCreditsMode) else null
        if (CinemaPlayerStateLogic.shouldAutoSkipNow(skip) && skip != null) {
            dismissedSkipIds.add(skip.segment.id); seekToMs(skip.segment.endPositionMs)
        }
        val inOutro = uiState.value.segments.any { it.type == MediaSegmentType.OUTRO && posMs >= it.startPositionMs }
        if (CinemaPlayerExtras.shouldAdvanceFromEpisode(state.eof, inOutro, nextEpisodeCancelled, activeSeriesId)) maybePromptNextEpisode()
        if (state.eof && uiState.value.sleepAtEndOfMedia) { setPaused(true); uiState.update { it.copy(sleepAtEndOfMedia = false) } }
        val stats = if (uiState.value.statsVisible) CinemaTrackAndSyncHelper.buildStats(state, mpvEngine?.mpv?.droppedFrames() ?: 0L) else uiState.value.playbackStats
        if (state.paused != lastReportedPaused) {
            lastReportedPaused = state.paused; reportPlayState(stopped = false)
            if (state.paused) CinemaWatchNextSyncWorker.triggerNow(context)
        }
        val isHdr = state.outputDynamicRange != de.faserf.cinema.engine.mpv.DynamicRange.SDR
        val cacheEndMs = ((state.cacheEndSeconds ?: 0.0) * 1000.0).toLong().coerceAtLeast(0L)
        onUpdateMediaSession(uiState.value.title, uiState.value.subtitle, !state.paused, state.buffering, posMs, state.speed.toFloat(), false)
        uiState.update {
            it.copy(isPaused = state.paused, isBuffering = state.buffering, positionMs = posMs, durationMs = durMs, speed = state.speed, tracks = state.tracks, activeSkip = skip, playbackStats = stats, cacheEndMs = cacheEndMs, isHdrOutput = isHdr, videoWidth = state.video?.width ?: it.videoWidth, videoHeight = state.video?.height ?: it.videoHeight, error = displayErr ?: if (state.error == null && (state.loaded || state.positionSeconds > 0.05)) null else it.error)
        }
    }

    private fun maybeApplyTracksOnce(tracks: List<TrackInfo>) {
        val itemId = activeResolvedItemId ?: return; val serverId = activeClient?.serverId ?: return
        if (tracksAppliedForItemId == itemId) return
        tracksAppliedForItemId = itemId
        CinemaSubtitleAndQualityOps.applyPreferredAndRememberedTracks(tracks, settingsStore, serverId, itemId, activeSeriesId, ::selectAudio, ::selectSubtitle, ::setSpeed)
    }

    private fun maybePromptNextEpisode() {
        val itemId = activeResolvedItemId ?: return; val seriesId = activeSeriesId ?: return; val client = activeClient ?: return
        if (nextEpisodeFetchedForItemId == itemId) return
        nextEpisodeFetchedForItemId = itemId
        scope.launch {
            val (continuityNext, continuity) = CinemaPlayerRemoteOps.resolveEpisodeContinuity(client, seriesId, itemId)
            val nextEp = continuityNext ?: CinemaPlayerRemoteOps.resolveNextEpisode(client, seriesId, itemId)
            if (continuity != null) {
                uiState.update { it.copy(episodeContinuity = continuity) }
            }
            if (nextEp == null) {
                if (continuity?.isLastAvailableInSeries == true || continuity?.milestone?.name == "SEASON_FINALE") {
                    uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(episode = null, countdownSeconds = 0, continuity = continuity)) }
                }
                return@launch
            }
            if (!settingsStore.current.autoPlayNextEpisode) {
                uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(nextEp, 0, continuity)) }
                return@launch
            }
            nextEpisodeCountdownJob?.cancel()
            nextEpisodeCountdownJob = launch {
                var remaining = 10
                while (remaining > 0 && !nextEpisodeCancelled) {
                    uiState.update { it.copy(nextEpisodePrompt = NextEpisodePrompt(nextEp, remaining, continuity)) }
                    delay(1_000L)
                    // Freeze countdown while playback is paused (UpNextPrompt v3 parity)
                    if (!uiState.value.isPaused) remaining--
                }
                if (!nextEpisodeCancelled && remaining <= 0) launchEpisode(nextEp)
            }
        }
    }

    /** Cancels auto-play countdown on user input while preserving the manual "Next Episode" button. */
    fun interruptNextEpisodeCountdown() {
        val current = uiState.value.nextEpisodePrompt ?: return
        if (current.countdownSeconds <= 0) return
        nextEpisodeCancelled = true
        nextEpisodeCountdownJob?.cancel()
        uiState.update { it.copy(nextEpisodePrompt = current.copy(countdownSeconds = 0)) }
    }

    fun applySubtitleLift(osdVisible: Boolean) {
        val basePos = settingsStore.current.subtitlePositionPercent.coerceIn(50, 100)
        mpvEngine?.setProperty("sub-pos", (if (osdVisible) (basePos - 14).coerceAtLeast(50) else basePos).toString())
    }
    fun applySubtitleLiftFraction(fraction: Double) {
        if (fraction <= 0.001) applySubtitleLift(false) else mpvEngine?.setSubtitleLift(fraction.coerceIn(0.0, 0.45))
    }

    fun stepLiveChannel(delta: Int) { liveOps.nextChannelRequest(delta)?.let(::handleLaunch) }

    fun stopLiveOnBackground() {
        if (!uiState.value.isLive) return
        setPaused(true)
        liveOps.closeActiveStream()
    }

    private fun applyLiveOutcome(req: CinemaPlayerLaunchRequest, outcome: RemoteLoadOutcome.LiveReady) {
        activeClient = outcome.client; activePlaySessionId = outcome.playSessionId; activeMediaSourceId = outcome.mediaSourceId
        activeStreamUrl = outcome.loadRequest.url; activeAuthHeaders = outcome.loadRequest.headers
        dispatchLoad(outcome.loadRequest)
        liveOps.startHeartbeat(outcome.client, outcome.channelId, outcome.playSessionId, outcome.liveStreamId, outcome.mediaSourceId)
        liveOps.ensureChannelsLoaded(outcome.client)
        onUpdateMediaSession(req.title.orEmpty(), "Live TV", true, false, 0L, 1f, false)
        uiState.update { it.copy(isLoading = false, isLive = true, fileInfoSummary = "Live TV HLS", liveChannelLabel = req.title) }
    }

    fun advanceToNextEpisode() { uiState.value.nextEpisodePrompt?.episode?.let { nextEpisodeCountdownJob?.cancel(); launchEpisode(it) } }
    fun cancelNextEpisode() { nextEpisodeCancelled = true; nextEpisodeCountdownJob?.cancel(); uiState.update { it.copy(nextEpisodePrompt = null) } }
    private fun launchEpisode(ep: MediaItem) { reportPlayState(stopped = true); handleLaunch(CinemaPlayerLaunchRequest(serverId = ep.serverId, itemId = ep.id, title = ep.name)) }
    fun searchRemoteSubtitles(lang: String) { val c = activeClient ?: return; val id = activeResolvedItemId ?: return; uiState.update { it.copy(isSearchingSubtitles = true) }; scope.launch { uiState.update { it.copy(isSearchingSubtitles = false, remoteSubtitles = CinemaPlayerRemoteOps.searchSubtitles(c, id, lang)) } } }
    fun downloadRemoteSubtitle(subtitleId: String) {
        val c = activeClient ?: return; val id = activeResolvedItemId ?: return; val src = activeMediaSourceId ?: id; val url = activeStreamUrl ?: return
        val before = knownExternalSubIndices
        scope.launch {
            uiState.update { it.copy(remoteSubtitles = emptyList()) }
            val attached = CinemaSubtitleAndQualityOps.downloadAndAttachRemoteSubtitle(client = c, itemId = id, mediaSourceId = src, subtitleId = subtitleId, streamUrl = url, authHeaders = activeAuthHeaders, beforeExternalIndices = before, fetchSidecar = { su, st, h -> sidecarFetcher.fetch(su, st, h) }) { p, d -> attachSubtitleTrack(p, d, select = true) }
            if (attached != null) { knownExternalSubIndices += attached.descriptor.streamIndex; FaserfLogger.i(TAG, "Hot-attached subtitle ${attached.descriptor.title} ($id)") }
        }
    }

    /** Re-resolves playback via [de.faserf.cinemaproto.api.PlaybackApi.resolvePlayback] + `JellyfinDeviceProfile` and reloads cleanly. */
    fun selectQuality(qualityId: String) {
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        val resumeMs = uiState.value.positionMs; val wasPaused = uiState.value.isPaused
        uiState.update { it.copy(activeQualityId = qualityId, isLoading = true) }
        scope.launch {
            val switched = CinemaSubtitleAndQualityOps.reresolveQuality(
                client = client, itemId = itemId, mediaSourceId = activeMediaSourceId,
                qualityId = qualityId, resumePositionMs = resumeMs, title = uiState.value.title,
                headers = activeAuthHeaders, audioStreamIndex = activeAudioStreamIndex,
                subtitleStreamIndex = activeSubtitleStreamIndex, wasPaused = wasPaused,
            )
            if (switched != null) {
                activeMediaSourceId = switched.mediaSourceId; activePlaySessionId = switched.playSessionId
                activeStreamUrl = switched.loadRequest.url
                dispatchLoad(switched.loadRequest)
                uiState.update { it.copy(isLoading = false, activeQualityId = qualityId, fileInfoSummary = switched.fileInfoSummary) }
            } else {
                uiState.update { it.copy(isLoading = false) }
            }
        }
    }

    fun setPaused(paused: Boolean) {
        if (useMedia3Engine) media3Player?.setPaused(paused) else mpvEngine?.setPaused(paused)
        publishDreamPlayback(paused, false)
        if (!suppressPartyBroadcast && WatchPartySessionCoordinator.isConnected) {
            if (paused) WatchPartySessionCoordinator.broadcastPause(uiState.value.positionMs) else WatchPartySessionCoordinator.broadcastPlay(uiState.value.positionMs)
        }
    }
    fun togglePlayPause() { interruptNextEpisodeCountdown(); setPaused(!uiState.value.isPaused) }
    fun seekByMs(deltaMs: Long) { interruptNextEpisodeCountdown(); seekToMs((uiState.value.positionMs + deltaMs).coerceAtLeast(0L)) }
    fun seekToMs(posMs: Long) {
        if (useMedia3Engine) media3Player?.seek(posMs / 1000.0) else mpvEngine?.seek(posMs / 1000.0, exact = false)
        if (!suppressPartyBroadcast && WatchPartySessionCoordinator.isConnected) WatchPartySessionCoordinator.broadcastSeek(posMs)
    }
    fun selectAudio(id: Long) { activeAudioStreamIndex = id.toInt(); if (useMedia3Engine) media3Player?.selectAudioTrack(id) else mpvEngine?.selectAudioTrack(id); persistTracks(audioIdx = id.toInt()) }
    fun selectSubtitle(id: Long?) { activeSubtitleStreamIndex = id?.toInt(); if (useMedia3Engine) media3Player?.selectSubtitleTrack(id) else mpvEngine?.selectSubtitleTrack(id); persistTracks(subIdx = id?.toInt()) }
    fun dismissActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id) }; uiState.update { it.copy(activeSkip = null) } }
    fun executeActiveSkip() { uiState.value.activeSkip?.let { dismissedSkipIds.add(it.segment.id); seekToMs(it.segment.endPositionMs) } }
    fun toggleAmbientGlow() { ambientLightingOrNull()?.toggle()?.let { on -> uiState.update { it.copy(ambientGlowEnabled = on) } } }
    fun playCurrentExternally() { activeStreamUrl?.let { setPaused(true); onLaunchExternal(it, uiState.value.title, settingsStore.current.externalPlayerPackage) } }
    fun updateScrubPreview(previewMs: Long?) {
        val crop = previewMs?.let { CinemaPlayerIntentBuilder.buildTrickplayCrop(activeClient?.transport?.currentBaseUrl, activeTrickplay, it, activeClient?.config?.token) }
        val bifFrame = if (crop == null && previewMs != null) TrickplayTileCrop.fromBifArchive(activeBifArchive, previewMs) else null
        uiState.update { it.copy(scrubPreviewMs = previewMs, trickplayCrop = crop, trickplayUrl = crop?.tileUrl, bifFrame = bifFrame) }
    }
    fun setSpeed(speed: Double) {
        val c = CinemaPlayerStateLogic.clampSpeed(speed)
        if (useMedia3Engine) media3Player?.setSpeed(c) else mpvEngine?.setSpeed(c)
        uiState.update { it.copy(speed = c) }; persistTracks(speed = c)
    }

    fun applyShader(preset: ShaderPreset) {
        val engine = mpvEngine ?: return
        scope.launch {
            val ep = CinemaPlayerMediaLoader.toEngineShaderPreset(preset)
            if (ep != EngineShaderPreset.Off) ambientLightingOrNull()?.offForShader()
            if (::shaderManager.isInitialized) shaderManager.applyPreset(engine, ep)
            uiState.update { it.copy(activeShader = preset) }
        }
    }
    fun adjustAudioOffset(deltaMs: Int) = setAudioOffsetMs(uiState.value.audioOffsetMs + deltaMs)
    fun adjustSubtitleOffset(deltaMs: Int) = setSubtitleOffsetMs(uiState.value.subtitleOffsetMs + deltaMs)
    fun setAudioOffsetMs(rawMs: Int) { val c = CinemaTrackAndSyncHelper.clampOffsetMs(rawMs); mpvEngine?.setAudioDelay(c / 1000.0); syncOffsetStore.saveOffset(true, uiState.value.syncScope, scopeKey(), c); uiState.update { it.copy(audioOffsetMs = c) } }
    fun setSubtitleOffsetMs(rawMs: Int) { val c = CinemaTrackAndSyncHelper.clampOffsetMs(rawMs); mpvEngine?.setSubtitleDelay(c / 1000.0); syncOffsetStore.saveOffset(false, uiState.value.syncScope, scopeKey(), c); uiState.update { it.copy(subtitleOffsetMs = c) } }
    fun setSyncScope(scope: SyncOffsetScope) { uiState.update { it.copy(syncScope = scope) } }
    fun selectSecondarySubtitle(id: Long?) { mpvEngine?.mpv?.selectSecondarySubtitleTrack(id); uiState.update { it.copy(secondarySubtitleId = id) } }
    fun setDeinterlace(enabled: Boolean) { mpvEngine?.mpv?.setDeinterlace(enabled); uiState.update { it.copy(deinterlaceEnabled = enabled) } }
    fun toggleStatsOverlay(enabled: Boolean) { uiState.update { it.copy(statsVisible = enabled) } }
    fun toggleSleepAtEndOfMedia() { sleepJob?.cancel(); uiState.update { it.copy(sleepAtEndOfMedia = !it.sleepAtEndOfMedia, sleepTimerRemainingMin = null, sleepWarningRemainingSec = null) } }
    fun toggleScreenLock(locked: Boolean) { uiState.update { it.copy(screenLocked = locked, isOsdVisible = !locked) } }
    fun markOsdInteraction() { uiState.update { it.copy(osdInteractionSeq = it.osdInteractionSeq + 1L) } }
    private fun scopeKey(): String? = if (uiState.value.syncScope == SyncOffsetScope.SERIES) activeSeriesId else activeResolvedItemId
    fun applyZoom(percent: Int, preset: CinemaZoomPreset) {
        val c = CinemaPlayerStateLogic.clampZoomPercent(percent)
        mpvEngine?.setVideoLayout(VideoLayout(mode = preset.layoutMode, zoom = CinemaPlayerStateLogic.zoomPercentToMpvZoom(c)))
        uiState.update { it.copy(zoomPercent = c, zoomPreset = preset) }
    }
    fun startSleepTimer(minutes: Int?) {
        sleepJob?.cancel()
        if (minutes == null || minutes <= 0) { uiState.update { it.copy(sleepTimerRemainingMin = null, sleepWarningRemainingSec = null) }; return }
        sleepJob = scope.launch {
            var timer = SleepTimerPromptState(remainingSec = minutes * 60L, active = true)
            while (timer.phase != SleepTimerPhase.EXPIRED) {
                val mins = ((timer.remainingSec + 59L) / 60L).toInt().coerceAtLeast(1)
                val warn = if (timer.phase == SleepTimerPhase.WARN_STILL_WATCHING) timer.remainingSec else null
                uiState.update { it.copy(sleepTimerRemainingMin = mins, sleepWarningRemainingSec = warn) }
                delay(1_000L); timer = timer.tick(1L)
            }
            setPaused(true); uiState.update { it.copy(sleepTimerRemainingMin = null, sleepWarningRemainingSec = null) }
        }
    }
    fun buildUniversalHandoffPayload(): UniversalHandoffPayload? = CinemaPlayerExtras.buildUniversalHandoffPayload(activeClient, activeRequest, uiState.value, activeResolvedItemId, activeMediaSourceId, activeStreamUrl, activeAudioStreamIndex, activeSubtitleStreamIndex)
    fun openCastHandoff() = CinemaPlayerExtras.openCastHandoff(coordinator, buildUniversalHandoffPayload(), activeClient, activeRequest, activeResolvedItemId, activeMediaSourceId, activeStreamUrl, uiState.value, activeAudioStreamIndex, activeSubtitleStreamIndex) { setPaused(true) }
    fun startTogetherMode() = CinemaPlayerExtras.startTogetherMode(activeRequest, activeResolvedItemId, uiState.value)
    private fun persistTracks(audioIdx: Int? = null, subIdx: Int? = null, speed: Double? = null) = CinemaSubtitleAndQualityOps.persistTrackChoice(settingsStore, activeClient?.serverId, activeResolvedItemId, activeSeriesId, audioIdx, subIdx, speed)
    private fun startProgressLoop() { progressJob?.cancel(); progressJob = scope.launch { while (true) { delay(10_000L); reportPlayState(stopped = false) } } }
    private fun publishDreamPlayback(isPaused: Boolean, stopped: Boolean) {
        val req = activeRequest ?: return; val st = uiState.value; val id = if (req.isLive && !req.channelId.isNullOrBlank()) req.channelId else activeResolvedItemId
        CinemaDreamPublisher.publish(activeClient?.config?.normalizedBaseUrls?.firstOrNull()?.trimEnd('/').orEmpty(), id, st.title.ifBlank { req.title.orEmpty() }, st.subtitle, req.isLive, st.positionMs, st.durationMs, isPaused, stopped)
    }
    fun reportPlayState(stopped: Boolean) {
        val posMs = uiState.value.positionMs; val durMs = uiState.value.durationMs; val paused = uiState.value.isPaused
        publishDreamPlayback(isPaused = paused, stopped = stopped)
        val req = activeRequest
        if (req != null && !req.localFilePath.isNullOrBlank()) {
            val srvId = req.serverId ?: return; val itemId = req.itemId ?: return
            offlineStore.enqueueWatchedMutation(srvId, itemId, played = if (durMs > 0L && posMs >= (durMs * 0.9).toLong()) true else null, positionMs = posMs); return
        }
        val client = activeClient ?: return; val itemId = activeResolvedItemId ?: return
        scope.launch { CinemaSubtitleAndQualityOps.reportRemotePlayState(client, offlineStore, req?.isLive == true, liveOps.activeChannelId, itemId, activeMediaSourceId ?: itemId, activePlaySessionId, posMs, paused, stopped) }
    }
    fun release() {
        standbyController?.stop(); standbyController = null
        partySyncJob?.cancel(); progressJob?.cancel(); sleepJob?.cancel(); nextEpisodeCountdownJob?.cancel()
        val (liveClient, liveStreamId) = liveOps.snapshotForTeardown()
        val st = uiState.value; val cli = activeClient; val itemId = activeResolvedItemId; val srcId = activeMediaSourceId ?: itemId; val sessId = activePlaySessionId; val isLive = activeRequest?.isLive == true; val chId = liveOps.activeChannelId
        publishDreamPlayback(isPaused = st.isPaused, stopped = true)
        playbackOutputOrNull()?.restore(); mpvEngine?.setListener(null); mpvEngine?.release(); mpvEngine = null; media3Player?.setListener(null); media3Player?.release(); media3Player = null
        val liveSid = liveStreamId?.takeIf { it.isNotBlank() && liveClient != null }
        activeClient = null; activeResolvedItemId = null
        if (liveSid == null && (cli == null || itemId == null)) { coordinator.close(); return }
        val teardownScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        teardownScope.launch { try { kotlinx.coroutines.withTimeoutOrNull(5_000L) {
            if (liveClient != null && liveSid != null) launch { try { liveOps.closeActiveStreamSuspend(liveClient, liveSid) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { FaserfLogger.w(TAG, "Live teardown failed", e) } }
            if (cli != null && itemId != null) launch { try { CinemaSubtitleAndQualityOps.reportRemotePlayState(cli, offlineStore, isLive, chId, itemId, srcId ?: itemId, sessId, st.positionMs, st.isPaused, true) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { FaserfLogger.w(TAG, "Stop report failed", e) } }
        } } finally { teardownScope.coroutineContext[kotlinx.coroutines.Job]?.cancel(); coordinator.close() } }
    }
    companion object { private const val TAG = "CinemaPlayerController" }
}
