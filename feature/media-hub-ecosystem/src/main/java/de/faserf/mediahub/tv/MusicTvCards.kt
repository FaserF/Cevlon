// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.MusicRecItem
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.providerBadgeLabel

/** Translucent glass track card matching the TV Launcher Home aesthetic. */
@Composable
internal fun TrackCard(track: PlaybackTrack, modifier: Modifier = Modifier, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(
        targetValue = if (focused) 1.05f else 1.0f,
        animationSpec = spring(dampingRatio = 0.72f, stiffness = 420f),
        label = "tv_track_card_scale",
    )
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF0F172A).copy(alpha = 0.52f),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF1E293B).copy(alpha = 0.84f),
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(16.dp)),
        ),
        modifier = Modifier
            .width(204.dp)
            .graphicsLayer { scaleX = scale; scaleY = scale }
            .onFocusChanged { focused = it.isFocused }
            .then(modifier),
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.fillMaxWidth().height(116.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.28f), Color(0xFF1E293B).copy(alpha = 0.65f)))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Default.MusicNote, contentDescription = null, tint = Color.White.copy(alpha = 0.68f), modifier = Modifier.size(34.dp))
                if (track.artworkUrl.isNotBlank()) {
                    val ctx = LocalContext.current
                    AsyncImage(
                        model = remember(track.artworkUrl, ctx) {
                            ImageRequest.Builder(ctx).data(track.artworkUrl).crossfade(true).size(408, 232).build()
                        },
                        contentDescription = track.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                if (track.source.isNotBlank()) {
                    Text(
                        providerBadgeLabel(track.source),
                        color = M3ExpressiveTokens.SurfaceBase,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(6.dp)
                            .background(M3ExpressiveTokens.AccentPrimary, RoundedCornerShape(999.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
            }
            Text(track.title, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(track.artist.ifBlank { "Media Hub" }, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** Translucent glass AI DJ / recommendation card with guaranteed emblem beneath artwork. */
@Composable
internal fun MusicRecCard(item: MusicRecItem, modifier: Modifier = Modifier, onFocused: () -> Unit = {}, onClick: () -> Unit) {
    val (sourceLabel, accent) = resolveMusicSourceBadge(item.source, "")
    val isAi = item.source.contains("omniroute", ignoreCase = true) || item.source.equals("ai", ignoreCase = true)
    val shortBadge = when {
        item.source.contains("spotify", ignoreCase = true) -> "SPOTIFY"
        item.source.contains("youtube", ignoreCase = true) || item.source.contains("ytm", ignoreCase = true) -> "YT MUSIC"
        item.source.contains("soundcloud", ignoreCase = true) -> "SC"
        item.source.contains("jellyfin", ignoreCase = true) -> "JELLYFIN"
        item.source.contains("emby", ignoreCase = true) -> "EMBY"
        item.source.contains("radio", ignoreCase = true) -> "RADIO"
        isAi -> "AI DJ"
        item.mood.isNotBlank() -> item.mood.uppercase()
        else -> sourceLabel
    }
    Surface(
        onClick = onClick,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(16.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = Color(0xFF0F172A).copy(alpha = 0.52f),
            contentColor = Color.White,
            focusedContainerColor = Color(0xFF1E293B).copy(alpha = 0.84f),
            focusedContentColor = Color.White,
        ),
        border = ClickableSurfaceDefaults.border(
            border = Border(BorderStroke(1.dp, Color.White.copy(alpha = 0.14f)), shape = RoundedCornerShape(16.dp)),
            focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, accent), shape = RoundedCornerShape(16.dp)),
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.04f),
        modifier = Modifier.width(164.dp).height(212.dp).onFocusChanged { if (it.isFocused) onFocused() }.then(modifier),
    ) {
        Column(Modifier.fillMaxSize().padding(10.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Box(
                Modifier.fillMaxWidth().height(108.dp).clip(RoundedCornerShape(10.dp))
                    .background(Brush.linearGradient(listOf(accent.copy(alpha = 0.42f), Color(0xFF1E293B).copy(alpha = 0.62f)))),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = if (isAi) Icons.Default.AutoAwesome else Icons.Default.MusicNote,
                    contentDescription = null,
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(34.dp),
                )
                if (item.artworkUrl.isNotBlank()) {
                    val ctx = LocalContext.current
                    AsyncImage(
                        model = remember(item.artworkUrl, ctx) { ImageRequest.Builder(ctx).data(item.artworkUrl).crossfade(true).size(328, 216).build() },
                        contentDescription = item.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                Text(
                    shortBadge, color = M3ExpressiveTokens.SurfaceBase, fontSize = 8.sp, fontWeight = FontWeight.Bold,
                    maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.align(Alignment.TopStart).padding(6.dp).background(accent, RoundedCornerShape(999.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
                )
            }
            Text(item.title, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(item.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.reason.isNotBlank()) {
                Text(item.reason, color = FaserfDarkColors.Info, fontSize = 10.sp, lineHeight = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
