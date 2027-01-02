// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.InlineMusicVideoPool
import de.faserf.mediahub.controller.InlineVideoStatus
import de.faserf.mediahub.controller.PlayerVisualMode
import de.faserf.mediahub.ui.InlineMiniVideoPreview

@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@Composable
internal fun TvFloatingMiniPlayerPill(
    track: PlaybackTrack?,
    isPlaying: Boolean,
    onOpen: () -> Unit,
    onTogglePlay: () -> Unit,
    controller: FaserfPlaybackController? = null,
) {
    if (track == null) return
    val ctx = LocalContext.current
    val ui = controller?.uiState?.collectAsState()?.value
    val videoSession by InlineMusicVideoPool.state.collectAsState()
    val showMiniVideo = controller != null &&
        ui?.visualMode == PlayerVisualMode.VIDEO &&
        videoSession.trackId == track.id &&
        videoSession.status == InlineVideoStatus.READY
    Row(
        modifier = Modifier
            .widthIn(min = 280.dp, max = 380.dp)
            .heightIn(min = TvPlayerHudTokens.FOCUS_TARGET_MIN_DP.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(Color(0xF00B1120))
            .border(1.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(999.dp))
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(
            modifier = Modifier
                .weight(1f)
                .clip(RoundedCornerShape(999.dp))
                .faserfFocus(RoundedCornerShape(999.dp), accent = M3ExpressiveTokens.AccentPrimary)
                .clickable(onClick = onOpen)
                .padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (showMiniVideo && controller != null) {
                InlineMiniVideoPreview(
                    controller = controller,
                    modifier = Modifier.size(width = 64.dp, height = 36.dp).clip(RoundedCornerShape(8.dp)),
                )
            } else {
                AsyncImage(
                    model = remember(track.artworkUrl, ctx) {
                        ImageRequest.Builder(ctx).data(track.artworkUrl).size(96, 96).build()
                    },
                    contentDescription = track.title,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(44.dp).clip(CircleShape).background(M3ExpressiveTokens.SurfaceContainerHigh),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(track.title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(track.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            de.faserf.designsystem.media.AnimatedPlayingEqIcon(isPlaying = isPlaying, color = M3ExpressiveTokens.AccentPrimary)
        }
        IconButton(
            onClick = onTogglePlay,
            modifier = Modifier
                .size(TvPlayerHudTokens.FOCUS_TARGET_MIN_DP.dp)
                .faserfFocus(CircleShape, accent = M3ExpressiveTokens.AccentPrimary),
        ) {
            Icon(if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, "Play or pause", tint = Color.White)
        }
    }
}
