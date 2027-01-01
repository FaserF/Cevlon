package de.faserf.cinema.player

import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.lifecycleScope
import de.faserf.cinema.engine.mpv.MpvPlayerEngine
import de.faserf.cinema.state.CinemaOfflineStore
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinema.state.CinemaSettingsStore
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinema.watchnext.CinemaWatchNextSyncWorker
import de.faserf.cinemaproto.settings.PlaybackEngine
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.common.DeviceModeHelper
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.dpad.ProvideFaserfTvPivotScroll
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.designsystem.tv.LocalFaserfTvGraphicsTier
import de.faserf.designsystem.tv.rememberTvGraphicsCapabilityTier
import de.faserf.ecosystem.platform.Android18PlatformCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Isolated `:player` process video entrypoint delegating playback state & engine management
 * to [CinemaPlayerController].
 */
class CinemaPlayerActivity : ComponentActivity() {
    private lateinit var controller: CinemaPlayerController
    private lateinit var mediaSessionBridge: CinemaMediaSessionBridge
    private lateinit var pipController: CinemaPictureInPicture
    private val hiddenSeekBurst = CinemaSeekBurst()
    private val uiState = MutableStateFlow(CinemaPlayerUiState())
    private var isTvMode: Boolean = false
    private var dismissLocalTvOsdPopup: (() -> Boolean)? = null
    private var systemBackObserver: AutoCloseable? = null

    private val importShaderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        runCatching {
            val outDir = java.io.File(filesDir, "custom_shaders").apply { mkdirs() }
            val dest = java.io.File(outDir, "imported_${System.currentTimeMillis()}.glsl")
            contentResolver.openInputStream(uri)?.use { inp -> dest.outputStream().use { inp.copyTo(it) } }
            controller.mpvEngine?.setProperty("glsl-shaders-append", dest.absolutePath)
        }.onFailure { FaserfLogger.w(TAG, "Shader import failed", it) }
    }

    private val importFontLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val fileName = uri.lastPathSegment?.substringAfterLast('/')
                    ?.takeIf { it.endsWith(".ttf", true) || it.endsWith(".otf", true) }
                    ?: "imported_${System.currentTimeMillis()}.ttf"
                val bytes = CinemaSubtitleFontImport.readBoundedFontBytes(contentResolver, uri) ?: return@runCatching
                controller.mpvEngine?.mpv?.importSubtitleFont(fileName, bytes)
                    ?.onFailure { FaserfLogger.w(TAG, "Font import rejected: $fileName", it) }
            }.onFailure { FaserfLogger.w(TAG, "Font import failed", it) }
        }
    }

    private val externalPlayerLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        val posMs = result.data?.getIntExtra("position", -1)?.takeIf { it >= 0 }?.toLong()
            ?: result.data?.getLongExtra("position", -1L)?.takeIf { it >= 0L }
        if (posMs != null) {
            uiState.update { it.copy(positionMs = posMs) }
            controller.reportPlayState(stopped = true)
        }
        finish()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        Android18PlatformCompat.enableUltraHdrIfSupported(window)
        val vaultManager = CinemaVaultManager(this)
        val settingsStore = CinemaSettingsStore(this)
        val offlineStore = CinemaOfflineStore(this)
        val coordinator = CinemaSessionCoordinator(this, vaultManager, settingsStore)
        isTvMode = DeviceModeHelper.isTvHardware(this)

        applySnapshotsFromIntent(intent, vaultManager, settingsStore)
        val s = settingsStore.current
        val useMedia3 = s.playbackEngine == PlaybackEngine.PLATFORM_NATIVE
        uiState.update {
            it.copy(
                activeEngineLabel = if (useMedia3) "Media3" else "MPV",
                doubleTapSeekEnabled = s.doubleTapSeekEnabled,
                touchGesturesEnabled = s.touchGesturesEnabled,
            )
        }

        applyCutoutAndOrientation(s.extendIntoDisplayCutout)
        pipController = CinemaPictureInPicture(
            activity = this,
            onTogglePlayPause = { controller.togglePlayPause() },
            onSeekByMs = { controller.seekByMs(it) },
            seekBackwardMs = { controller.settingsStore.current.seekBackwardSeconds * 1000L },
            seekForwardMs = { controller.settingsStore.current.seekForwardSeconds * 1000L },
        ).also { it.register() }
        mediaSessionBridge = CinemaMediaSessionBridge(
            context = this,
            onPlay = { controller.setPaused(false) },
            onPause = { controller.setPaused(true) },
            onSeekTo = { controller.seekToMs(it) },
            onStop = ::exitPlayer,
        )
        controller = CinemaPlayerController(
            context = this,
            scope = lifecycleScope,
            windowProvider = { window },
            isTvMode = isTvMode,
            initialUseMedia3Engine = useMedia3,
            vaultManager = vaultManager,
            settingsStore = settingsStore,
            offlineStore = offlineStore,
            coordinator = coordinator,
            uiState = uiState,
            onLaunchExternal = { url, title, pkg ->
                externalPlayerLauncher.launch(CinemaPlayerIntentBuilder.openExternalPlayer(url, title, pkg.takeIf { it.isNotBlank() }))
            },
            onUpdateMediaSession = { title, subtitle, isPlaying, isBuffering, posMs, speed, stopped ->
                if (title.isNotBlank()) mediaSessionBridge.updateMetadata(title = title, subtitle = subtitle)
                mediaSessionBridge.updatePlaybackState(isPlaying = isPlaying, isBuffering = isBuffering, positionMs = posMs, speed = speed, isStopped = stopped)
                sendBroadcast(
                    Intent(ACTION_CINEMA_NOW_PLAYING).setPackage(packageName).apply {
                        putExtra("title", title); putExtra("subtitle", subtitle)
                        putExtra("isPlaying", isPlaying); putExtra("positionMs", posMs); putExtra("stopped", stopped)
                    },
                )
                val artUrl = (vaultManager.activeServer?.preferredUrl?.takeIf { it.isNotBlank() } ?: vaultManager.activeServer?.baseUrls?.firstOrNull())?.trimEnd('/')?.takeIf { it.isNotBlank() }
                    ?.let { base -> uiState.value.itemId?.takeIf { it.isNotBlank() }?.let { "$base/Items/$it/Images/Primary" } }.orEmpty()
                sendBroadcast(
                    Intent(ACTION_PLAYBACK_STATE).setPackage(packageName).apply {
                        putExtra("active", !stopped)
                        putExtra("media_id", uiState.value.itemId.orEmpty())
                        putExtra("title", title)
                        putExtra("subtitle", subtitle)
                        putExtra("artwork_url", artUrl)
                        putExtra("is_playing", isPlaying)
                        putExtra("position_ms", posMs)
                        putExtra("duration_ms", uiState.value.durationMs)
                    },
                )
            },
        )
        controller.initEngines()
        systemBackObserver = Android18PlatformCompat.registerSystemBackObserver(this) {
            if (::controller.isInitialized) {
                lifecycleScope.launch { controller.reportPlayState(stopped = false) }
                CinemaWatchNextSyncWorker.triggerNow(this@CinemaPlayerActivity)
            }
        }

        setContent {
            de.faserf.designsystem.tokens.FaserfTheme(darkTheme = true) {
            val state by uiState.collectAsState()
            val tvTier = rememberTvGraphicsCapabilityTier()
            CompositionLocalProvider(LocalFaserfTvGraphicsTier provides tvTier) {
            ProvideFaserfTvPivotScroll(anchorFraction = 0.35f) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                val activeEngine = state.activeEngineLabel
                AndroidView(
                    factory = { ctx -> FrameLayout(ctx) },
                    update = { container ->
                        val desired = if (controller.useMedia3Engine) controller.media3View else controller.mpvView
                        if (desired != null && (container.childCount != 1 || container.getChildAt(0) !== desired)) {
                            container.removeAllViews()
                            (desired.parent as? android.view.ViewGroup)?.removeView(desired)
                            container.addView(desired)
                        }
                        container.tag = activeEngine
                    },
                    modifier = Modifier.fillMaxSize(),
                )
                val osdBack = rememberPredictiveBackScrubState(enabled = !isTvMode && state.isOsdVisible) {
                    controller.applySubtitleLift(false)
                    uiState.update { it.copy(isOsdVisible = false) }
                }
                Box(
                    modifier = Modifier.fillMaxSize().graphicsLayer {
                        if (state.isOsdVisible && osdBack.isPeeking) {
                            alpha = (1f - osdBack.progress * 0.65f).coerceIn(0.35f, 1f)
                            translationY = osdBack.progress * 28.dp.toPx()
                        }
                    },
                ) {
                CinemaPlayerOverlayHost(
                    isTvMode = isTvMode,
                    state = state,
                    window = window,
                    callbacks = CinemaPlayerCallbacks(
                        onTogglePlayPause = controller::togglePlayPause,
                        onSeekByMs = controller::seekByMs,
                        onSeekToMs = controller::seekToMs,
                        onScrubPreviewMs = controller::updateScrubPreview,
                        onDismissSkip = controller::dismissActiveSkip,
                        onExecuteSkip = controller::executeActiveSkip,
                        onSelectAudio = controller::selectAudio,
                        onSelectSubtitle = controller::selectSubtitle,
                        onSelectSpeed = controller::setSpeed,
                        onSelectShader = controller::applyShader,
                        onToggleAmbientGlow = controller::toggleAmbientGlow,
                        onAdjustAudioOffset = controller::adjustAudioOffset,
                        onAdjustSubtitleOffset = controller::adjustSubtitleOffset,
                        onSetAudioOffsetMs = controller::setAudioOffsetMs,
                        onSetSubtitleOffsetMs = controller::setSubtitleOffsetMs,
                        onSelectSecondarySubtitle = controller::selectSecondarySubtitle,
                        onSetSyncScope = controller::setSyncScope,
                        onToggleDeinterlace = controller::setDeinterlace,
                        onToggleStats = controller::toggleStatsOverlay,
                        onSelectQuality = controller::selectQuality,
                        onSleepAtEndOfMedia = controller::toggleSleepAtEndOfMedia,
                        onToggleScreenLock = controller::toggleScreenLock,
                        onSelectZoom = controller::applyZoom,
                        onSetSleepTimer = controller::startSleepTimer,
                        onJumpToChapter = { pos -> controller.seekToMs(pos) },
                        onSearchRemoteSubtitles = controller::searchRemoteSubtitles,
                        onDownloadRemoteSubtitle = controller::downloadRemoteSubtitle,
                        onPlayNextEpisodeNow = controller::advanceToNextEpisode,
                        onCancelNextEpisode = controller::cancelNextEpisode,
                        onPlayExternally = controller::playCurrentExternally,
                        onEnterPip = ::tryEnterPip,
                        onToggleOsd = {
                            uiState.update {
                                val next = !it.isOsdVisible
                                controller.applySubtitleLift(next)
                                it.copy(isOsdVisible = next, osdInteractionSeq = it.osdInteractionSeq + 1L)
                            }
                        },
                        onHideOsd = {
                            controller.applySubtitleLift(false)
                            uiState.update { it.copy(isOsdVisible = false) }
                        },
                        onUserInteract = { controller.markOsdInteraction() },
                        onControlsHeightChanged = { frac ->
                            if (uiState.value.isOsdVisible) controller.applySubtitleLiftFraction(frac) else controller.applySubtitleLift(false)
                        },
                        onSetTvDrawerOpen = { open -> uiState.update { it.copy(tvDrawerOpen = open, osdInteractionSeq = it.osdInteractionSeq + 1L) } },
                        onSetTvSplitTracksOpen = { open -> uiState.update { it.copy(tvSplitTracksOpen = open, osdInteractionSeq = it.osdInteractionSeq + 1L) } },
                        seekStepSeconds = s.seekForwardSeconds,
                        onCastCurrent = {
                            if (de.faserf.common.handoff.UniversalHandoffBridgeHost.instance != null) {
                                controller.openCastHandoff()
                            } else {
                                val st = uiState.value
                                val uri = android.net.Uri.Builder()
                                    .scheme("faserf-app")
                                    .authority("media")
                                    .appendQueryParameter("action", "handoff")
                                    .appendQueryParameter("title", st.title)
                                    .appendQueryParameter("positionMs", st.positionMs.toString())
                                    .build()
                                runCatching {
                                    startActivity(
                                        Intent(Intent.ACTION_VIEW, uri)
                                            .setPackage(packageName)
                                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT),
                                    )
                                }
                            }
                        },
                        onStartTogether = controller::startTogetherMode,
                        onChannelStep = controller::stepLiveChannel,
                        onImportCustomShader = { importShaderLauncher.launch(arrayOf("*/*")) },
                        onImportCustomFont = { importFontLauncher.launch(arrayOf("font/ttf", "application/x-font-ttf", "*/*")) },
                        onRegisterLocalTvDismiss = { dismissLocalTvOsdPopup = it },
                        onClose = ::exitPlayer,
                    ),
                )
                }
            }
            }
            }
            }
        }
        handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applySnapshotsFromIntent(intent, controller.vaultManager, controller.settingsStore)
        handleLaunchIntent(intent)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        MpvPlayerEngine.trimMemory(level)
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (controller.settingsStore.current.autoPipOnLeave && !uiState.value.isPaused && uiState.value.error == null) {
            tryEnterPip()
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (::controller.isInitialized) {
            if (isInPictureInPictureMode) controller.ambientLightingOrNull()?.enterPictureInPicture()
            else {
                controller.ambientLightingOrNull()?.exitPictureInPicture()
                if (lifecycle.currentState == androidx.lifecycle.Lifecycle.State.CREATED) controller.setPaused(true)
            }
        }
        uiState.update { it.copy(isInPip = isInPictureInPictureMode, isOsdVisible = !isInPictureInPictureMode) }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::controller.isInitialized) return super.dispatchKeyEvent(event)
        if (isTvMode && event.action == KeyEvent.ACTION_UP && (event.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT)) {
            hiddenSeekBurst.flush()?.let { targetMs -> controller.seekToMs(targetMs); uiState.update { it.copy(scrubPreviewMs = null) }; return true }
        }
        val canHandleShortcut = event.action == KeyEvent.ACTION_DOWN && currentFocus !is android.widget.EditText && (isTvMode || (!uiState.value.tvDrawerOpen && !uiState.value.tvSplitTracksOpen))
        if (canHandleShortcut) {
            val s = controller.settingsStore.current
            if (handleRemappedCinemaKey(event.keyCode, CinemaShortcutPrefs.load(this), s.seekForwardSeconds, s.seekBackwardSeconds, uiState.value.isLive, controller::togglePlayPause, controller::seekByMs, { uiState.update { val n = !it.isOsdVisible; controller.applySubtitleLift(n); it.copy(isOsdVisible = n) } }, { if (uiState.value.isLive) controller.stepLiveChannel(1) else controller.advanceToNextEpisode() }, { if (uiState.value.isLive) controller.stepLiveChannel(-1) else controller.seekToMs(0L) }, { uiState.update { it.copy(statsVisible = !it.statsVisible) } }, { if (isTvMode) uiState.update { it.copy(tvSplitTracksOpen = !it.tvSplitTracksOpen) } else uiState.update { val n = !it.isOsdVisible; controller.applySubtitleLift(n); it.copy(isOsdVisible = n) } }, isRepeat = event.repeatCount > 0)) return true
        }
        if (isTvMode && event.action == KeyEvent.ACTION_DOWN) {
            val s = controller.settingsStore.current
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> { controller.togglePlayPause(); return true }
                KeyEvent.KEYCODE_MEDIA_PLAY -> { controller.setPaused(false); return true }
                KeyEvent.KEYCODE_MEDIA_PAUSE -> { controller.setPaused(true); return true }
                KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { controller.seekByMs(s.seekForwardSeconds * 1000L); return true }
                KeyEvent.KEYCODE_MEDIA_REWIND -> { controller.seekByMs(-s.seekBackwardSeconds * 1000L); return true }
                KeyEvent.KEYCODE_MEDIA_NEXT -> {
                    if (uiState.value.isLive) controller.stepLiveChannel(1)
                    else controller.advanceToNextEpisode()
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                    if (uiState.value.isLive) controller.stepLiveChannel(-1)
                    else controller.seekToMs(0L)
                    return true
                }
                KeyEvent.KEYCODE_MENU -> {
                    uiState.update {
                        val next = !it.isOsdVisible
                        controller.applySubtitleLift(next)
                        it.copy(isOsdVisible = next)
                    }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> {
                    if (!uiState.value.isOsdVisible) {
                        controller.applySubtitleLift(true)
                        uiState.update { it.copy(isOsdVisible = true) }
                        return true
                    }
                }
                KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> if ((!uiState.value.isOsdVisible || hiddenSeekBurst.active) && !uiState.value.tvDrawerOpen && !uiState.value.tvSplitTracksOpen && !uiState.value.isLive && uiState.value.durationMs > 0L) {
                    val forward = event.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT
                    val stepSec = if (forward) s.seekForwardSeconds else s.seekBackwardSeconds
                    val targetMs = hiddenSeekBurst.step(
                        forward = forward,
                        repeatCount = event.repeatCount,
                        baseStepSeconds = stepSec,
                        currentPosMs = uiState.value.positionMs,
                        durationMs = uiState.value.durationMs,
                        nowMs = event.eventTime,
                    )
                    controller.updateScrubPreview(targetMs)
                    controller.applySubtitleLift(true)
                    uiState.update { it.copy(isOsdVisible = true, osdInteractionSeq = it.osdInteractionSeq + 1L) }
                    return true
                }
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> if (!uiState.value.isOsdVisible) {
                    controller.applySubtitleLift(true)
                    uiState.update { it.copy(isOsdVisible = true) }
                    return true
                }
                KeyEvent.KEYCODE_CHANNEL_UP -> if (uiState.value.isLive) { controller.stepLiveChannel(1); return true }
                KeyEvent.KEYCODE_CHANNEL_DOWN -> if (uiState.value.isLive) { controller.stepLiveChannel(-1); return true }
                KeyEvent.KEYCODE_BACK -> {
                    val st = uiState.value
                    when {
                        st.tvDrawerOpen -> uiState.update { it.copy(tvDrawerOpen = false) }
                        st.tvSplitTracksOpen -> uiState.update { it.copy(tvSplitTracksOpen = false) }
                        dismissLocalTvOsdPopup?.invoke() == true -> Unit
                        st.isOsdVisible -> { controller.applySubtitleLift(false); uiState.update { it.copy(isOsdVisible = false) } }
                        else -> exitPlayer()
                    }
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    override fun onStop() {
        super.onStop()
        if (isTvMode && !isInPictureInPictureMode && ::controller.isInitialized) {
            controller.stopLiveOnBackground()
        }
    }

    override fun onDestroy() {
        runCatching { systemBackObserver?.close() }
        systemBackObserver = null
        if (::pipController.isInitialized) pipController.unregister()
        CinemaWatchNextSyncWorker.triggerNow(this)
        if (::mediaSessionBridge.isInitialized) {
            mediaSessionBridge.updatePlaybackState(false, false, uiState.value.positionMs, isStopped = true)
            mediaSessionBridge.release()
        }
        if (::controller.isInitialized) controller.release()
        super.onDestroy()
    }

    private fun applySnapshotsFromIntent(intent: Intent?, vaultManager: CinemaVaultManager, settingsStore: CinemaSettingsStore) {
        settingsStore.reloadFromPrefs()
        val caller = callingPackage
        if (caller != null && caller != packageName) {
            FaserfLogger.w(TAG, "Ignored snapshot extras from external caller: $caller")
            return
        }
        intent?.getStringExtra(CinemaPlayerIntentBuilder.EXTRA_SETTINGS_JSON)
            ?.takeIf { it.isNotBlank() }?.let(settingsStore::applySnapshotJson)
        intent?.getStringExtra(CinemaPlayerIntentBuilder.EXTRA_SERVER_JSON)
            ?.takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { MediaServerConfig.fromJson(JSONObject(raw)) }
                    .onSuccess { vaultManager.applyServerSnapshot(it, setActive = true) }
                    .onFailure { FaserfLogger.w(TAG, "Ignored invalid server snapshot extra", it) }
            }
    }

    private fun applyCutoutAndOrientation(extendCutout: Boolean) {
        if (!isTvMode) requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && extendCutout) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
    }

    private fun handleLaunchIntent(intent: Intent?) {
        val req = CinemaPlayerIntentBuilder.fromIntent(intent) ?: run {
            uiState.update { it.copy(isLoading = false, error = "Invalid playback request") }; return
        }
        controller.handleLaunch(req)
    }

    private fun tryEnterPip() {
        if (!::pipController.isInitialized) return
        val st = uiState.value
        pipController.updateVideoGeometry(st.videoWidth, st.videoHeight)
        pipController.updatePlaybackState(
            isPaused = st.isPaused,
            autoEnterAllowed = controller.settingsStore.current.autoPipOnLeave && !st.isPaused && st.error == null,
        )
        if (!pipController.enterPip()) {
            FaserfLogger.w(TAG, "Unable to enter Picture-in-Picture (permission or API check)")
        }
    }

    private fun exitPlayer() {
        if (isInPictureInPictureMode) { moveTaskToBack(false); return }
        lifecycleScope.launch {
            controller.reportPlayState(stopped = true)
            CinemaWatchNextSyncWorker.triggerNow(this@CinemaPlayerActivity)
            if (::controller.isInitialized) controller.playbackOutputOrNull()?.restoreBeforeExit()
            finish()
        }
    }

    companion object {
        private const val TAG = "CinemaPlayerActivity"
        const val ACTION_CINEMA_NOW_PLAYING = "de.faserf.cinema.ACTION_CINEMA_NOW_PLAYING"
        const val ACTION_PLAYBACK_STATE = "de.faserf.cinema.ACTION_PLAYBACK_STATE"
    }
}
