// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.engine.BiquadFilterMath
import de.faserf.mediacore.engine.FaserfMediaSessionController
import de.faserf.mediacore.engine.TransitionStyle
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MediaHubDspEngine
import de.faserf.mediahub.controller.updateBeatEnergy
import de.faserf.mediahub.controller.updateDiagnosticsRows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Unified Media3 `MediaLibraryService` backed by [DualDeckPlayerEngine] (Deck A + Deck B)
 * for true gapless preload, smooth DJ crossfades, live Custom 10-band EQ + 24 DSP scenes +
 * AutoEq profiles, authenticated `OkHttpDataSource`, Android Auto browse/search/custom actions,
 * and `faserf-app://music` session launch intent.
 */
@UnstableApi
class FaserfMediaLibraryService : MediaLibraryService() {
    private var mediaLibrarySession: MediaLibrarySession? = null
    private var dualDeck: DualDeckPlayerEngine? = null
    private var standbyController: FaserfMediaSessionController? = null
    private var standbyListenerPlayer: Player? = null
    private var diagnosticsJob: kotlinx.coroutines.Job? = null
    private val standbyPlayerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            standbyController?.notifyPlaybackState(isPlaying)
            SpeakerKeepAlive.set(isPlaying)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_IDLE) {
                SpeakerKeepAlive.set(false)
                standbyController?.notifyPlaybackState(false)
            }
        }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            if (!playWhenReady && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) {
                dualDeck?.onUserPaused()
            }
        }

        override fun onPlaybackSuppressionReasonChanged(playbackSuppressionReason: Int) {
            val engine = dualDeck ?: return
            when (playbackSuppressionReason) {
                Player.PLAYBACK_SUPPRESSION_REASON_TRANSIENT_AUDIO_FOCUS_LOSS ->
                    engine.handleAudioFocusChange(de.faserf.mediacore.engine.AudioFocusChangeKind.LOSS_TRANSIENT)
                Player.PLAYBACK_SUPPRESSION_REASON_NONE ->
                    engine.handleAudioFocusChange(de.faserf.mediacore.engine.AudioFocusChangeKind.GAIN)
            }
        }
    }
    private val urlHeaders = ConcurrentHashMap<String, Map<String, String>>()
    private val hostHeaders = ConcurrentHashMap<String, Map<String, String>>()
    private var libraryCallback: FaserfLibraryCallback? = null
    private lateinit var configStore: EcosystemConfigStore
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        configStore = EcosystemConfigStore.get(this)
        val okHttp = FaserfHttpPool.client(connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
            .newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val reqUrl = req.url.toString()
                val vaultCfg = runCatching { FaserfPlaybackController.peekInstance()?.serverMusicRepo?.currentConfig() }.getOrNull()
                val extraOrigins = buildMap {
                    val tok = vaultCfg?.token.orEmpty()
                    if (tok.isNotBlank()) {
                        vaultCfg?.normalizedBaseUrls?.forEach { base -> put(base, tok) }
                    }
                }
                val cdnScope = MusicStreamAuthPolicy.cdnHeaderScope(reqUrl)
                val explicit = urlHeaders[reqUrl]
                    ?: cdnScope?.let { hostHeaders[it] }
                    ?: emptyMap()
                val resolved = MusicStreamAuthPolicy.resolveHeadersForRequest(
                    requestUrl = reqUrl,
                    explicitHeaders = explicit,
                    hasExplicitAuthorization = req.header("Authorization") != null,
                    mediaHubUrl = configStore.current.mediaHubUrl,
                    mediaHubToken = configStore.current.mediaHubToken,
                    jellyfinUrl = vaultCfg?.primaryBaseUrl?.takeIf { it.isNotBlank() } ?: configStore.current.jellyfinUrl,
                    jellyfinToken = vaultCfg?.token?.takeIf { it.isNotBlank() } ?: configStore.current.jellyfinApiKey,
                    extraJellyfinOrigins = extraOrigins,
                )
                val builder = req.newBuilder()
                resolved.forEach { (k, v) -> builder.header(k, v) }
                chain.proceed(builder.build())
            }
            .build()

        val dataSourceFactory = MusicOfflineCacheProvider.wrapDataSourceFactory(
            context = this,
            upstream = OkHttpDataSource.Factory(okHttp),
        )
        val mediaSourceFactory = DefaultMediaSourceFactory(dataSourceFactory)
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val usbHaptics = UsbDacAndHapticsBridge(this)
        val engine = DualDeckPlayerEngine(
            context = this,
            mediaSourceFactory = mediaSourceFactory,
            audioAttributes = audioAttributes,
            onHapticFrame = { frame ->
                val ctrl = FaserfPlaybackController.peekInstance() ?: return@DualDeckPlayerEngine
                if (ctrl.uiState.value.musicHapticsEnabled) {
                    runCatching { usbHaptics.emitHapticPulse(frame) }
                }
            },
            onBeatEnergy = { energy ->
                FaserfPlaybackController.peekInstance()?.updateBeatEnergy(energy)
            },
        )
        engine.initFlatIfNeeded()
        dualDeck = engine
        claimDiagnosticsOwner(this)
        bindActiveDiagnostics(engine)
        serviceScope.launch {
            runCatching {
                MusicOfflineCacheProvider.pruneCacheWithAdaptiveEvictor(applicationContext)
            }.onFailure { FaserfLogger.d(TAG, "Adaptive cache prune skipped: ${it.message}") }
        }

        val initialPreset = MediaHubDspEngine.resolveEqPreset(
            presetName = configStore.current.eqPresetName,
            gainsJson = "",
        )
        engine.applyDsp(
            preset = initialPreset,
            enabled = initialPreset.bands.any { kotlin.math.abs(it.gainDb) > 0.05 },
            skipSilence = configStore.current.skipSilence,
        )

        val controllerProvider = { FaserfPlaybackController.getOrCreate(this, configStore) }
        val forwardingPlayer = buildForwardingPlayer(engine.activePlayer, controllerProvider)

        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(Intent.ACTION_VIEW, Uri.parse("faserf-app://music")).setPackage(packageName),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val callback = FaserfLibraryCallback(
            controllerProvider = controllerProvider,
            onApplyDsp = { req ->
                val resolved = MediaHubDspEngine.resolveEqPreset(
                    presetName = req.presetName,
                    gainsJson = req.gainsJson,
                    preampDb = req.preampDb,
                    dspSceneId = req.dspSceneId,
                    autoEqId = req.autoEqId,
                )
                val ctrl = controllerProvider()
                val uiLab = ctrl.uiState.value.audioLab
                engine.applyDsp(
                    preset = resolved,
                    enabled = req.enabled,
                    skipSilence = req.skipSilence,
                    linearGain = req.linearGain,
                    dspSceneId = req.dspSceneId.ifBlank { uiLab.dspSceneId },
                    karaokeMode = req.karaokeMode.ifBlank { uiLab.karaokeMode.name },
                    lufsTargetDb = uiLab.lufsTarget,
                    hardwareOffload = uiLab.hardwareOffload,
                    onLiveSpectral = { report ->
                        ctrl._uiState.value = ctrl._uiState.value.copy(spectralReport = report)
                    },
                )
            },
            onApplyRhythmDsp = { req ->
                engine.applyRhythmDsp(
                    replayGainLinear = req.replayGainLinear,
                    adaptiveDrcEnabled = req.adaptiveDrcEnabled,
                    monoFoldEnabled = req.monoFoldEnabled,
                    bassBoostDb = req.bassBoostDb,
                    hapticsEnabled = req.hapticsEnabled,
                    surroundDownmixEnabled = req.surroundDownmixEnabled,
                    sampleRateCapHz = req.sampleRateCapHz,
                )
            },
            onRegisterHeaders = { url, headersJson ->
                runCatching {
                    val obj = JSONObject(headersJson)
                    val map = buildMap {
                        val keys = obj.keys()
                        while (keys.hasNext()) {
                            val k = keys.next()
                            put(k, obj.optString(k))
                        }
                    }
                    if (urlHeaders.size > MAX_CACHED_URL_HEADERS) urlHeaders.clear()
                    urlHeaders[url] = map
                    MusicStreamAuthPolicy.cdnHeaderScope(url)?.let { scope ->
                        if (hostHeaders.size > 64) hostHeaders.clear()
                        hostHeaders[scope] = MusicStreamAuthPolicy.stripAuthHeaders(map)
                    }
                }.onFailure {
                    FaserfLogger.w(TAG, "Invalid headers JSON for $url", it)
                }
            },
            onSetVolume = { vol -> engine.setMasterVolume(vol) },
            onPreloadNext = { item, speed, pitch -> engine.preloadStandby(item, speed, pitch) },
            onStartCrossfade = { durationMs, styleName, curveName, outBpm, outKey, inBpm, inKey ->
                val style = runCatching { TransitionStyle.valueOf(styleName) }.getOrDefault(TransitionStyle.SMART)
                val curve = runCatching { CrossfadeCurve.valueOf(curveName) }.getOrDefault(CrossfadeCurve.EQUAL_POWER)
                engine.crossfadeCurve = curve
                engine.startCrossfade(durationMs, style, outBpm, outKey, inBpm, inKey, curveOverride = curve)
            },
        )
        libraryCallback = callback

        mediaLibrarySession = MediaLibrarySession.Builder(this, forwardingPlayer, callback)
            .setSessionActivity(sessionActivityIntent)
            .build()
        engine.onActivePlayerChanged = { nextPlayer ->
            bindActiveDiagnostics(engine)
            standbyListenerPlayer?.removeListener(standbyPlayerListener)
            standbyListenerPlayer = nextPlayer
            nextPlayer.addListener(standbyPlayerListener)
            standbyController?.notifyPlaybackState(nextPlayer.isPlaying)
            mediaLibrarySession?.player = buildForwardingPlayer(nextPlayer, controllerProvider)
            FaserfPlaybackController.peekInstance()?.let { ctrl ->
                nextPlayer.currentMediaItem?.mediaId?.takeIf { it.isNotBlank() }?.let { nextId ->
                    val nextDur = nextPlayer.duration.coerceAtLeast(0L)
                    ctrl._uiState.update { cur ->
                        val nextTrack = cur.queue.firstOrNull { it.id == nextId } ?: return@update cur
                        ctrl.progressClock.update(0L, nextDur, nextPlayer.isPlaying, cur.playbackSpeed)
                        cur.copy(
                            track = nextTrack,
                            positionMs = 0L,
                            durationMs = if (nextDur > 0L) nextDur else nextTrack.durationMs.coerceAtLeast(0L),
                            lyrics = emptyList(),
                            wordByWordLines = emptyList(),
                            sponsorSegments = emptyList(),
                        )
                    }
                }
            }
        }
        standbyController = FaserfMediaSessionController(
            context = this,
            onPausePlayback = {
                dualDeck?.activePlayer?.pause()
                FaserfLogger.i(TAG, "Paused FaserfMediaLibraryService on TV standby/HDMI disconnect")
            },
            onSuspendPolling = {},
        ).also { it.start() }
        standbyListenerPlayer = engine.activePlayer
        engine.activePlayer.addListener(standbyPlayerListener)
        standbyController?.notifyPlaybackState(engine.activePlayer.isPlaying)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    private fun buildForwardingPlayer(
        player: Player,
        controllerProvider: () -> FaserfPlaybackController,
    ): ForwardingPlayer = object : ForwardingPlayer(player) {
        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .add(COMMAND_STOP)
                .add(COMMAND_SEEK_TO_NEXT)
                .add(COMMAND_SEEK_TO_NEXT_MEDIA_ITEM)
                .add(COMMAND_SEEK_TO_PREVIOUS)
                .add(COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM)
                .build()

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            COMMAND_STOP,
            COMMAND_SEEK_TO_NEXT,
            COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            COMMAND_SEEK_TO_PREVIOUS,
            COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM,
            -> true
            else -> super.isCommandAvailable(command)
        }

        override fun stop() {
            dualDeck?.onUserPaused()
            SpeakerKeepAlive.set(false)
            super.stop()
        }

        override fun seekToNext() {
            if (super.hasNextMediaItem()) super.seekToNext() else controllerProvider().skipNext()
        }

        override fun seekToNextMediaItem() = seekToNext()

        override fun seekToPrevious() {
            if (currentPosition > 3_000L) super.seekTo(0L)
            else if (super.hasPreviousMediaItem()) super.seekToPrevious()
            else controllerProvider().skipPrevious()
        }

        override fun seekToPreviousMediaItem() = seekToPrevious()
    }

    private fun bindActiveDiagnostics(engine: DualDeckPlayerEngine) {
        diagnosticsJob?.cancel()
        diagnosticsJob = serviceScope.launch(Dispatchers.Main.immediate) {
            engine.activeDiagnostics.snapshot.collect { snap ->
                publishDiagnostics(this@FaserfMediaLibraryService, snap.toDisplayRows())
            }
        }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!PlaybackCachePreferences.isKeepPlayingWhenClosed(this)) {
            dualDeck?.activePlayer?.let { p ->
                p.volume = 0f
                p.pause()
            }
            SpeakerKeepAlive.stopImmediately()
            stopSelf()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        SpeakerKeepAlive.stopImmediately()
        diagnosticsJob?.cancel()
        diagnosticsJob = null
        clearDiagnostics(this)
        serviceScope.cancel()
        standbyListenerPlayer?.removeListener(standbyPlayerListener)
        standbyListenerPlayer = null
        standbyController?.stop()
        standbyController = null
        urlHeaders.clear()
        libraryCallback?.release()
        libraryCallback = null
        mediaLibrarySession?.release()
        mediaLibrarySession = null
        dualDeck?.release()
        dualDeck = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "FaserfMediaLibSvc"
        private const val MAX_CACHED_URL_HEADERS = 64
        const val ROOT_ID = "faserf_media_root"
        private val diagnosticsLock = Any()
        private var diagnosticsOwner: FaserfMediaLibraryService? = null
        private var diagnosticsGen: Long = 0L
        private var latestDiagnosticsRows: List<Pair<String, String>> = emptyList()

        internal fun claimDiagnosticsOwner(owner: FaserfMediaLibraryService) {
            val gen = synchronized(diagnosticsLock) {
                if (diagnosticsOwner === owner) return
                diagnosticsOwner = owner
                latestDiagnosticsRows = emptyList()
                ++diagnosticsGen
            }
            FaserfPlaybackController.peekInstance()?.updateDiagnosticsRows(emptyList(), gen)
        }

        internal fun publishDiagnostics(owner: FaserfMediaLibraryService, rows: List<Pair<String, String>>) {
            val gen = synchronized(diagnosticsLock) {
                if (diagnosticsOwner !== owner) return
                latestDiagnosticsRows = rows
                ++diagnosticsGen
            }
            FaserfPlaybackController.peekInstance()?.updateDiagnosticsRows(rows, gen)
        }

        internal fun clearDiagnostics(owner: FaserfMediaLibraryService) {
            val gen = synchronized(diagnosticsLock) {
                if (diagnosticsOwner !== owner) return
                diagnosticsOwner = null
                latestDiagnosticsRows = emptyList()
                ++diagnosticsGen
            }
            FaserfPlaybackController.peekInstance()?.updateDiagnosticsRows(emptyList(), gen)
        }

        internal fun currentDiagnosticsSnapshot(): Pair<Long, List<Pair<String, String>>> =
            synchronized(diagnosticsLock) { diagnosticsGen to latestDiagnosticsRows }

        const val CMD_SET_DSP = "de.faserf.mediahub.CMD_SET_DSP"
        const val CMD_SET_RHYTHM_DSP = "de.faserf.mediahub.CMD_SET_RHYTHM_DSP"
        const val EXTRA_REPLAY_GAIN_LINEAR = "replay_gain_linear"
        const val EXTRA_ADAPTIVE_DRC = "adaptive_drc"
        const val EXTRA_MONO_FOLD = "mono_fold"
        const val EXTRA_BASS_BOOST_DB = "bass_boost_db"
        const val EXTRA_HAPTICS_ENABLED = "haptics_enabled"
        const val EXTRA_SURROUND_DOWNMIX = "surround_downmix"
        const val EXTRA_SAMPLE_RATE_CAP_HZ = "sample_rate_cap_hz"
        const val EXTRA_DSP_ENABLED = "dsp_enabled"
        const val EXTRA_EQ_PRESET = "eq_preset"
        const val EXTRA_EQ_GAINS_JSON = "eq_gains_json"
        const val EXTRA_EQ_PREAMP_DB = "eq_preamp_db"
        const val EXTRA_DSP_SCENE_ID = "dsp_scene_id"
        const val EXTRA_AUTO_EQ_ID = "auto_eq_id"
        const val EXTRA_KARAOKE_MODE = "karaoke_mode"
        const val EXTRA_SKIP_SILENCE = "skip_silence"
        const val EXTRA_LINEAR_GAIN = "linear_gain"

        const val CMD_SET_HEADERS = "de.faserf.mediahub.CMD_SET_HEADERS"
        const val EXTRA_URL = "url"
        const val EXTRA_HEADERS_JSON = "headers_json"

        const val CMD_SET_VOLUME = "de.faserf.mediahub.CMD_SET_VOLUME"
        const val EXTRA_VOLUME = "volume"

        const val CMD_PRELOAD_NEXT = "de.faserf.mediahub.CMD_PRELOAD_NEXT"
        const val EXTRA_TRACK_ID = "track_id"
        const val EXTRA_TITLE = "title"
        const val EXTRA_ARTIST = "artist"
        const val EXTRA_ARTWORK_URL = "artwork_url"
        const val EXTRA_CACHE_KEY = "cache_key"
        const val EXTRA_SPEED = "speed"
        const val EXTRA_PITCH = "pitch"

        const val CMD_START_CROSSFADE = "de.faserf.mediahub.CMD_START_CROSSFADE"
        const val EXTRA_CROSSFADE_MS = "crossfade_ms"
        const val EXTRA_TRANSITION_STYLE = "transition_style"
        const val EXTRA_CROSSFADE_CURVE = "crossfade_curve"
        const val EXTRA_OUTGOING_BPM = "outgoing_bpm"
        const val EXTRA_INCOMING_BPM = "incoming_bpm"
        const val EXTRA_OUTGOING_KEY = "outgoing_key"
        const val EXTRA_INCOMING_KEY = "incoming_key"

        const val CMD_TOGGLE_LIKE = "de.faserf.mediahub.CMD_TOGGLE_LIKE"
        const val CMD_TOGGLE_SHUFFLE = "de.faserf.mediahub.CMD_TOGGLE_SHUFFLE"
        const val CMD_CYCLE_REPEAT = "de.faserf.mediahub.CMD_CYCLE_REPEAT"
        const val CMD_START_RADIO = "de.faserf.mediahub.CMD_START_RADIO"
    }
}
