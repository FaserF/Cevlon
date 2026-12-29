// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.VolumeDown
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Computer
import androidx.compose.material.icons.rounded.Forward10
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.SettingsRemote
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material.icons.rounded.SkipPrevious
import androidx.compose.material.icons.rounded.Tv
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.TvRemoteSessionCoordinator
import coil.compose.AsyncImage
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.TargetDeviceKind
import de.faserf.designsystem.media.formatPlaybackSpeed
import de.faserf.designsystem.media.isWidescreenArtwork

/**
 * Expanded adaptive media control sheet opened from the Phone bottom Media Control pill.
 * Provides live device switching (`Phone · TV · PC`), adaptive controls per media kind
 * (Music, Video/YT/SmartTube, Movie/Series/Cinema/Netflix, Podcast, Generic TV), Handoff
 * push/pull actions, TV Volume, and a collapsible D-pad drawer.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhoneExpandedMediaSheet(
    ecosystem: FaserfEcosystemHost,
    targets: List<NowPlayingEnvelope>,
    active: NowPlayingEnvelope,
    onSelectTarget: (String) -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrev: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekDelta: (Long) -> Unit,
    onVolumeStep: (Int) -> Unit,
    onCycleSpeed: () -> Unit,
    onOpenHandoff: () -> Unit,
    onPullHere: () -> Unit,
    onDismiss: () -> Unit,
    onRemoteKey: (String) -> Unit = { TvRemoteSessionCoordinator.sendRemoteKey(it) },
    onMute: () -> Unit = { TvRemoteSessionCoordinator.sendMediaCommand("mute") },
    onOpenRemoteApp: () -> Unit = { TvRemoteSessionCoordinator.sendMediaCommand("open_active_app") },
    resolvedArtwork: ResolvedMediaArtwork? = null,
) {
    val cs = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val isRemoteTv = active.targetDeviceKind == TargetDeviceKind.TV
    val hapticClick: (() -> Unit) -> () -> Unit = { action ->
        {
            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            action()
        }
    }
    var showDpad by remember(active.targetDeviceId, active.controlKind) {
        mutableStateOf(active.controlKind == MediaControlKind.TV_REMOTE_GENERIC || (isRemoteTv && active.durationMs == 0L))
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        containerColor = cs.surfaceContainerHigh,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (targets.size > 1 || isRemoteTv) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(targets, key = { it.targetDeviceId.ifBlank { it.sessionFingerprint } }) { item ->
                        val selected = item.targetDeviceId == active.targetDeviceId
                        val icon = when (item.targetDeviceKind) {
                            TargetDeviceKind.TV -> Icons.Rounded.Tv
                            TargetDeviceKind.DESKTOP -> Icons.Rounded.Computer
                            TargetDeviceKind.LOCAL -> Icons.Rounded.PhoneAndroid
                        }
                        Surface(
                            shape = RoundedCornerShape(999.dp),
                            color = if (selected) cs.primaryContainer else cs.surfaceContainerHighest,
                            border = if (selected) BorderStroke(1.dp, cs.primary) else null,
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .clickable { onSelectTarget(item.targetDeviceId) },
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(icon, null, tint = if (selected) cs.onPrimaryContainer else cs.onSurfaceVariant, modifier = Modifier.size(16.dp))
                                Text(
                                    text = listOf(item.targetDeviceName, item.appLabel)
                                        .map { it.trim() }
                                        .filter { it.isNotBlank() && !it.equals("Device", ignoreCase = true) }
                                        .distinctBy { it.lowercase() }
                                        .joinToString(" · ")
                                        .ifBlank { "TV" },
                                    fontSize = 12.sp,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) cs.onPrimaryContainer else cs.onSurface,
                                    maxLines = 1,
                                )
                            }
                        }
                    }
                }
            }

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                val isWide = active.controlKind.isWidescreenArtwork()
                Box(
                    modifier = Modifier
                        .width(if (isWide) 88.dp else 64.dp)
                        .height(if (isWide) 52.dp else 64.dp)
                        .clip(RoundedCornerShape(if (isWide) 11.dp else 14.dp))
                        .background(cs.surfaceContainerHighest),
                    contentAlignment = Alignment.Center,
                ) {
                    when {
                        resolvedArtwork?.hasArtwork == true -> SmartMediaArtworkImage(
                            artwork = resolvedArtwork,
                            contentDescription = active.title,
                        )
                        active.artworkUrl.isNotBlank() -> AsyncImage(
                            model = active.artworkUrl,
                            contentDescription = active.title,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.width(if (isWide) 88.dp else 64.dp).height(if (isWide) 52.dp else 64.dp),
                        )
                        else -> Icon(
                            imageVector = if (isRemoteTv) Icons.Rounded.Tv else Icons.Rounded.MusicNote,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(28.dp),
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    val headerTitle = active.title.ifBlank { active.targetDeviceName.ifBlank { active.appLabel.ifBlank { "Now Playing" } } }
                    val headerSubtitle = if (active.title.isBlank()) {
                        active.subtitle.ifBlank { "Ready · Controls & Handoff" }
                    } else {
                        active.subtitle.ifBlank { active.sourceLabel }
                    }
                    Text(
                        text = headerTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = headerSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = hapticClick {
                    if (isRemoteTv) onOpenRemoteApp()
                    else RemoteMediaSessionRepository.openExpandedTarget(ecosystem, active)
                    onDismiss()
                }) {
                    Icon(Icons.Rounded.OpenInNew, contentDescription = "Open player")
                }
            }

            if (active.durationMs > 0L) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { active.progressFraction },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp)
                            .clip(RoundedCornerShape(2.dp)),
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(formatMs(active.positionMs), fontSize = 11.sp, color = cs.onSurfaceVariant)
                        Text(formatMs(active.durationMs), fontSize = 11.sp, color = cs.onSurfaceVariant)
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (active.controlKind) {
                    MediaControlKind.MUSIC -> {
                        IconButton(onClick = onSkipPrev, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.SkipPrevious, "Previous", modifier = Modifier.size(28.dp))
                        }
                        BigPlayPauseButton(active.isPlaying, onTogglePlayPause)
                        IconButton(onClick = onSkipNext, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.SkipNext, "Next", modifier = Modifier.size(28.dp))
                        }
                    }
                    MediaControlKind.VIDEO_YT -> {
                        IconButton(onClick = { onSeekDelta(-10_000L) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Replay10, "-10s", modifier = Modifier.size(28.dp))
                        }
                        BigPlayPauseButton(active.isPlaying, onTogglePlayPause)
                        IconButton(onClick = { onSeekDelta(10_000L) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Forward10, "+10s", modifier = Modifier.size(28.dp))
                        }
                        IconButton(onClick = onSkipNext, modifier = Modifier.size(44.dp)) {
                            Icon(Icons.Rounded.SkipNext, "Next", modifier = Modifier.size(24.dp))
                        }
                    }
                    MediaControlKind.MOVIE_SERIES -> {
                        IconButton(onClick = { onSeekDelta(-10_000L) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Replay10, "-10s", modifier = Modifier.size(28.dp))
                        }
                        BigPlayPauseButton(active.isPlaying, onTogglePlayPause)
                        IconButton(onClick = { onSeekDelta(30_000L) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Forward30, "+30s", modifier = Modifier.size(28.dp))
                        }
                    }
                    MediaControlKind.PODCAST -> {
                        IconButton(onClick = { onSeekDelta(-15_000L) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Replay10, "-15s", modifier = Modifier.size(28.dp))
                        }
                        BigPlayPauseButton(active.isPlaying, onTogglePlayPause)
                        IconButton(onClick = { onSeekDelta(30_000L) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.Rounded.Forward30, "+30s", modifier = Modifier.size(28.dp))
                        }
                        FilledTonalButton(onClick = onCycleSpeed) {
                            Text(formatPlaybackSpeed(active.playbackSpeed))
                        }
                    }
                    MediaControlKind.TV_REMOTE_GENERIC,
                    MediaControlKind.LIVE_TV -> {
                        IconButton(onClick = { onVolumeStep(-1) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down", modifier = Modifier.size(28.dp))
                        }
                        BigPlayPauseButton(active.isPlaying, onTogglePlayPause)
                        IconButton(onClick = { onVolumeStep(1) }, modifier = Modifier.size(48.dp)) {
                            Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up", modifier = Modifier.size(28.dp))
                        }
                    }
                }
            }

            if (isRemoteTv) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = hapticClick { onVolumeStep(-1) }) { Icon(Icons.AutoMirrored.Rounded.VolumeDown, "Volume down") }
                    IconButton(onClick = hapticClick(onMute)) { Icon(Icons.AutoMirrored.Rounded.VolumeMute, "Mute") }
                    IconButton(onClick = hapticClick { onVolumeStep(1) }) { Icon(Icons.AutoMirrored.Rounded.VolumeUp, "Volume up") }
                    TextButton(onClick = hapticClick { showDpad = !showDpad }) {
                        Icon(Icons.Rounded.SettingsRemote, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text(if (showDpad) "Hide D-pad" else "TV D-pad")
                    }
                }
            }

            AnimatedVisibility(visible = showDpad) {
                TvMiniDpadBlock(onRemoteKey = { key -> hapticClick { onRemoteKey(key) }() })
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (active.targetDeviceKind != TargetDeviceKind.LOCAL) {
                    FilledTonalButton(onClick = { onPullHere(); onDismiss() }, modifier = Modifier.weight(1f)) {
                        Icon(Icons.Rounded.PhoneAndroid, null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.media_pull_here), maxLines = 1)
                    }
                }
                OutlinedButton(onClick = { onOpenHandoff(); onDismiss() }, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Rounded.Cast, null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text(stringResource(R.string.media_handoff), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun BigPlayPauseButton(isPlaying: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    IconButton(
        onClick = onClick,
        modifier = Modifier
            .size(58.dp)
            .clip(CircleShape)
            .background(cs.primary),
    ) {
        Icon(
            imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            contentDescription = if (isPlaying) "Pause" else "Play",
            tint = cs.onPrimary,
            modifier = Modifier.size(30.dp),
        )
    }
}

@Composable
private fun TvMiniDpadBlock(onRemoteKey: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cs.surfaceContainerHighest.copy(alpha = 0.65f),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IconButton(onClick = { onRemoteKey("DPAD_UP") }) { Icon(Icons.Rounded.KeyboardArrowUp, "Up") }
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { onRemoteKey("DPAD_LEFT") }) { Icon(Icons.Rounded.KeyboardArrowLeft, "Left") }
                FilledTonalButton(onClick = { onRemoteKey("DPAD_CENTER") }) { Text("OK") }
                IconButton(onClick = { onRemoteKey("DPAD_RIGHT") }) { Icon(Icons.Rounded.KeyboardArrowRight, "Right") }
            }
            IconButton(onClick = { onRemoteKey("DPAD_DOWN") }) { Icon(Icons.Rounded.KeyboardArrowDown, "Down") }
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                IconButton(onClick = { onRemoteKey("BACK") }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                IconButton(onClick = { onRemoteKey("HOME") }) { Icon(Icons.Rounded.Home, "Home") }
                IconButton(onClick = { onRemoteKey("MENU") }) { Icon(Icons.Rounded.Menu, "Menu") }
            }
        }
    }
}

private fun formatMs(ms: Long): String {
    val s = (ms / 1000L).coerceAtLeast(0L)
    val h = s / 3600L
    val m = (s % 3600L) / 60L
    val sec = s % 60L
    return if (h > 0L) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
}
