// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.media.AudioManager
import android.media.audiofx.LoudnessEnhancer
import android.net.Uri
import android.os.Build
import android.view.SurfaceView
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.common.text.CueGroup
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector
import de.faserf.cinema.engine.AmbientLightingController
import de.faserf.cinema.engine.CinemaEngineConfig
import de.faserf.cinema.engine.CinemaMpvEngine
import de.faserf.cinema.engine.CinemaPlaybackOutput
import de.faserf.cinema.engine.ShaderPresetManager
import de.faserf.cinema.engine.mpv.LoadRequest
import de.faserf.cinema.engine.mpv.MpvVideoView
import de.faserf.cinema.engine.mpv.PlayerEngineListener
import de.faserf.cinema.engine.mpv.VideoLayout
import de.faserf.designsystem.tv.TvDisplayQualityBridge
import de.faserf.designsystem.tv.TvPipConfig
import de.faserf.designsystem.tv.TvPipController
import de.faserf.designsystem.tv.TvPipMode
import de.faserf.designsystem.tv.selectBestDisplayMode
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.mediacore.engine.TvSpatialAudioBridge
import de.faserf.videoengine.SponsorAction
import de.faserf.videoengine.VideoAudioTrack
import de.faserf.videoengine.VideoCaptionTrack
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoPlayerEngineMode
import de.faserf.videoengine.enhancements.SponsorBlockClient
import de.faserf.videohub.R
import de.faserf.videohub.VideoHubController
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubPolicyHelper
import de.faserf.videohub.VideoHubUiState
import de.faserf.videohub.player.VideoPlayerMedia3Binding.tvPlayerDpadKeys
import de.faserf.videohub.service.VideoPlaybackService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.charset.StandardCharsets

/** Adaptive Dual-Engine Video Player (Media3 ExoPlayer default + optional libmpv). */
@OptIn(UnstableApi::class)
@Composable
fun NativeVideoPlayerScreen(
    controller: VideoHubController,
    state: VideoHubUiState,
    bundle: VideoPlaybackBundle,
    isTv: Boolean,
    onBack: () -> Unit,
    onMinimize: ((positionMs: Long) -> Unit)? = null,
    onVideoEnded: (() -> Unit)? = null,
    onPlayAudioOnly: ((videoId: String, title: String, streamUrl: String) -> Unit)? = null,
    onSwitchToMusic: ((videoId: String, positionMs: Long, handoffUri: String) -> Unit)? = null,
    onOpenChannel: ((channelId: String, channelName: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    handleBack: Boolean = true,
) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val audioManager = remember(context) { context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager }
    val scope = rememberCoroutineScope()
    val settings = state.videoSettings
    val useLibMpv = settings.playerEngine == VideoPlayerEngineMode.LIBMPV

    var activeBundle by remember(bundle.videoId) { mutableStateOf(bundle) }
    var urlRecoveryAttempts by remember(bundle.videoId) { mutableIntStateOf(0) }
    var playbackErrorActive by remember(bundle.videoId) { mutableStateOf(false) }
    var isPlaying by remember { mutableStateOf(true) }
    var playWhenReadyState by remember { mutableStateOf(true) }
    var positionMs by remember(bundle.videoId) { mutableLongStateOf(state.activePositionMs.takeIf { it > 0L } ?: (state.activeStartSeconds * 1000L)) }
    val startPositionMs = remember(bundle.videoId) { state.activePositionMs.takeIf { it > 0L } ?: (state.activeStartSeconds * 1000L) }
    var durationMs by remember(bundle.videoId) { mutableLongStateOf(activeBundle.durationSec.coerceAtLeast(0L) * 1000L) }
    var videoWidth by remember { mutableIntStateOf(0) }
    var videoHeight by remember { mutableIntStateOf(0) }
    var showControls by remember { mutableStateOf(true) }
    var showEnhancements by remember { mutableStateOf(false) }
    var scrubPreviewMs by remember { mutableStateOf<Long?>(null) }
    var zoomMode by remember { mutableStateOf(VideoZoomMode.FIT) }; val zoomToFill = zoomMode != VideoZoomMode.FIT
    var drcNormalization by remember { mutableStateOf(false) }
    var volumeBoostDb by remember { mutableIntStateOf(0) }
    var loopEnabled by remember { mutableStateOf(false) }
    var abStartMs by remember { mutableStateOf<Long?>(null) }; var abEndMs by remember { mutableStateOf<Long?>(null) }
    var sleepRemainingMin by remember { mutableStateOf<Int?>(null) }; var sleepAtEndOfVideo by remember { mutableStateOf(false) }
    var oledDimAlpha by remember { mutableFloatStateOf(0f) }; var audioDelayMs by remember(bundle.videoId) { mutableLongStateOf(0L) }; var upNextCountdownSec by remember(bundle.videoId) { mutableStateOf<Int?>(null) }
    var floatingLiveChat by remember(bundle.videoId) { mutableStateOf(false) }
    var holdSpeedBoost by remember { mutableFloatStateOf(1.0f) }; var whitelistVersion by remember { mutableIntStateOf(0) }
    var translateToLang by remember { mutableStateOf("") }; var lastTranslateToLang by remember(bundle.videoId) { mutableStateOf("") }
    var transcriptCues by remember(bundle.videoId) { mutableStateOf<List<TranscriptCue>>(emptyList()) }
    var selectedAudioTrack by remember(bundle.videoId) { mutableStateOf<VideoAudioTrack?>(VideoStreamSelector.selectPreferredAudioTrack(activeBundle, settings, runCatching { TvSpatialAudioBridge.probe(context).tier }.getOrNull())) }
    var selectedCaption by remember(bundle.videoId) { mutableStateOf<VideoCaptionTrack?>(null) }
    val skippedUuids = remember(bundle.videoId) { mutableSetOf<String>() }; var lastSkipOriginMs by remember(bundle.videoId) { mutableStateOf<Long?>(null) }
    var gestureHudText by remember { mutableStateOf<String?>(null) }; var loadedSourcePlan by remember(bundle.videoId) { mutableStateOf<VideoSourcePlan?>(null) }
    var media3SurfaceView by remember { mutableStateOf<SurfaceView?>(null) }; var media3CueLines by remember(bundle.videoId) { mutableStateOf<List<String>>(emptyList()) }
    var isBufferingState by remember(bundle.videoId) { mutableStateOf(false) }; var lastInteractionSeq by remember { mutableIntStateOf(0) }
    val stallWatchdog = remember(bundle.videoId) { VideoBufferingStallWatchdog(15_000L) }; val refreshInFlight = remember(bundle.videoId) { java.util.concurrent.atomic.AtomicBoolean(false) }; var loudnessEnhancer by remember { mutableStateOf<LoudnessEnhancer?>(null) }

    val sourcePlan = remember(activeBundle, settings.maxResolution, settings.preferredCodec, selectedAudioTrack) { VideoStreamSelector.selectSourcePlan(activeBundle, settings, selectedAudioTrack) }
    val mpdCacheFile = remember(activeBundle.videoId, activeBundle.dashManifestXml) {
        if (activeBundle.dashManifestXml.isNotBlank() && activeBundle.dashManifestXml.contains("<MPD")) File(context.cacheDir, "dash_${activeBundle.videoId.filter { it.isLetterOrDigit() || it == '_' || it == '-' }}.mpd") else null
    }
    val primaryUrl = remember(sourcePlan, activeBundle, mpdCacheFile) {
        when (sourcePlan) { is VideoSourcePlan.Hls -> sourcePlan.manifestUrl; is VideoSourcePlan.Progressive -> sourcePlan.url; is VideoSourcePlan.MergingAdaptive -> sourcePlan.video.url; is VideoSourcePlan.SyntheticDash -> mpdCacheFile?.toURI()?.toString() ?: activeBundle.hlsManifestUrl; VideoSourcePlan.None -> activeBundle.hlsManifestUrl }
    }
    val trackSelector = remember { DefaultTrackSelector(context) }
    val exoPlayer = remember(useLibMpv) {
        if (useLibMpv) null else ExoPlayer.Builder(context).setRenderersFactory(DefaultRenderersFactory(context).setEnableDecoderFallback(true)).setLoadControl(VideoLoadControlFactory.create(VideoBufferPreset.MEDIUM)).setTrackSelector(trackSelector).setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true).setHandleAudioBecomingNoisy(true).build()
    }
    val mpvEngine = remember(useLibMpv) { if (!useLibMpv) null else CinemaMpvEngine(context, CinemaEngineConfig(hdrEnabled = settings.forceHdr, matchFrameRate = settings.afrEnabled, ambientLightingEnabled = settings.ambientGlow), isTv) }
    fun seekToMs(targetMs: Long) { val c = targetMs.coerceAtLeast(0L).let { if (durationMs > 0L) it.coerceAtMost(durationMs) else it }; positionMs = c; exoPlayer?.seekTo(c); mpvEngine?.seek(c / 1000.0, exact = true) }
    fun togglePlayPause() { if (exoPlayer != null) { if (exoPlayer.isPlaying) exoPlayer.pause() else exoPlayer.play() } else mpvEngine?.setPaused(isPlaying) }
    val enterPip: (() -> Unit)? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && activity != null) { { if (TvPipController.enterPip(activity, TvPipConfig(16, 9, settings.pipAutoEnter, true, activeBundle.title, isPlaying)) == TvPipMode.IN_APP_CORNER_DOCK) onMinimize?.invoke(positionMs) } } else null
    val listenInMusic: () -> Unit = {
        val uri = VideoStreamSelector.buildMusicHandoffUri(activeBundle.videoId, positionMs, activeBundle.title, state.queue.mapNotNull { it.videoId.ifBlank { it.id }.takeIf(String::isNotBlank) })
        if (onSwitchToMusic != null) onSwitchToMusic(activeBundle.videoId, positionMs, uri)
        else runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri)).setPackage(context.packageName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure { onPlayAudioOnly?.invoke(activeBundle.videoId, activeBundle.title, selectedAudioTrack?.url.orEmpty().ifBlank { primaryUrl }) }
    }

    val backState = rememberPredictiveBackScrubState(enabled = showEnhancements || state.showQuickDrawer || state.activeSocialSheet != null || handleBack) {
        when { showEnhancements -> showEnhancements = false; state.showQuickDrawer -> controller.setShowQuickDrawer(false); state.activeSocialSheet != null -> controller.setActiveSocialSheet(null); isPlaying && onMinimize != null -> onMinimize(positionMs); !isTv && isPlaying && enterPip != null -> enterPip(); else -> onBack() }
    }
    LaunchedEffect(showControls, isPlaying, lastInteractionSeq, state.showQuickDrawer, showEnhancements, state.activeSocialSheet != null) { if (showControls && isPlaying && !state.showQuickDrawer && !showEnhancements && state.activeSocialSheet == null) { delay(if (isTv) 4_000L else 3_500L); showControls = false } }
    LaunchedEffect(exoPlayer, selectedAudioTrack, selectedCaption, settings.maxResolution, settings.preferredCodec) {
        if (exoPlayer != null) VideoPlayerMedia3Binding.applyTrackSelectorParameters(trackSelector, settings, selectedAudioTrack, selectedCaption)
    }
    LaunchedEffect(exoPlayer, activeBundle.videoId, sourcePlan, activeBundle, translateToLang) {
        val player = exoPlayer ?: return@LaunchedEffect
        val recoveredReload = loadedSourcePlan != null && activeBundle !== bundle && urlRecoveryAttempts > 0
        val translateChanged = translateToLang != lastTranslateToLang
        if (!recoveredReload && loadedSourcePlan != null && !VideoStreamSelector.requiresSourceReload(loadedSourcePlan, sourcePlan) && !translateChanged) return@LaunchedEffect
        val cfgNow = de.faserf.common.EcosystemConfigStore.get(context).current
        if (mpdCacheFile != null) withContext(Dispatchers.IO) { mpdCacheFile.writeText(activeBundle.dashManifestXml, StandardCharsets.UTF_8) }
        val mediaSrc = VideoPlayerMedia3Binding.buildMediaSource(context, activeBundle, sourcePlan, mpdCacheFile, selectedCaption, translateToLang, cfgNow.mediaHubUrl, cfgNow.mediaHubToken) ?: return@LaunchedEffect
        val resumeAt = positionMs.takeIf { it > 0L } ?: player.currentPosition.takeIf { it > 0L } ?: (state.activeStartSeconds * 1000L)
        loadedSourcePlan = sourcePlan; lastTranslateToLang = translateToLang; playbackErrorActive = false
        player.setMediaSource(mediaSrc, resumeAt); player.prepare(); player.playWhenReady = isPlaying
        VideoPlaybackService.updateMediaMetadata(player, activeBundle.title, activeBundle.channelName, activeBundle.thumbnailUrl)
    }

    LaunchedEffect(exoPlayer, mpvEngine, settings.defaultSpeed, settings.pitchLock, holdSpeedBoost) {
        val spd = (settings.defaultSpeed * holdSpeedBoost).coerceIn(0.25f, 4.0f)
        exoPlayer?.playbackParameters = PlaybackParameters(spd, if (settings.pitchLock) 1.0f else spd)
        mpvEngine?.setSpeed(spd.toDouble())
    }
    LaunchedEffect(exoPlayer, loopEnabled) { exoPlayer?.repeatMode = if (loopEnabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF }
    LaunchedEffect(mpvEngine, audioDelayMs) { mpvEngine?.setAudioDelay(VideoPlayerP2Helpers.clampAudioDelayMs(audioDelayMs) / 1000.0) }
    LaunchedEffect(exoPlayer, mpvEngine, zoomToFill) {
        exoPlayer?.videoScalingMode = if (zoomToFill) C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING else C.VIDEO_SCALING_MODE_SCALE_TO_FIT
        mpvEngine?.setVideoLayout(VideoLayout(mode = if (zoomToFill) VideoLayout.Mode.FILL else VideoLayout.Mode.FIT))
    }
    LaunchedEffect(exoPlayer, mpvEngine, drcNormalization, volumeBoostDb) {
        mpvEngine?.setAudioNormalization(drcNormalization); mpvEngine?.setCenterChannelBoost(volumeBoostDb.toDouble())
        exoPlayer?.let { p -> loudnessEnhancer = VideoMedia3HardwareHelper.updateLoudnessEnhancer(p.audioSessionId, volumeBoostDb, drcNormalization, loudnessEnhancer) }
    }
    LaunchedEffect(activity, settings.pipAutoEnter, isPlaying) { VideoMedia3HardwareHelper.configureAutoPip(activity, settings.pipAutoEnter, isPlaying) }
    LaunchedEffect(activity, settings.forceHdr, activeBundle.videoStreams) {
        val hdrActive = settings.forceHdr || activeBundle.videoStreams.any { it.isHdr }
        VideoMedia3HardwareHelper.applyWindowHdrMode(activity?.window, hdrActive)
        if (activity != null) {
            if (hdrActive) Android18PlatformCompat.enableUltraHdrIfSupported(activity.window)
            val mqCaps = runCatching { TvDisplayQualityBridge.probe(activity) }.getOrNull()
            if (mqCaps?.mediaQualityServiceAvailable == true) {
                TvDisplayQualityBridge.selectMediaQualityProfile(activity, if (hdrActive) "HDR" else "Standard")
            }
        }
    }
    LaunchedEffect(media3SurfaceView, settings.afrEnabled, exoPlayer?.videoFormat?.frameRate) {
        val targetFps = exoPlayer?.videoFormat?.frameRate ?: activeBundle.bestAdaptiveVideo?.fps?.toFloat() ?: 0f
        VideoMedia3HardwareHelper.applyMedia3FrameRate(media3SurfaceView?.holder?.surface, targetFps, settings.afrEnabled)
        if (settings.afrEnabled && targetFps > 1f && activity != null) {
            runCatching {
                selectBestDisplayMode(TvDisplayQualityBridge.probe(activity).availableModes, targetFps, preferSeamless = true)?.let { best ->
                    val attrs = activity.window.attributes
                    if (attrs.preferredDisplayModeId != best.modeId) { attrs.preferredDisplayModeId = best.modeId; activity.window.attributes = attrs }
                }
            }
        }
    }
    LaunchedEffect(mpvEngine, selectedCaption, translateToLang) {
        val mpv = mpvEngine ?: return@LaunchedEffect
        val cap = selectedCaption
        if (cap == null) mpv.selectSubtitleTrack(null)
        else VideoStreamSelector.normalizeCaptionUrl(cap, translateToLang).takeIf { it.isNotBlank() }?.let { mpv.addExternalSubtitle(it, cap.name, cap.languageCode, select = true) }
    }
    LaunchedEffect(state.activeSocialSheet, selectedCaption, translateToLang, activeBundle.captions) {
        if (state.activeSocialSheet == VideoSocialTab.TRANSCRIPT) {
            (selectedCaption ?: activeBundle.captions.firstOrNull())?.let { transcriptCues = TranscriptParser.fetchTranscript(it, translateToLang) }
        }
    }
    LaunchedEffect(state.activeSocialSheet, floatingLiveChat, isPlaying) { if (state.activeSocialSheet == VideoSocialTab.LIVE_CHAT || (floatingLiveChat && isPlaying)) while (true) { controller.loadLiveChat(); delay(4_000L) } }
    LaunchedEffect(sleepRemainingMin) {
        val mins = sleepRemainingMin ?: return@LaunchedEffect
        if (mins <= 0) { exoPlayer?.pause(); mpvEngine?.setPaused(true); isPlaying = false; sleepRemainingMin = null; return@LaunchedEffect }
        delay(60_000L); sleepRemainingMin = mins - 1
    }
    DisposableEffect(mpvEngine) { onDispose { mpvEngine?.release() } }
    val latestBundle by rememberUpdatedState(activeBundle); val latestPos by rememberUpdatedState(positionMs); val latestDur by rememberUpdatedState(durationMs); val latestIncog by rememberUpdatedState(state.incognitoMode)
    val latestStartPos by rememberUpdatedState(startPositionMs); val latestSleep by rememberUpdatedState(sleepAtEndOfVideo); val latestLoop by rememberUpdatedState(loopEnabled); val latestQueue by rememberUpdatedState(state.queue); val latestOnEnded by rememberUpdatedState(onVideoEnded); val latestFinish by rememberUpdatedState(state.activeFinishOnEnded)
    DisposableEffect(mpvEngine, primaryUrl, selectedAudioTrack) {
        val mpv = mpvEngine ?: return@DisposableEffect onDispose {}
        val ambient = AmbientLightingController(mpv, ShaderPresetManager.forAndroid(context).shaderFiles, { on -> controller.updateSettings { it.copy(ambientGlow = on) } }, scope).apply { saved = settings.ambientGlow }
        val output = CinemaPlaybackOutput(context, mpv.mpv, window = { activity?.window })
        mpv.setListener(PlayerEngineListener { s ->
            isPlaying = !s.paused && s.loaded; positionMs = (s.positionSeconds * 1000.0).toLong()
            if (s.durationSeconds > 0.0) durationMs = (s.durationSeconds * 1000.0).toLong()
            s.video?.let { v -> videoWidth = v.width; videoHeight = v.height; ambient.onFirstFrame() }
            if (s.error != null) {
                isPlaying = false
                controller.setActiveSponsorNotice("Video error: ${s.error}")
            }
            if (s.eof) when {
                latestSleep -> { mpv.setPaused(true); isPlaying = false; sleepAtEndOfVideo = false }
                latestLoop -> seekToMs(0L)
                latestQueue.isNotEmpty() -> upNextCountdownSec = VideoAutoplayCountdown.DEFAULT_TOTAL_SEC
                latestFinish -> latestOnEnded?.invoke()
            }
        })
        if (primaryUrl.isNotBlank()) {
            val opts = VideoStreamSelector.buildMpvLoadOptions(sourcePlan, selectedAudioTrack, selectedCaption, activeBundle.captions, translateToLang, drcNormalization, volumeBoostDb)
            mpv.load(LoadRequest(primaryUrl, activeBundle.title, (positionMs / 1000.0).coerceAtLeast(0.0), options = opts))
        }
        onDispose { ambient.suspend(); output.restore() }
    }
    DisposableEffect(exoPlayer, activeBundle.videoId, activeBundle.sponsorSegments, settings.sponsorBlockEnabled, settings.sponsorPolicy, whitelistVersion) {
        val p = exoPlayer ?: return@DisposableEffect onDispose {}
        val whitelisted = controller.sponsorWhitelist.isWhitelisted(activeBundle.channelId, activeBundle.channelName)
        val msgs = if (settings.sponsorBlockEnabled && !whitelisted) VideoPlayerSessionHelper.scheduleSponsorBlockMessages(
            player = p, segments = activeBundle.sponsorSegments, policy = settings.sponsorPolicy, skippedUuids = skippedUuids,
            onAutoSkip = { seg, origin -> lastSkipOriginMs = origin; controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_skipped, context.getString(sponsorCategoryLabelRes(seg.category)))) },
            onToast = { seg -> controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_notice, context.getString(sponsorCategoryLabelRes(seg.category)))) },
        ) else emptyList()
        onDispose { VideoPlayerSessionHelper.cancelSponsorMessages(msgs) }
    }
    DisposableEffect(exoPlayer) {
        val player = exoPlayer ?: return@DisposableEffect onDispose {}
        onDispose {
            val finalPosMs = runCatching { player.currentPosition }.getOrDefault(0L).coerceAtLeast(latestPos)
            CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { VideoPlayerSessionHelper.reportWatchTimeSafely(controller, latestBundle, finalPosMs, latestStartPos, latestDur, "paused", latestIncog) }
            VideoMedia3HardwareHelper.applyWindowHdrMode(activity?.window, false); runCatching { loudnessEnhancer?.release() }; loudnessEnhancer = null; VideoPlaybackService.detachPlayer(context, player, releasing = true); player.release()
        }
    }
    DisposableEffect(exoPlayer, settings.backgroundAudioEnabled) {
        val player = exoPlayer ?: return@DisposableEffect onDispose {}
        VideoPlaybackService.attachPlayer(context, player, settings.backgroundAudioEnabled)
        val listener = object : Player.Listener {
            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) { playWhenReadyState = playWhenReady }
            override fun onIsPlayingChanged(playing: Boolean) { isPlaying = playing; if (!playing && player.playbackState != Player.STATE_BUFFERING) scope.launch { VideoPlayerSessionHelper.reportWatchTimeSafely(controller, latestBundle, player.currentPosition, latestStartPos, latestDur, "paused", latestIncog) } }
            override fun onPlaybackStateChanged(playbackState: Int) {
                isBufferingState = playbackState == Player.STATE_BUFFERING
                if (playbackState == Player.STATE_ENDED) {
                    scope.launch { VideoPlayerSessionHelper.reportWatchTimeSafely(controller, latestBundle, latestDur, latestStartPos, latestDur, "ended", latestIncog) }
                    if (latestSleep) { player.pause(); isPlaying = false; sleepAtEndOfVideo = false }
                    else if (!latestLoop && latestQueue.isNotEmpty()) upNextCountdownSec = VideoAutoplayCountdown.DEFAULT_TOTAL_SEC
                    else if (!latestLoop) latestOnEnded?.invoke()
                }
            }
            override fun onCues(cueGroup: CueGroup) { media3CueLines = cueGroup.cues.mapNotNull { it.text?.toString() } }
            override fun onVideoSizeChanged(size: VideoSize) { videoWidth = size.width; videoHeight = size.height }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                val resumePos = player.currentPosition.takeIf { it > 0L } ?: positionMs
                if (VideoHubPolicyHelper.isUrlExpiryPlaybackError(error) && urlRecoveryAttempts < VideoPlayerSessionHelper.MAX_URL_RECOVERY_ATTEMPTS) {
                    val attempt = urlRecoveryAttempts++; positionMs = resumePos
                    scope.launch {
                        val ref = VideoPlayerSessionHelper.recoverExpiredUrl(controller, activeBundle.videoId, settings, attempt)
                        if (ref != null) { activeBundle = ref; loadedSourcePlan = null; controller.setActiveSponsorNotice("Refreshing stream…") }
                        else { isPlaying = false; playbackErrorActive = true; controller.recordNativePlaybackFailure(); controller.setActiveSponsorNotice("Playback error: ${error.errorCodeName}") }
                    }
                } else { isPlaying = false; playbackErrorActive = true; controller.recordNativePlaybackFailure(); controller.setActiveSponsorNotice("Playback error: ${error.errorCodeName}") }
            }
        }
        player.addListener(listener); onDispose { player.removeListener(listener) }
    }

    LaunchedEffect(activeBundle.videoId, primaryUrl, activeBundle.sponsorSegments, settings.sponsorBlockEnabled, settings.sponsorPolicy, exoPlayer, mpvEngine, whitelistVersion, abStartMs, abEndMs, isPlaying, isBufferingState, playWhenReadyState) {
        while (true) {
            if (!isPlaying && !isBufferingState && mpvEngine == null) { delay(500L); continue }
            exoPlayer?.let { positionMs = it.currentPosition.coerceAtLeast(0L); if (it.duration > 0L) durationMs = it.duration }
            val shouldRefreshStall = stallWatchdog.onState(isBufferingState, if (exoPlayer != null) playWhenReadyState else isPlaying, android.os.SystemClock.uptimeMillis())
            val shouldRefreshExpiry = isPlaying && VideoStreamExpiryMonitor.shouldRefreshSoon(primaryUrl, System.currentTimeMillis() / 1000L)
            if ((shouldRefreshStall || shouldRefreshExpiry) && urlRecoveryAttempts < VideoPlayerSessionHelper.MAX_URL_RECOVERY_ATTEMPTS && refreshInFlight.compareAndSet(false, true)) {
                val attempt = urlRecoveryAttempts++; val reqVideoId = activeBundle.videoId
                scope.launch {
                    try {
                        VideoPlayerSessionHelper.recoverExpiredUrl(controller, reqVideoId, settings, attempt)?.let {
                            if (activeBundle.videoId == reqVideoId) { activeBundle = it; loadedSourcePlan = null }
                        }
                    } finally { refreshInFlight.set(false) }
                }
            }
            if (isPlaying) {
                controller.updatePlaybackPosition(positionMs)
                val a = abStartMs; val b = abEndMs
                if (a != null && b != null && b > a && positionMs >= b) seekToMs(a)
                if (mpvEngine != null && settings.sponsorBlockEnabled && !controller.sponsorWhitelist.isWhitelisted(activeBundle.channelId, activeBundle.channelName) && activeBundle.sponsorSegments.isNotEmpty()) {
                    val active = SponsorBlockClient.findActiveSegment(activeBundle.sponsorSegments, positionMs / 1000.0, settings.sponsorPolicy)
                    if (active != null && skippedUuids.add(active.first.uuid)) {
                        val (seg, action) = active; val label = context.getString(sponsorCategoryLabelRes(seg.category))
                        if (action == SponsorAction.AUTO_SKIP) { lastSkipOriginMs = positionMs; seekToMs((seg.endSec * 1000.0).toLong()); controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_skipped, label)) }
                        else if (action == SponsorAction.TOAST) controller.setActiveSponsorNotice(context.getString(R.string.video_sponsorblock_notice, label))
                    }
                }
            }
            delay(250L)
        }
    }
    LaunchedEffect(state.activeSponsorNotice) { if (!state.activeSponsorNotice.isNullOrBlank()) { delay(4500L); controller.setActiveSponsorNotice(null) } }
    LaunchedEffect(gestureHudText) { if (!gestureHudText.isNullOrBlank() && holdSpeedBoost <= 1f) { delay(900L); gestureHudText = null } }
    LaunchedEffect(upNextCountdownSec) {
        val sec = upNextCountdownSec ?: return@LaunchedEffect
        if (sec <= 0) { upNextCountdownSec = null; if (state.queue.isNotEmpty()) controller.playNextInQueue() }
        else { delay(1_000L); if (upNextCountdownSec == sec) upNextCountdownSec = sec - 1 }
    }

    val loopBadge = when {
        abStartMs != null && abEndMs != null -> "A-B"; loopEnabled -> "Loop"; sleepAtEndOfVideo -> "End"
        sleepRemainingMin != null -> "${sleepRemainingMin}m"; holdSpeedBoost > 1f -> stringResource(R.string.video_hold_2x); else -> null
    }
    val audioHandoff: (() -> Unit)? = onPlayAudioOnly?.let { cb -> { cb(activeBundle.videoId, activeBundle.title, selectedAudioTrack?.url.orEmpty().ifBlank { primaryUrl }) } }
    val channelOpener: (() -> Unit)? = if (onOpenChannel != null && activeBundle.channelId.isNotBlank()) { { onOpenChannel(activeBundle.channelId, activeBundle.channelName) } } else null

    PredictiveLayerPeekContainer(backState.progress, backState.swipeEdge, modifier, de.faserf.designsystem.dpad.rememberIsReducedMotion()) {
    Box(
        modifier = Modifier.fillMaxSize()
            .background(if (!useLibMpv && settings.ambientGlow) Brush.radialGradient(listOf(VideoHubDesign.AccentBrand.copy(alpha = 0.24f), Color.Black)) else Brush.verticalGradient(listOf(Color.Black, Color.Black)))
            .focusable()
            .tvPlayerDpadKeys(isTv, state.showQuickDrawer || showEnhancements || state.activeSocialSheet != null, showControls, durationMs, ::togglePlayPause, { seekToMs(positionMs + it) }, { pct, target -> seekToMs(target); gestureHudText = "${pct}%" }, { showControls = !showControls }, { showControls = true }, { controller.setShowQuickDrawer(!state.showQuickDrawer) })
            .pointerInput(settings.touchGesturesEnabled, isTv) {
                detectTapGestures(
                    onTap = { showControls = !showControls },
                    onPress = {
                        if (!isTv) {
                            val boostJob = scope.launch { delay(320L); holdSpeedBoost = 2f; gestureHudText = context.getString(R.string.video_hold_2x) }
                            tryAwaitRelease(); boostJob.cancel()
                            if (holdSpeedBoost > 1f) { holdSpeedBoost = 1f; gestureHudText = null }
                        }
                    },
                    onDoubleTap = { off ->
                        if (settings.touchGesturesEnabled && !isTv) {
                            val d = if (off.x < size.width / 2f) -10_000L else 10_000L
                            seekToMs(positionMs + d); gestureHudText = context.getString(R.string.video_gesture_seek, if (d > 0) "+10s" else "-10s")
                        }
                    },
                )
            }
            .pointerInput(settings.touchGesturesEnabled, isTv) {
                if (!settings.touchGesturesEnabled || isTv) return@pointerInput
                var lockedAxis = PlayerDragGestureAxis.NONE; var startX = 0f; var startY = 0f
                detectDragGestures(
                    onDragStart = { off -> lockedAxis = PlayerDragGestureAxis.NONE; startX = off.x; startY = off.y },
                    onDragEnd = { lockedAxis = PlayerDragGestureAxis.NONE },
                    onDragCancel = { lockedAxis = PlayerDragGestureAxis.NONE },
                    onDrag = { change, drag ->
                        if (lockedAxis == PlayerDragGestureAxis.NONE) lockedAxis = VideoPlayerGestureZones.classifyDragAxis(startX, startY, drag.x, drag.y, size.width.toFloat(), size.height.toFloat())
                        if (lockedAxis == PlayerDragGestureAxis.NONE) return@detectDragGestures
                        change.consume()
                        VideoPlayerMedia3Binding.applyDragDelta(lockedAxis, drag.x, drag.y, context, activity, audioManager, positionMs, ::seekToMs) { gestureHudText = it }
                    },
                )
            },
    ) {
        when {
            useLibMpv && mpvEngine != null -> AndroidView(factory = { MpvVideoView(it).also(mpvEngine::attach) }, onRelease = { mpvEngine.detach(it) }, modifier = Modifier.fillMaxSize())
            exoPlayer != null -> {
                AndroidView(
                    factory = { SurfaceView(it).also { sv -> media3SurfaceView = sv; exoPlayer.setVideoSurfaceView(sv) } },
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        val tf = VideoZoomMath.computeScale(zoomMode, videoWidth, videoHeight, size.width.toInt(), size.height.toInt())
                        scaleX = tf.scaleX; scaleY = tf.scaleY
                    },
                )
                VideoSubtitleOverlay(cueLines = media3CueLines, controlsVisible = showControls, isTv = isTv)
            }
            else -> Text(stringResource(R.string.video_resolving_stream), color = Color.White, fontSize = 14.sp, modifier = Modifier.align(Alignment.Center))
        }
        VideoOledDimScrim(alpha = oledDimAlpha)
        VideoFloatingLiveChatOverlay(state.liveChat, floatingLiveChat && state.activeSocialSheet == null, Modifier.align(Alignment.CenterStart))

        VideoPlayerOverlay(
            bundle = activeBundle, engineLabel = stringResource(if (useLibMpv) R.string.video_libmpv_active else R.string.video_engine_media3),
            videoWidth = videoWidth, videoHeight = videoHeight, isPlaying = isPlaying, positionMs = positionMs, durationMs = durationMs,
            showControls = showControls, zoomToFill = zoomToFill, sponsorNotice = state.activeSponsorNotice, canUndoSkip = lastSkipOriginMs != null,
            gestureHudText = gestureHudText, showStats = settings.statsForNerds,
            onBack = { if (showControls && isTv) showControls = false else if (isPlaying && onMinimize != null) onMinimize(positionMs) else onBack() },
            onTogglePlayPause = { lastInteractionSeq++; togglePlayPause() }, onSeekToMs = { lastInteractionSeq++; seekToMs(it) }, onSeekRelativeMs = { lastInteractionSeq++; seekToMs(positionMs + it) },
            onSkipNext = if (state.queue.isNotEmpty()) { { scope.launch { controller.playNextInQueue() } } } else null,
            onToggleZoomFill = { zoomMode = if (zoomMode == VideoZoomMode.FIT) VideoZoomMode.FILL_CROP else VideoZoomMode.FIT }, onJumpToHighlight = ::seekToMs,
            onUndoSkip = { lastSkipOriginMs?.let(::seekToMs); lastSkipOriginMs = null; controller.setActiveSponsorNotice(null) },
            onOpenQuickDrawer = { controller.setShowQuickDrawer(true) }, onOpenSocialSheet = { controller.setActiveSocialSheet(VideoSocialTab.CHAPTERS) },
            onOpenEnhancements = { showEnhancements = true }, onOpenChannel = channelOpener,
            onEnterPip = enterPip, onAudioOnlyHandoff = audioHandoff, onListenInMusic = listenInMusic,
            onCastHandoff = { de.faserf.videohub.VideoHubHandoffHelper.dispatchFromSnapshot(de.faserf.videohub.VideoHubNowPlaying(title = activeBundle.title, channelName = activeBundle.channelName, artworkUrl = activeBundle.thumbnailUrl, positionMs = positionMs, durationMs = durationMs, isPlaying = isPlaying, videoId = activeBundle.videoId, streamUrl = primaryUrl.ifBlank { "https://www.youtube.com/watch?v=${activeBundle.videoId}" }), settings.sponsorBlockEnabled) },
            onOpenEmergencyPwa = controller::openEmergencyPwa, showEmergencyFallbackAction = playbackErrorActive || state.suggestEmergencyPwa,
            scrubPreviewMs = scrubPreviewMs, onScrubPreviewChanged = { scrubPreviewMs = it }, loopBadgeText = loopBadge,
        )

        if (state.showQuickDrawer) {
            VideoPlayerQuickDrawer(
                settings = settings, audioTracks = activeBundle.audioTracks, captionTracks = activeBundle.captions,
                selectedAudioTrackId = selectedAudioTrack?.id, selectedCaptionLang = selectedCaption?.languageCode,
                translateToLang = translateToLang, zoomToFill = zoomToFill, drcNormalization = drcNormalization, volumeBoostDb = volumeBoostDb,
                floatingLiveChat = floatingLiveChat, onToggleFloatingLiveChat = { floatingLiveChat = it },
                onUpdateSettings = { controller.updateSettings(it) }, onSelectAudioTrack = { selectedAudioTrack = it },
                onSelectCaption = { selectedCaption = it }, onSelectTranslateLang = { translateToLang = it },
                onToggleZoomFill = { zoomMode = if (it) VideoZoomMode.FILL_CROP else VideoZoomMode.FIT }, onToggleDrcNormalization = { drcNormalization = it }, onSelectVolumeBoostDb = { volumeBoostDb = it },
                onAddBookmark = { controller.addBookmark(activeBundle.videoId, activeBundle.title, positionMs); controller.setActiveSponsorNotice(context.getString(R.string.video_bookmark_added)) },
                onAudioOnlyHandoff = audioHandoff, onDismiss = { controller.setShowQuickDrawer(false) }, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        if (showEnhancements) {
            VideoPlayerEnhancementsSheet(
                videoId = activeBundle.videoId, channelId = activeBundle.channelId, channelName = activeBundle.channelName, positionMs = positionMs, durationMs = durationMs, segments = activeBundle.sponsorSegments,
                loopEnabled = loopEnabled, abStartMs = abStartMs, abEndMs = abEndMs, sleepRemainingMin = sleepRemainingMin, sleepAtEndOfVideo = sleepAtEndOfVideo, whitelist = controller.sponsorWhitelist,
                oledDimAlpha = oledDimAlpha, onOledDimAlphaChanged = { oledDimAlpha = it }, audioDelayMs = audioDelayMs, onAudioDelayMsChanged = { audioDelayMs = VideoPlayerP2Helpers.clampAudioDelayMs(it) }, showAudioDelayControl = useLibMpv && mpvEngine != null, zoomMode = zoomMode, onZoomModeChanged = { zoomMode = it }, onToggleLoop = { loopEnabled = it }, onSetAbStart = { abStartMs = it }, onSetAbEnd = { abEndMs = it },
                onStartSleepTimer = { sleepRemainingMin = it }, onToggleSleepAtEnd = { sleepAtEndOfVideo = it }, onWhitelistChanged = { whitelistVersion++ }, onDismiss = { showEnhancements = false }, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
        upNextCountdownSec?.let { secs ->
            VideoUpNextCountdownPill(state.queue.firstOrNull()?.title.orEmpty(), secs, { upNextCountdownSec = null; scope.launch { controller.playNextInQueue() } }, { upNextCountdownSec = null }, Modifier.align(Alignment.BottomEnd))
        }
        state.activeSocialSheet?.let { sheet ->
            VideoSocialSheets(
                activeTab = sheet, videoId = activeBundle.videoId, videoTitle = activeBundle.title, currentPositionMs = positionMs,
                chapters = activeBundle.chapters, transcriptCues = transcriptCues, bookmarks = state.bookmarks,
                comments = state.comments, commentReplies = state.commentReplies, isLoadingComments = state.isLoadingComments,
                liveChat = state.liveChat, queue = state.queue,
                onSelectTab = controller::setActiveSocialSheet, onSeekToMs = ::seekToMs,
                onAddBookmark = { controller.addBookmark(activeBundle.videoId, activeBundle.title, positionMs, it) }, onDeleteBookmark = controller::deleteBookmark,
                onLoadComments = { scope.launch { controller.loadComments(activeBundle.videoId) } },
                onLoadCommentReplies = { c -> scope.launch { controller.loadCommentReplies(activeBundle.videoId, c) } },
                onRefreshLiveChat = { scope.launch { controller.loadLiveChat() } },
                onPlayQueueItem = { item -> scope.launch { controller.playVideoById(item.videoId.ifBlank { item.id }) } },
                onMoveQueueItem = controller::moveQueueItem, onRemoveQueueItem = controller::removeFromQueue,
                onDismiss = { controller.setActiveSocialSheet(null) }, modifier = Modifier.align(Alignment.CenterEnd),
            )
        }
    }
    }
}

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this; is ContextWrapper -> baseContext.findActivity(); else -> null
}
