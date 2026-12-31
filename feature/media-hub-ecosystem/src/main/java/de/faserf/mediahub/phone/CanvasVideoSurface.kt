// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import android.view.ViewGroup
import androidx.annotation.OptIn
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediahub.service.CanvasVideoPool

/**
 * Renders pooled muted looping Canvas video with smooth cross-fade + zoom settle,
 * falling back seamlessly to breathing artwork when no Canvas clip is available.
 */
@OptIn(UnstableApi::class)
@Composable
fun CanvasVideoBackdrop(
    trackId: String,
    title: String,
    artist: String,
    provider: String,
    artworkUrl: String,
    isPlaying: Boolean,
    canvasBreath: Float,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    var canvasUrl by remember(trackId) { mutableStateOf("") }
    var firstFrameReady by remember(trackId) { mutableStateOf(false) }

    LaunchedEffect(trackId, title, artist, provider) {
        val cfg = EcosystemConfigStore.get(ctx).current
        canvasUrl = CanvasVideoPool.fetchCanvasUrl(
            baseUrl = cfg.mediaHubUrl,
            token = cfg.mediaHubToken,
            trackId = trackId,
            title = title,
            artist = artist,
            provider = provider,
        )
        if (canvasUrl.isNotBlank()) {
            CanvasVideoPool.preload(ctx, canvasUrl)
        }
    }

    val videoAlpha by animateFloatAsState(
        targetValue = if (canvasUrl.isNotBlank() && firstFrameReady) 0.78f else 0f,
        animationSpec = tween(550, easing = FastOutSlowInEasing),
        label = "canvas_video_alpha",
    )
    val videoScale by animateFloatAsState(
        targetValue = if (firstFrameReady) 1.0f else 1.08f,
        animationSpec = tween(650, easing = FastOutSlowInEasing),
        label = "canvas_video_zoom",
    )

    Box(modifier = modifier.fillMaxSize()) {
        if (artworkUrl.isNotBlank()) {
            AsyncImage(
                model = remember(artworkUrl, ctx) {
                    ImageRequest.Builder(ctx).data(artworkUrl).crossfade(true).size(720, 720).build()
                },
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        val s = if (isPlaying) canvasBreath else 1.10f
                        scaleX = s
                        scaleY = s
                        alpha = if (firstFrameReady && canvasUrl.isNotBlank()) 0.25f else 0.58f
                    }
                    .blur(26.dp),
            )
        }
        if (canvasUrl.isNotBlank()) {
            val poolPlayer = remember(ctx) { CanvasVideoPool.getOrCreate(ctx) }
            DisposableEffect(poolPlayer, trackId) {
                val listener = object : Player.Listener {
                    override fun onRenderedFirstFrame() {
                        firstFrameReady = true
                    }
                }
                poolPlayer.addListener(listener)
                CanvasVideoPool.onForeground()
                onDispose {
                    poolPlayer.removeListener(listener)
                    CanvasVideoPool.onBackground()
                }
            }
            AndroidView(
                factory = { viewCtx ->
                    PlayerView(viewCtx).apply {
                        useController = false
                        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_ZOOM
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        player = poolPlayer
                    }
                },
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer {
                        alpha = videoAlpha
                        scaleX = videoScale
                        scaleY = videoScale
                    },
            )
        }
    }
}
