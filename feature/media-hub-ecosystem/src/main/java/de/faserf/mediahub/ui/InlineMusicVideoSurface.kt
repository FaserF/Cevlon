// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import android.view.TextureView
import androidx.annotation.OptIn
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.util.UnstableApi
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Surface as TvSurface
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.InlineMusicVideoPool
import de.faserf.mediahub.controller.InlineVideoStatus
import de.faserf.mediahub.controller.PlayerVisualMode
import de.faserf.mediahub.controller.setSongVideoMode

/** Inline TextureView music video surface drift-locked to [FaserfPlaybackController] audio. */
@OptIn(UnstableApi::class)
@Composable
fun InlineMusicVideoSurface(
    controller: FaserfPlaybackController,
    artworkContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ui by controller.uiState.collectAsState()
    val pos by controller.positionMsFlow.collectAsState()
    val session by InlineMusicVideoPool.state.collectAsState()
    val ctx = LocalContext.current
    val viewHolder = remember { mutableStateOf<TextureView?>(null) }

    LaunchedEffect(ui.track?.id, ui.visualMode) {
        if (ui.visualMode == PlayerVisualMode.VIDEO && ui.track != null && session.trackId != ui.track?.id) {
            controller.setSongVideoMode(PlayerVisualMode.VIDEO)
        }
    }
    LaunchedEffect(pos, ui.isPlaying, ui.playbackSpeed, ui.visualMode) {
        InlineMusicVideoPool.syncClock(pos, ui.isPlaying && ui.visualMode == PlayerVisualMode.VIDEO, ui.playbackSpeed)
    }

    val isReady = ui.visualMode == PlayerVisualMode.VIDEO && session.trackId == ui.track?.id && session.status == InlineVideoStatus.READY
    val videoAlpha by animateFloatAsState(if (isReady) 1f else 0f, tween(320), label = "inline_music_video_alpha")

    DisposableEffect(Unit) {
        onDispose { viewHolder.value?.let(InlineMusicVideoPool::detachTextureView) }
    }

    Box(modifier = modifier.background(Color.Black), contentAlignment = Alignment.Center) {
        Box(modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 1f - videoAlpha }) {
            artworkContent()
        }
        if (ui.visualMode == PlayerVisualMode.VIDEO) {
            AndroidView(
                factory = { context ->
                    TextureView(context).also { tv ->
                        viewHolder.value = tv
                        InlineMusicVideoPool.attachTextureView(ctx, tv)
                    }
                },
                update = { tv ->
                    if (viewHolder.value !== tv) viewHolder.value = tv
                    InlineMusicVideoPool.attachTextureView(ctx, tv)
                },
                onRelease = { tv ->
                    InlineMusicVideoPool.detachTextureView(tv)
                    if (viewHolder.value === tv) viewHolder.value = null
                },
                modifier = Modifier.fillMaxSize().graphicsLayer { alpha = videoAlpha },
            )
            if (session.status == InlineVideoStatus.LOADING) {
                Row(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .padding(bottom = 12.dp)
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color.Black.copy(alpha = 0.68f))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = Color.White)
                    Text(stringResource(R.string.media_loading_video), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

/** Compact live muted video thumbnail bound to [InlineMusicVideoPool] for collapsed mini-players. */
@OptIn(UnstableApi::class)
@Composable
fun InlineMiniVideoPreview(
    controller: FaserfPlaybackController,
    modifier: Modifier = Modifier,
) {
    val ui by controller.uiState.collectAsState()
    val pos by controller.positionMsFlow.collectAsState()
    val session by InlineMusicVideoPool.state.collectAsState()
    val ctx = LocalContext.current
    val active = ui.visualMode == PlayerVisualMode.VIDEO && session.trackId == ui.track?.id && session.status == InlineVideoStatus.READY
    if (!active) return

    LaunchedEffect(pos, ui.isPlaying, ui.playbackSpeed) {
        InlineMusicVideoPool.syncClock(pos, ui.isPlaying, ui.playbackSpeed)
    }
    AndroidView(
        factory = { context -> TextureView(context).also { InlineMusicVideoPool.attachTextureView(ctx, it) } },
        update = { tv -> InlineMusicVideoPool.attachTextureView(ctx, tv) },
        onRelease = { tv -> InlineMusicVideoPool.detachTextureView(tv) },
        modifier = modifier.background(Color.Black),
    )
}

/** YouTube-Music-style segmented `Song | Video` (plus optional `Canvas`) toggle pill. */
@Composable
fun SongVideoModeTogglePill(
    visualMode: PlayerVisualMode,
    includeCanvas: Boolean,
    isTv: Boolean,
    onSelect: (PlayerVisualMode) -> Unit,
    modifier: Modifier = Modifier,
    initialFocusRequester: FocusRequester? = null,
) {
    val modes = if (includeCanvas) listOf(PlayerVisualMode.AUDIO, PlayerVisualMode.VIDEO, PlayerVisualMode.CANVAS) else listOf(PlayerVisualMode.AUDIO, PlayerVisualMode.VIDEO)
    Row(
        modifier = modifier.clip(RoundedCornerShape(999.dp)).background(Color.Black.copy(alpha = 0.34f)).padding(3.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        modes.forEachIndexed { idx, mode ->
            val selected = visualMode == mode
            val attachFocus = initialFocusRequester != null && (selected || (idx == 0 && visualMode !in modes))
            val label = when (mode) {
                PlayerVisualMode.AUDIO -> "Song"
                PlayerVisualMode.VIDEO -> "Video"
                PlayerVisualMode.CANVAS -> "Canvas"
            }
            if (isTv) {
                TvSurface(
                    onClick = { onSelect(mode) },
                    modifier = if (attachFocus) Modifier.focusRequester(initialFocusRequester) else Modifier,
                    shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                    colors = ClickableSurfaceDefaults.colors(
                        containerColor = if (selected) Color.White else Color.Transparent,
                        contentColor = if (selected) M3ExpressiveTokens.SurfaceBase else Color.White,
                        focusedContainerColor = FaserfTvTokens.FocusFill,
                        focusedContentColor = FaserfTvTokens.FocusInverseText,
                    ),
                    border = ClickableSurfaceDefaults.border(
                        focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                    ),
                ) {
                    androidx.tv.material3.Text(label, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
                }
            } else {
                Text(
                    label,
                    color = if (selected) M3ExpressiveTokens.SurfaceBase else Color.White,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(if (selected) Color.White else Color.Transparent)
                        .clickable { onSelect(mode) }
                        .padding(horizontal = 12.dp, vertical = 5.dp),
                )
            }
        }
    }
}
