// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.mediacore.engine.AudioFocusAction
import de.faserf.mediacore.engine.AudioFocusChangeKind
import de.faserf.mediacore.engine.AudioFocusResumePolicy
import de.faserf.mediacore.engine.AudioOffloadInputs
import de.faserf.mediacore.engine.AudioOffloadSafetyPolicy
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.CrossfadeFilterAudioProcessor
import de.faserf.mediacore.engine.DeckSlot
import de.faserf.mediacore.engine.DspScenePresets
import de.faserf.mediacore.engine.DualDeckStateMachine
import de.faserf.mediacore.engine.EqPreset
import de.faserf.mediacore.engine.FftSpectralSnapshot
import de.faserf.mediacore.engine.LufsTarget
import de.faserf.mediacore.engine.SmartTransitionPlanner
import de.faserf.mediacore.engine.TransitionEngine
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.controller.SpectralAndBeatAnalyzer
import de.faserf.mediahub.controller.SpectralReport
import de.faserf.mediahub.controller.SpectralVerdict

/**
 * True Dual-ExoPlayer Deck Engine (Deck A + Deck B) powering zero-glitch gapless handoff
 * and smooth filter/volume crossfades driven by [DualDeckStateMachine] and [TransitionEngine].
 */
@UnstableApi
internal class DualDeckPlayerEngine(
    context: Context,
    mediaSourceFactory: DefaultMediaSourceFactory,
    audioAttributes: AudioAttributes,
    isTvDevice: Boolean = context.packageManager.hasSystemFeature("android.software.leanback"),
    onHapticFrame: ((de.faserf.mediacore.engine.HapticPulseFrame) -> Unit)? = null,
    onBeatEnergy: ((Float) -> Unit)? = null,
) {
    private val dspA = CrossfadeFilterAudioProcessor()
    private val dspB = CrossfadeFilterAudioProcessor()
    private val rhythmA = RhythmDspAudioProcessor(isTvDevice = isTvDevice, onHapticFrame = onHapticFrame, onBeatEnergy = onBeatEnergy)
    private val rhythmB = RhythmDspAudioProcessor(isTvDevice = isTvDevice, onHapticFrame = onHapticFrame, onBeatEnergy = onBeatEnergy)
    val visualizerA = BeatVisualizerAudioProcessor()
    val visualizerB = BeatVisualizerAudioProcessor()
    private val widenerA = PcmBitDepthWidenerAudioProcessor()
    private val widenerB = PcmBitDepthWidenerAudioProcessor()
    val diagnosticsA = ExoPlayerDiagnosticsCollector()
    val diagnosticsB = ExoPlayerDiagnosticsCollector()
    val usbBitPerfectController = UsbBitPerfectMixerController(context)
    private val stateMachine = DualDeckStateMachine()
    private val focusPolicy = AudioFocusResumePolicy()
    private val handler = Handler(Looper.getMainLooper())
    private var crossfadeJob: Runnable? = null
    private var pendingOffloadEnable = false
    private var playAlongsideOtherAudio = false
    var onActivePlayerChanged: ((androidx.media3.common.Player) -> Unit)? = null
    var crossfadeCurve: CrossfadeCurve = CrossfadeCurve.EQUAL_POWER

    val playerA: ExoPlayer = buildPlayer(context, dspA, rhythmA, visualizerA, widenerA, diagnosticsA, mediaSourceFactory, audioAttributes)
    val playerB: ExoPlayer = buildPlayer(context, dspB, rhythmB, visualizerB, widenerB, diagnosticsB, mediaSourceFactory, audioAttributes)

    private val audioAttrs: AudioAttributes = audioAttributes
    private var masterVolume: Float = 1.0f
    private var currentActiveSlot: DeckSlot = DeckSlot.A

    init {
        playerA.setAudioAttributes(audioAttrs, !playAlongsideOtherAudio)
    }

    val activeDiagnostics: ExoPlayerDiagnosticsCollector
        get() = if (currentActiveSlot == DeckSlot.A) diagnosticsA else diagnosticsB

    val activePlayer: ExoPlayer
        get() = if (currentActiveSlot == DeckSlot.A) playerA else playerB

    val standbyPlayer: ExoPlayer
        get() = if (currentActiveSlot == DeckSlot.A) playerB else playerA

    private val activeDsp: CrossfadeFilterAudioProcessor
        get() = if (currentActiveSlot == DeckSlot.A) dspA else dspB

    private val standbyDsp: CrossfadeFilterAudioProcessor
        get() = if (currentActiveSlot == DeckSlot.A) dspB else dspA

    private val activeRhythm: RhythmDspAudioProcessor
        get() = if (currentActiveSlot == DeckSlot.A) rhythmA else rhythmB

    private val standbyRhythm: RhythmDspAudioProcessor
        get() = if (currentActiveSlot == DeckSlot.A) rhythmB else rhythmA

    private fun buildPlayer(
        context: Context,
        dsp: CrossfadeFilterAudioProcessor,
        rhythm: RhythmDspAudioProcessor,
        visualizer: BeatVisualizerAudioProcessor,
        widener: PcmBitDepthWidenerAudioProcessor,
        diagnostics: ExoPlayerDiagnosticsCollector,
        mediaSourceFactory: DefaultMediaSourceFactory,
        audioAttributes: AudioAttributes,
    ): ExoPlayer {
        val renderersFactory = object : DefaultRenderersFactory(context) {
            override fun buildAudioSink(
                ctx: Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): AudioSink = DefaultAudioSink.Builder(ctx)
                .setAudioProcessors(arrayOf(rhythm, dsp, visualizer, widener))
                .build()
        }
        return ExoPlayer.Builder(context, renderersFactory)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, false)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()
            .also { it.addAnalyticsListener(diagnostics) }
    }

    fun setVisualizerVisible(visible: Boolean) {
        visualizerA.visualizerVisible = visible
        visualizerB.visualizerVisible = visible
    }

    fun setPlayAlongsideOtherAudio(enabled: Boolean, audioAttributes: AudioAttributes) {
        playAlongsideOtherAudio = enabled
        activePlayer.setAudioAttributes(audioAttributes, !enabled)
        standbyPlayer.setAudioAttributes(audioAttributes, false)
    }

    fun configureBitPerfectUsb(
        requested: Boolean,
        dspActive: Boolean,
        sampleRateHz: Int,
        channelCount: Int,
        sourceEncoding: Int = C.ENCODING_PCM_16BIT,
    ): BitPerfectMixerState {
        val res = usbBitPerfectController.configureForTrack(
            players = listOf(playerA, playerB),
            requested = requested,
            dspBypassed = !dspActive,
            sourceEncoding = sourceEncoding,
            sampleRateHz = sampleRateHz,
            channelCount = channelCount,
        )
        if (widenerA.targetEncoding != res.widenerTargetEncoding) {
            widenerA.targetEncoding = res.widenerTargetEncoding
            widenerA.flush()
        }
        if (widenerB.targetEncoding != res.widenerTargetEncoding) {
            widenerB.targetEncoding = res.widenerTargetEncoding
            widenerB.flush()
        }
        return res
    }

    fun applyRhythmDsp(
        replayGainLinear: Float = 1.0f,
        adaptiveDrcEnabled: Boolean = false,
        monoFoldEnabled: Boolean = false,
        bassBoostDb: Float = 0.0f,
        hapticsEnabled: Boolean = false,
        surroundDownmixEnabled: Boolean = true,
        sampleRateCapHz: Int = 0,
    ) {
        listOf(rhythmA, rhythmB).forEach { r ->
            r.replayGainLinear = replayGainLinear
            r.adaptiveDrcEnabled = adaptiveDrcEnabled
            r.monoFoldEnabled = monoFoldEnabled
            r.bassBoostDb = bassBoostDb
            r.hapticsEnabled = hapticsEnabled
            r.surroundDownmixEnabled = surroundDownmixEnabled
            r.sampleRateCapHz = sampleRateCapHz.coerceAtLeast(0)
        }
    }

    fun handleAudioFocusChange(kind: AudioFocusChangeKind) {
        when (focusPolicy.onFocusChange(kind, activePlayer.isPlaying)) {
            AudioFocusAction.PAUSE_AND_REMEMBER -> activePlayer.pause()
            AudioFocusAction.DUCK -> activePlayer.volume = (masterVolume * 0.28f).coerceIn(0.05f, 1f)
            AudioFocusAction.RESTORE_VOLUME -> if (crossfadeJob == null) activePlayer.volume = masterVolume
            AudioFocusAction.RESUME_PLAYBACK -> {
                if (crossfadeJob == null) activePlayer.volume = masterVolume
                activePlayer.play()
            }
            AudioFocusAction.STOP_PERMANENT -> activePlayer.pause()
            AudioFocusAction.NONE -> Unit
        }
    }

    fun onUserPaused() = focusPolicy.onUserPaused()

    fun applyDsp(
        preset: EqPreset,
        enabled: Boolean,
        skipSilence: Boolean,
        linearGain: Double = 1.0,
        dspSceneId: String = "",
        karaokeMode: String = "",
        lufsTargetDb: Int = 0,
        hardwareOffload: Boolean = false,
        onLiveSpectral: ((SpectralReport) -> Unit)? = null,
    ) {
        val clampedGain = linearGain.coerceIn(0.0, 2.0)
        val scenePreset = dspSceneId.takeIf { it.isNotBlank() }?.let { DspScenePresets.byId(it) }
        val vocalAmt = if (karaokeMode.isNotBlank() && !karaokeMode.equals("OFF", ignoreCase = true)) 0.92f else 0f
        val lufsEnum = when (lufsTargetDb) {
            -18 -> LufsTarget.QUIET
            -14 -> LufsTarget.NORMAL
            -11 -> LufsTarget.LOUD
            else -> LufsTarget.OFF
        }
        val fftCb: ((FftSpectralSnapshot) -> Unit)? = onLiveSpectral?.let { listener ->
            { snap ->
                val verdict = when {
                    snap.cutoffHz >= 21_500 -> SpectralVerdict.LOSSLESS_VERIFIED
                    snap.isLikelyTranscode -> SpectralVerdict.UPSAMPLED_LOSSY_WARNING
                    snap.cutoffHz > 0 -> SpectralVerdict.LOSSLESS_VERIFIED
                    else -> SpectralVerdict.UNKNOWN
                }
                listener(SpectralReport(cutoffHz = snap.cutoffHz, verdict = verdict))
            }
        }
        val hasEqBands = preset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 }
        val dspActive = enabled || scenePreset != null || vocalAmt > 0f || lufsEnum != LufsTarget.OFF || hasEqBands
        listOf(dspA, dspB).forEach { dsp ->
            dsp.eqPreset = preset
            dsp.linearGain = clampedGain
            dsp.dspScenePreset = scenePreset
            dsp.vocalSuppressAmount = vocalAmt
            dsp.lufsTarget = lufsEnum
            dsp.onFftSpectrumSnapshot = fftCb
            dsp.enabled = dspActive
        }
        val activeP = activePlayer
        val offloadDecision = AudioOffloadSafetyPolicy.evaluate(
            AudioOffloadInputs(
                offloadRequested = hardwareOffload,
                eqActive = hasEqBands || enabled,
                dspSceneActive = scenePreset != null,
                karaokeActive = vocalAmt > 0f,
                lufsActive = lufsEnum != LufsTarget.OFF,
                crossfadeActive = crossfadeJob != null,
                skipSilence = skipSilence,
                playbackSpeed = activeP.playbackParameters.speed,
                playbackPitch = activeP.playbackParameters.pitch,
                replayGainActive = kotlin.math.abs(activeRhythm.replayGainLinear - 1.0f) > 0.01f,
                adaptiveDrcEnabled = activeRhythm.adaptiveDrcEnabled,
                monoFoldEnabled = activeRhythm.monoFoldEnabled,
                bassBoostActive = kotlin.math.abs(activeRhythm.bassBoostDb) > 0.05f,
                hapticsEnabled = activeRhythm.hapticsEnabled,
                sampleRateCapHz = activeRhythm.sampleRateCapHz,
            ),
        )
        val canSwitchOffloadNow = !offloadDecision.allowOffload || !activeP.playWhenReady
        if (offloadDecision.allowOffload && activeP.playWhenReady) {
            pendingOffloadEnable = true
        }
        val effectiveOffload = offloadDecision.allowOffload && canSwitchOffloadNow
        if (canSwitchOffloadNow) pendingOffloadEnable = false
        val offloadPrefs = androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.Builder()
            .setAudioOffloadMode(
                if (effectiveOffload) {
                    androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_ENABLED
                } else {
                    androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED
                },
            )
            .setIsGaplessSupportRequired(offloadDecision.gaplessSupportRequired)
            .build()
        listOf(playerA, playerB).forEach { p ->
            p.skipSilenceEnabled = skipSilence
            p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
                .setAudioOffloadPreferences(offloadPrefs)
                .build()
        }
    }

    fun resetFilters() {
        listOf(dspA, dspB).forEach { dsp ->
            dsp.dynamicLowPassHz = 20_000.0
            dsp.dynamicHighPassHz = 20.0
        }
        listOf(rhythmA, rhythmB).forEach { r ->
            r.deckLowCutDb = 0.0f
        }
    }

    fun setMasterVolume(volume: Float) {
        masterVolume = volume.coerceIn(0f, 1f)
        if (crossfadeJob == null) {
            activePlayer.volume = masterVolume
            standbyPlayer.volume = 0f
        }
    }

    fun preloadStandby(mediaItem: MediaItem, speed: Float = 1f, pitch: Float = 1f) {
        val standby = standbyPlayer
        standby.volume = 0f
        standby.playbackParameters = PlaybackParameters(speed.coerceIn(0.5f, 2f), pitch.coerceIn(0.5f, 2f))
        standby.setMediaItem(mediaItem)
        standby.prepare()
        standby.playWhenReady = false
    }

    fun startCrossfade(
        durationMs: Long,
        style: TransitionStyle,
        outgoingBpm: Double? = null,
        outgoingKey: String? = null,
        incomingBpm: Double? = null,
        incomingKey: String? = null,
        curveOverride: CrossfadeCurve? = null,
        onComplete: () -> Unit = {},
    ) {
        val activeCurve = curveOverride ?: crossfadeCurve
        cancelCrossfade()
        val outgoing = activePlayer
        val incoming = standbyPlayer
        val outDsp = activeDsp
        val inDsp = standbyDsp
        val outRhythm = activeRhythm
        val inRhythm = standbyRhythm
        if (incoming.mediaItemCount == 0) return

        val beatPlan = TrackEnvelopeAndBeatPlanner.planTransition(
            outgoing = TrackMixShape(trackId = "out", estimatedBpm = (outgoingBpm ?: 0.0).toFloat()),
            incoming = TrackMixShape(trackId = "in", estimatedBpm = (incomingBpm ?: 0.0).toFloat()),
            userCrossfadeMs = durationMs,
        )
        val plan = SmartTransitionPlanner.plan(
            outgoingBpm = outgoingBpm,
            outgoingKey = outgoingKey,
            incomingBpm = incomingBpm,
            incomingKey = incomingKey,
            baseCrossfadeSec = (durationMs / 1000L).toInt().coerceIn(2, 16),
        )
        if (!beatPlan.bypassCrossfade && kotlin.math.abs(beatPlan.incomingTempoRatio - 1f) > 0.005f) {
            val curParams = incoming.playbackParameters
            incoming.playbackParameters = PlaybackParameters(
                (curParams.speed * beatPlan.incomingTempoRatio).coerceIn(0.85f, 1.15f),
                curParams.pitch,
            )
        }
        val safeDur = (if (style == TransitionStyle.SMART) plan.crossfadeMs else durationMs).coerceIn(250L, 16_000L)
        val startedAt = System.currentTimeMillis()
        // Drive fade envelope from activeCurve.gains() once (avoid double-fading with a linear PCM ramp).
        // Outgoing keeps system audio focus during the fade; incoming already runs with handleAudioFocus = false.
        outDsp.clearGainRamp()
        inDsp.clearGainRamp()
        incoming.volume = 0f
        incoming.playWhenReady = true
        incoming.play()

        val runnable = object : Runnable {
            override fun run() {
                if (crossfadeJob !== this) return
                val idle = androidx.media3.common.Player.STATE_IDLE
                if (!outgoing.playWhenReady || !incoming.playWhenReady || outgoing.playbackState == idle || incoming.playbackState == idle) {
                    cancelCrossfade()
                    return
                }
                val progress = ((System.currentTimeMillis() - startedAt).toFloat() / safeDur.toFloat()).coerceIn(0f, 1f)
                val frame = TransitionEngine.evaluate(style, progress)
                val (curveOut, curveIn) = activeCurve.gains(progress)
                outgoing.volume = (curveOut * masterVolume).coerceIn(0f, 1f)
                incoming.volume = (curveIn * masterVolume).coerceIn(0f, 1f)
                outDsp.dynamicLowPassHz = frame.lowPassOutHz.toDouble()
                inDsp.dynamicHighPassHz = frame.highPassInHz.toDouble()
                if (style == TransitionStyle.SMART) {
                    val swapped = progress >= plan.bassSwapAtFraction
                    outRhythm.deckLowCutDb = if (swapped) plan.lowCutOutgoingDb else 0f
                    inRhythm.deckLowCutDb = if (swapped) plan.lowBoostIncomingDb else plan.lowCutOutgoingDb
                }
                if (progress >= 1f) {
                    outDsp.clearGainRamp()
                    inDsp.clearGainRamp()
                    outgoing.pause()
                    outgoing.volume = 0f
                    incoming.volume = masterVolume
                    resetFilters()
                    stateMachine.commitDeckSwap()
                    currentActiveSlot = if (currentActiveSlot == DeckSlot.A) DeckSlot.B else DeckSlot.A
                    crossfadeJob = null
                    activePlayer.setAudioAttributes(audioAttrs, !playAlongsideOtherAudio)
                    standbyPlayer.setAudioAttributes(audioAttrs, false)
                    onActivePlayerChanged?.invoke(activePlayer)
                    onComplete()
                } else {
                    handler.postDelayed(this, 40L)
                }
            }
        }
        crossfadeJob = runnable
        handler.post(runnable)
    }

    fun cancelCrossfade() {
        val wasCrossfading = crossfadeJob != null
        crossfadeJob?.let { handler.removeCallbacks(it) }
        crossfadeJob = null
        resetFilters()
        if (wasCrossfading) {
            standbyPlayer.pause()
            standbyPlayer.playWhenReady = false
            standbyPlayer.volume = 0f
            standbyPlayer.setAudioAttributes(audioAttrs, false)
            activePlayer.volume = masterVolume
            activePlayer.setAudioAttributes(audioAttrs, !playAlongsideOtherAudio)
        }
    }

    fun initFlatIfNeeded() {
        if (dspA.eqPreset.bands.isEmpty()) dspA.eqPreset = BiquadFilterMath.flat10Band()
        if (dspB.eqPreset.bands.isEmpty()) dspB.eqPreset = BiquadFilterMath.flat10Band()
    }

    fun release() {
        cancelCrossfade()
        playerA.release()
        playerB.release()
    }
}
