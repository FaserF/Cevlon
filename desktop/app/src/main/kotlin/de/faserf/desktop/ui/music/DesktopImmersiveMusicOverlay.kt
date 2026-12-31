// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.QueueMusic
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.media.FaserfDesktopWaveformBar
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.formatVideoTimestamp
import de.faserf.desktop.ui.DesktopColors

/**
 * Full-screen Desktop immersive music player overlay with gradient backdrop, waveform scrubber,
 * A-B loop nudge, synced lyrics / queue toggle, and Audio Lab hook.
 */
@Composable
fun DesktopImmersiveMusicOverlay(
    music: DesktopMusicController,
    onOpenAudioLab: () -> Unit,
    onDismiss: () -> Unit,
) {
    val st by music.state.collectAsState()
    val track = st.currentTrack ?: return
    val liked = track.id in st.likedIds
    val trackKey = track.id.ifBlank { track.title }
    var showQueue by remember { mutableStateOf(false) }
    var abStartSec by remember(trackKey) { mutableStateOf<Double?>(null) }
    var abEndSec by remember(trackKey) { mutableStateOf<Double?>(null) }
    val latestPosSec by rememberUpdatedState(st.positionSec)
    val latestPlaying by rememberUpdatedState(st.isPlaying)
    LaunchedEffect(trackKey, abStartSec, abEndSec) {
        val a = abStartSec ?: return@LaunchedEffect
        val b = abEndSec ?: return@LaunchedEffect
        if (b <= a) return@LaunchedEffect
        var hasSeeked = false
        var lastSeekNs = 0L
        while (true) {
            delay(200L)
            val nowNs = System.nanoTime()
            if (latestPlaying && latestPosSec >= b && (!hasSeeked || (nowNs - lastSeekNs) > 600_000_000L)) {
                hasSeeked = true
                lastSeekNs = nowNs
                music.seekTo(a)
            }
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.radialGradient(
                    colors = listOf(Color(0xFF1E293B), Color(0xFF0B1120), Color(0xFF05070D)),
                ),
            )
            .padding(32.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Now Playing",
                    color = DesktopColors.TextMuted,
                    style = MaterialTheme.typography.titleMedium,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AssistChip(
                        onClick = { showQueue = !showQueue },
                        leadingIcon = { Icon(if (showQueue) Icons.Default.Lyrics else Icons.Default.QueueMusic, null, modifier = Modifier.size(16.dp)) },
                        label = { Text(if (showQueue) "Lyrics" else "Queue (${st.queue.size})") },
                    )
                    IconButton(onClick = onOpenAudioLab) {
                        Icon(Icons.Default.Tune, "Audio Lab", tint = DesktopColors.TextPrimary)
                    }
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Default.Close, "Close overlay", tint = DesktopColors.TextPrimary)
                    }
                }
            }

            Row(modifier = Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
                Column(
                    modifier = Modifier.weight(0.46f).fillMaxHeight(),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Surface(
                        modifier = Modifier.size(300.dp),
                        shape = RoundedCornerShape(24.dp),
                        color = DesktopColors.SurfaceGlass,
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(
                                text = track.title.take(2).uppercase(),
                                color = DesktopColors.Accent,
                                fontSize = 64.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Spacer(Modifier.height(24.dp))
                    Text(
                        text = track.title,
                        color = DesktopColors.TextPrimary,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = listOf(track.artist, track.album).filter { it.isNotBlank() }.joinToString(" · "),
                        color = DesktopColors.TextMuted,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val activeMiniLyric = st.prefetchedLyrics.lastOrNull { it.timeMs <= (st.positionSec * 1000.0).toLong() }?.text?.trim().orEmpty()
                    if (activeMiniLyric.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = activeMiniLyric,
                            color = DesktopColors.TextPrimary.copy(alpha = 0.88f),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                    if (st.durationSec > 0.0) {
                        FaserfDesktopWaveformBar(
                            positionSec = st.positionSec,
                            durationSec = st.durationSec,
                            onSeekSec = { target -> music.seekTo(target) },
                            seed = track.id.ifBlank { track.title },
                            showTimestamps = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        AssistChip(
                            onClick = {
                                if (abStartSec == null) {
                                    if (st.positionSec.isFinite()) abStartSec = st.positionSec
                                } else if (abEndSec == null) {
                                    val startA = abStartSec ?: 0.0
                                    val maxB = if (st.durationSec.isFinite() && st.durationSec > 0.0) st.durationSec else Double.MAX_VALUE
                                    if (maxB > startA + 0.5 && st.positionSec.isFinite()) {
                                        abEndSec = minOf(maxB, st.positionSec.coerceAtLeast(startA + 1.0))
                                    } else {
                                        abStartSec = null
                                    }
                                } else {
                                    abStartSec = null; abEndSec = null
                                }
                            },
                            label = {
                                Text(
                                    when {
                                        abStartSec == null -> "Set A"
                                        abEndSec == null -> "A ${formatVideoTimestamp(abStartSec!!)} · Set B"
                                        else -> "A-B ${formatVideoTimestamp(abStartSec!!)}–${formatVideoTimestamp(abEndSec!!)}"
                                    },
                                )
                            },
                        )
                        if (abStartSec != null) {
                            AssistChip(onClick = { abStartSec = ((abStartSec ?: 0.0) - 1.0).coerceAtLeast(0.0) }, label = { Text("A-1s") })
                            AssistChip(
                                onClick = {
                                    val endB = abEndSec
                                    val nextA = (abStartSec ?: 0.0) + 1.0
                                    abStartSec = when {
                                        endB != null -> nextA.coerceAtMost((endB - 1.0).coerceAtLeast(0.0))
                                        st.durationSec > 0.0 -> nextA.coerceAtMost((st.durationSec - 1.0).coerceAtLeast(0.0))
                                        else -> nextA
                                    }
                                },
                                label = { Text("A+1s") },
                            )
                        }
                        if (abEndSec != null) {
                            AssistChip(onClick = { abEndSec = ((abEndSec ?: 0.0) - 1.0).coerceAtLeast((abStartSec ?: 0.0) + 1.0) }, label = { Text("B-1s") })
                            AssistChip(onClick = { abEndSec = ((abEndSec ?: 0.0) + 1.0).coerceAtMost(st.durationSec.coerceAtLeast(1.0)) }, label = { Text("B+1s") })
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        IconButton(onClick = { music.toggleShuffle() }) {
                            Icon(Icons.Default.Shuffle, "Shuffle", tint = if (st.shuffle) DesktopColors.Accent else DesktopColors.TextMuted)
                        }
                        IconButton(onClick = { music.previous() }) {
                            Icon(Icons.Default.SkipPrevious, "Previous", tint = DesktopColors.TextPrimary, modifier = Modifier.size(30.dp))
                        }
                        IconButton(
                            onClick = { music.togglePlayPause() },
                            modifier = Modifier.size(56.dp).clip(CircleShape).background(DesktopColors.AccentSecondary),
                        ) {
                            Icon(if (st.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow, "Play/Pause", tint = DesktopColors.OnSuccess, modifier = Modifier.size(32.dp))
                        }
                        IconButton(onClick = { music.next() }) {
                            Icon(Icons.Default.SkipNext, "Next", tint = DesktopColors.TextPrimary, modifier = Modifier.size(30.dp))
                        }
                        IconButton(onClick = { music.cycleRepeatMode() }) {
                            Icon(Icons.Default.Repeat, "Repeat", tint = if (st.repeatMode != "off") DesktopColors.Accent else DesktopColors.TextMuted)
                        }
                        IconButton(onClick = { music.toggleLike(track.id) }) {
                            Icon(if (liked) Icons.Default.Favorite else Icons.Default.FavoriteBorder, "Like", tint = if (liked) DesktopColors.Danger else DesktopColors.TextPrimary)
                        }
                    }
                }

                Surface(
                    modifier = Modifier.weight(0.54f).fillMaxHeight(),
                    shape = RoundedCornerShape(20.dp),
                    color = DesktopColors.SurfaceGlass,
                ) {
                    AnimatedContent(
                        targetState = showQueue,
                        transitionSpec = { fadeIn().togetherWith(fadeOut()) },
                        label = "desktop_music_side_pane",
                    ) { queueMode ->
                        if (queueMode) {
                            LazyColumn(modifier = Modifier.fillMaxSize().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                itemsIndexed(st.queue, key = { idx, t -> "${idx}_${t.id}" }) { idx, qTrack ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(if (qTrack.id == track.id) DesktopColors.Accent.copy(alpha = 0.2f) else Color.Transparent)
                                            .clickable { music.playTrack(qTrack, st.queue) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text("${idx + 1}", color = DesktopColors.TextMuted, modifier = Modifier.width(28.dp))
                                        Column(Modifier.weight(1f)) {
                                            Text(qTrack.title, color = DesktopColors.TextPrimary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(qTrack.artist, color = DesktopColors.TextMuted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        } else {
                            Box(modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp), contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (st.prefetchedLyrics.isEmpty()) "No synced lyrics loaded for this track" else st.prefetchedLyrics.joinToString("\n") { it.text },
                                    color = DesktopColors.TextPrimary,
                                    fontSize = 20.sp,
                                    lineHeight = 32.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
