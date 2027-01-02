// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Cast
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.components.BeatReactiveBars
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.glass.faserfLiquidGlass
import de.faserf.designsystem.media.MiniPlayerSwipeOutcome
import de.faserf.designsystem.media.resolveMiniPlayerSwipe
import de.faserf.designsystem.motion.GlyphSwap
import de.faserf.designsystem.motion.drawInvalidation
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.InlineMusicVideoPool
import de.faserf.mediahub.controller.InlineVideoStatus
import de.faserf.mediahub.controller.PlayerVisualMode
import de.faserf.mediahub.ui.InlineMiniVideoPreview
import kotlinx.coroutines.launch

/**
 * Conditional `56.dp` glass capsule anchored above the dock:
 * - Hidden completely when no track is loaded
 * - Spring-settled horizontal swipe-to-skip (never snaps abruptly to `0f`)
 * - Smooth `AnimatedContent` track transition + Coil `.crossfade(true)`
 * - Zero-recomposition `DrawInvalidationSignal` hairline progress bar
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
fun ImmersiveMiniPlayer(
    controller: FaserfPlaybackController,
    tier: FaserfGlassTier,
    onExpand: () -> Unit,
    modifier: Modifier = Modifier,
    onCastClick: (() -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsState()
    val videoSession by InlineMusicVideoPool.state.collectAsState()
    val track = ui.track
    val scope = rememberCoroutineScope()
    val swipeAnimX = remember { Animatable(0f) }
    val settleSpring = remember {
        spring<Float>(dampingRatio = 0.78f, stiffness = 460f, visibilityThreshold = 0.5f)
    }

    val hasValidTrack = track != null && (track.title.isNotBlank() || track.id.isNotBlank())
    AnimatedVisibility(
        visible = hasValidTrack,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
        modifier = modifier,
    ) {
        if (track == null || !hasValidTrack) return@AnimatedVisibility
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(56.dp)
                .graphicsLayer { translationX = swipeAnimX.value * 0.35f }
                .clip(RoundedCornerShape(999.dp))
                .background(M3ExpressiveTokens.SurfaceContainerHigh.copy(alpha = 0.96f), RoundedCornerShape(999.dp))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                .pointerInput(track.id) {
                    var dragTotal = 0f
                    detectHorizontalDragGestures(
                        onDragStart = { dragTotal = 0f },
                        onDragEnd = {
                            val thresholdPx = 84.dp.toPx()
                            when (resolveMiniPlayerSwipe(dragTotal, 0f, thresholdPx)) {
                                MiniPlayerSwipeOutcome.SKIP_NEXT -> controller.skipNext()
                                MiniPlayerSwipeOutcome.SKIP_PREV -> controller.skipPrevious()
                                MiniPlayerSwipeOutcome.EXPAND -> onExpand()
                                MiniPlayerSwipeOutcome.NONE -> Unit
                            }
                            dragTotal = 0f
                            scope.launch { swipeAnimX.animateTo(0f, settleSpring) }
                        },
                        onDragCancel = {
                            dragTotal = 0f
                            scope.launch { swipeAnimX.animateTo(0f, settleSpring) }
                        },
                        onHorizontalDrag = { _, dragAmountX ->
                            dragTotal = (dragTotal + dragAmountX).coerceIn(-360f, 360f)
                            val target = dragTotal
                            scope.launch { swipeAnimX.snapTo(target) }
                        },
                    )
                }
                .clickable(onClick = onExpand),
        ) {
            // Render progress hairline as a sibling overlay so drawInvalidation (which skips drawContent) never hides children.
            Box(modifier = Modifier.matchParentSize().miniPlayerProgressLine(controller, ui.durationMs))
            Row(
                modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AnimatedContent(
                    targetState = track,
                    contentKey = { it.id },
                    transitionSpec = {
                        (fadeIn() + slideInHorizontally { it / 6 })
                            .togetherWith(fadeOut() + slideOutHorizontally { -it / 6 })
                    },
                    modifier = Modifier.weight(1f),
                    label = "mini_player_track",
                ) { active ->
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val showMiniVideo = ui.visualMode == PlayerVisualMode.VIDEO &&
                            videoSession.trackId == active.id &&
                            videoSession.status == InlineVideoStatus.READY
                        if (showMiniVideo) {
                            InlineMiniVideoPreview(
                                controller = controller,
                                modifier = Modifier.size(width = 56.dp, height = 32.dp).clip(RoundedCornerShape(8.dp)),
                            )
                        } else {
                            Box(
                                Modifier.size(40.dp).clip(CircleShape).background(M3ExpressiveTokens.SurfaceContainerHigh),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (active.artworkUrl.isNotBlank()) {
                                    val artCtx = LocalContext.current
                                    AsyncImage(
                                        model = remember(active.artworkUrl, artCtx) {
                                            ImageRequest.Builder(artCtx).data(active.artworkUrl).crossfade(true).size(120, 120).build()
                                        },
                                        contentDescription = active.title,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize(),
                                    )
                                } else {
                                    Icon(Icons.Default.MusicNote, null, tint = M3ExpressiveTokens.AccentPrimary, modifier = Modifier.size(20.dp))
                                }
                            }
                        }
                        Column(Modifier.weight(1f)) {
                            Text(active.title.ifBlank { "Now Playing" }, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(active.artist, color = M3ExpressiveTokens.OnSurfaceMuted.copy(alpha = 0.80f), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                BeatReactiveBars(isPlaying = ui.isPlaying, color = M3ExpressiveTokens.AccentPrimary)
                if (onCastClick != null) {
                    Box(
                        modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.15f)).clickable(onClick = onCastClick),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(Icons.Default.Cast, "Cast to device", tint = Color.White, modifier = Modifier.size(18.dp))
                    }
                }
                Box(
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(Color.White.copy(alpha = 0.20f)).clickable { controller.togglePlayPause() },
                    contentAlignment = Alignment.Center,
                ) {
                    GlyphSwap(ui.isPlaying) { playing ->
                        Icon(if (playing) Icons.Default.Pause else Icons.Default.PlayArrow, "Play or pause", tint = Color.White, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
    }
}

@Composable
private fun Modifier.miniPlayerProgressLine(
    controller: FaserfPlaybackController,
    durationMs: Long,
): Modifier {
    val positionMs by controller.positionMsFlow.collectAsState()
    val frac = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else controller.progressClock.fraction()
    return this.drawInvalidation(controller.drawSignal) {
        drawLine(
            color = M3ExpressiveTokens.AccentPrimary,
            start = Offset(18.dp.toPx(), size.height - 2.dp.toPx()),
            end = Offset(18.dp.toPx() + (size.width - 36.dp.toPx()) * frac, size.height - 2.dp.toPx()),
            strokeWidth = 2.dp.toPx(),
        )
    }
}
