// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import android.content.Context
import android.os.PowerManager
import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.FlickApplication
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.LocalFaserfGlassTier
import de.faserf.plugin.InlinePreviewRequest
import de.faserf.tvui.preview.TvActivePreviewState
import de.faserf.tvui.preview.TvInlinePreviewConfig
import de.faserf.tvui.preview.TvInlinePreviewCoordinator
import de.faserf.tvui.preview.TvPreviewDwellMode
import de.faserf.tvui.preview.TvResolvedPreview
import kotlinx.coroutines.delay

/** Resolves a [TvResolvedPreview] via the app's registered [de.faserf.plugin.InlinePreviewRegistry]. */
suspend fun resolveTvInlinePreview(
    context: Context,
    itemId: String,
    sourcePlugin: String = "",
    mediaKind: String = "movie",
    trailerUrl: String = "",
    previewStreamUrl: String = "",
    resumePositionMs: Long = 0L,
    maxHeight: Int = 720,
): TvResolvedPreview? {
    val eco = (context.applicationContext as? FlickApplication)?.ecosystem ?: return null
    val meta = if (previewStreamUrl.startsWith("http")) mapOf("preview_stream_url" to previewStreamUrl) else emptyMap()
    val spec = eco.pluginRuntime.inlinePreviewRegistry.resolve(
        InlinePreviewRequest(
            itemId = itemId,
            sourcePlugin = sourcePlugin,
            mediaKind = mediaKind,
            trailerUrl = trailerUrl,
            resumePositionMs = resumePositionMs.coerceAtLeast(0L),
            maxHeight = maxHeight.coerceIn(360, 1080),
            metadata = meta,
        ),
    ) ?: return null
    return TvResolvedPreview.fromSpecFields(
        streamUrl = spec.streamUrl,
        headers = spec.headers,
        startPositionMs = spec.startPositionMs,
        isTrailer = spec.isTrailer,
        suppressProgressReporting = spec.suppressProgressReporting,
        fullscreenDeepLink = spec.fullscreenDeepLink,
        handoffToken = spec.handoffToken,
        fallbackFrames = spec.fallbackFrames,
        providerSlug = spec.providerSlug,
    )
}

/** Shared TV inline preview coordinator so all cards on a screen share one ExoPlayer decoder. */
val LocalTvInlinePreviewCoordinator = compositionLocalOf<TvInlinePreviewCoordinator?> { null }

/**
 * Remembers a TV-gated [TvInlinePreviewCoordinator] synchronized with `EcosystemConfig`,
 * OLED / power-save / reduced-motion guards, and lifecycle auto-release on background.
 */
@Composable
fun rememberTvInlinePreviewCoordinator(isTv: Boolean): TvInlinePreviewCoordinator {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ecoCfg by remember(context) { EcosystemConfigStore.get(context).state }.collectAsStateWithLifecycle()
    val tier = LocalFaserfGlassTier.current
    val reducedMotion = rememberIsReducedMotion()
    val lowEndPerf = remember(context) { app.flick.tv.platform.PerformanceModeStore.isLowEndEffective(context) }
    val powerSaveMode = remember(context) {
        (context.getSystemService(Context.POWER_SERVICE) as? PowerManager)?.isPowerSaveMode == true
    }
    val config = remember(isTv, ecoCfg.tvInlinePreviewEnabled, ecoCfg.tvInlinePreviewDwellMode, ecoCfg.tvInlinePreviewMaxHeight, reducedMotion, lowEndPerf, powerSaveMode, tier) {
        TvInlinePreviewConfig(
            isTv = isTv,
            enabled = ecoCfg.tvInlinePreviewEnabled && !lowEndPerf,
            dwellMode = TvPreviewDwellMode.fromWire(ecoCfg.tvInlinePreviewDwellMode),
            maxHeight = ecoCfg.tvInlinePreviewMaxHeight.coerceIn(360, 1080),
            reducedMotion = reducedMotion || lowEndPerf,
            lowPowerOrOledGuard = powerSaveMode || lowEndPerf || tier == FaserfGlassTier.OLED_ZERO_BLUR,
        )
    }
    val coordinator = remember(scope) { TvInlinePreviewCoordinator(scope = scope, initialConfig = config) }
    LaunchedEffect(config) {
        coordinator.updateConfig(config)
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, coordinator) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE || event == Lifecycle.Event.ON_STOP) {
                coordinator.onOverlayOrBackground()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            coordinator.onOverlayOrBackground()
        }
    }
    return coordinator
}

/**
 * Thin Android Media3 binding rendering [TvActivePreviewState] through a single muted
 * `ExoPlayer` (`volume = 0f`, `handleAudioFocus = false`) into a [TextureView] with optional
 * auth headers via [DefaultHttpDataSource.Factory] and height cap [maxVideoHeight].
 */
@OptIn(UnstableApi::class)
@Composable
fun TvPreviewPlayerBinding(
    state: TvActivePreviewState,
    maxVideoHeight: Int,
    onProgress: (positionMs: Long, durationMs: Long, isPlaying: Boolean, isBuffering: Boolean) -> Unit,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val itemId = state.activeItemId ?: return
    if (state.streamUrl.isBlank()) return

    val exoPlayer = remember(context) {
        ExoPlayer.Builder(context)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(C.USAGE_MEDIA)
                    .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                    .build(),
                /* handleAudioFocus = */ false,
            )
            .build()
            .apply {
                volume = 0f
                repeatMode = Player.REPEAT_MODE_ONE
                videoChangeFrameRateStrategy = C.VIDEO_CHANGE_FRAME_RATE_STRATEGY_OFF
            }
    }

    DisposableEffect(exoPlayer) {
        onDispose {
            exoPlayer.stop()
            exoPlayer.release()
        }
    }

    LaunchedEffect(exoPlayer, itemId, state.streamUrl, state.headers, state.startPositionMs, maxVideoHeight) {
        val httpFactory = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(8_000)
            .setReadTimeoutMs(12_000)
        if (state.headers.isNotEmpty()) {
            httpFactory.setDefaultRequestProperties(state.headers)
        }
        val mediaSource = DefaultMediaSourceFactory(httpFactory)
            .createMediaSource(MediaItem.fromUri(state.streamUrl))
        val clampedHeight = maxVideoHeight.coerceIn(360, 1080)
        exoPlayer.trackSelectionParameters = exoPlayer.trackSelectionParameters
            .buildUpon()
            .setMaxVideoSize(Int.MAX_VALUE, clampedHeight)
            .build()
        exoPlayer.volume = 0f
        exoPlayer.setMediaSource(mediaSource, state.startPositionMs.coerceAtLeast(0L))
        exoPlayer.playWhenReady = true
        exoPlayer.prepare()
    }

    DisposableEffect(exoPlayer, itemId) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                onProgress(
                    exoPlayer.currentPosition.coerceAtLeast(0L),
                    exoPlayer.duration.coerceAtLeast(0L),
                    exoPlayer.isPlaying,
                    playbackState == Player.STATE_BUFFERING,
                )
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                onProgress(
                    exoPlayer.currentPosition.coerceAtLeast(0L),
                    exoPlayer.duration.coerceAtLeast(0L),
                    isPlaying,
                    exoPlayer.playbackState == Player.STATE_BUFFERING,
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                onProgress(0L, 0L, false, false)
            }
        }
        exoPlayer.addListener(listener)
        onDispose { exoPlayer.removeListener(listener) }
    }

    LaunchedEffect(exoPlayer, itemId) {
        while (true) {
            delay(500L)
            onProgress(
                exoPlayer.currentPosition.coerceAtLeast(0L),
                exoPlayer.duration.coerceAtLeast(0L),
                exoPlayer.isPlaying,
                exoPlayer.playbackState == Player.STATE_BUFFERING,
            )
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                tag = exoPlayer
                exoPlayer.setVideoTextureView(this)
            }
        },
        update = { view ->
            if (view.tag !== exoPlayer) {
                view.tag = exoPlayer
                exoPlayer.setVideoTextureView(view)
            }
        },
        onRelease = { view ->
            view.tag = null
            exoPlayer.clearVideoTextureView(view)
        },
        modifier = modifier,
    )
}
