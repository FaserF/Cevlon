// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Bedtime
import androidx.compose.material.icons.rounded.Forward30
import androidx.compose.material.icons.rounded.Podcasts
import androidx.compose.material.icons.rounded.Replay10
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.PolicyProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.state.PodcastCompletionPolicy
import de.faserf.mediahub.controller.loadPodcastFeed

private val PODCAST_SPEEDS = listOf(0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 2.0f, 2.5f, 3.0f)
private val SLEEP_PRESETS = listOf(0, 15, 30, 60)

/**
 * Open RSS/Atom Podcast section enforcing [FreeTierContentPolicy] (gated/paid shows hidden on Free)
 * with dedicated speed (`0.5x–3.0x`), `-15s/+30s` skip, and sleep-timer transport controls.
 */
@Composable
fun PodcastPlayerView(
    controller: FaserfPlaybackController,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val ui by controller.uiState.collectAsState()
    val posMs by controller.positionMsFlow.collectAsState()
    var podUrl by remember { mutableStateOf("") }

    val (spotifyTier, strictFree) = remember(ctx) {
        val vault = MusicCredentialVault.forContext(ctx)
        val tier = vault.readSpotify()?.effectiveTier ?: AccountTier.FREE
        tier to vault.readPrivacy().strictFreeTierFiltering
    }
    val allowPaidPodcasts = FreeTierContentPolicy.shouldShowItem(
        provider = PolicyProvider.SPOTIFY,
        tier = spotifyTier,
        isGatedEpisode = true,
        strictFreeTierFiltering = strictFree,
    )
    val isPlayingPodcast = ui.track?.source?.equals("podcast", ignoreCase = true) == true
    val visibleEpisodes = remember(ui.podcastEpisodes, allowPaidPodcasts) {
        if (allowPaidPodcasts) ui.podcastEpisodes
        else ui.podcastEpisodes.filterNot { ep ->
            ep.description.contains("subscribers only", ignoreCase = true) ||
                ep.description.contains("exclusive", ignoreCase = true)
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.78f))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Rounded.Podcasts, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(stringResource(R.string.mediahub_podcasts_rss_atom), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            }
            if (!allowPaidPodcasts) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Color(0xFF22C55E).copy(alpha = 0.18f))
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(Icons.Rounded.Shield, null, tint = Color(0xFF22C55E), modifier = Modifier.size(12.dp))
                    Text(stringResource(R.string.media_free_tier_safe), color = Color(0xFF86EFAC), fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = podUrl,
                onValueChange = { podUrl = it },
                label = { Text(stringResource(R.string.media_podcast_feed_hint)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = podUrl.trim().startsWith("https://"),
                onClick = { controller.loadPodcastFeed(podUrl.trim()) },
            ) {
                Text(stringResource(R.string.mediahub_load))
            }
        }

        if (isPlayingPodcast) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { controller.seekToMs((posMs - 15_000L).coerceAtLeast(0L)) }) {
                        Icon(Icons.Rounded.Replay10, "Back 15s", tint = Color.White)
                    }
                    Text(
                        "${"%.2g".format(ui.playbackSpeed)}x · ${ui.track?.title.orEmpty()}",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).padding(horizontal = 6.dp),
                    )
                    IconButton(onClick = { controller.seekToMs((posMs + 30_000L).coerceAtMost(ui.durationMs.coerceAtLeast(posMs + 30_000L))) }) {
                        Icon(Icons.Rounded.Forward30, "Forward 30s", tint = Color.White)
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(PODCAST_SPEEDS, key = { it }) { sp ->
                        FilterChip(
                            selected = kotlin.math.abs(ui.playbackSpeed - sp) < 0.01f,
                            onClick = { controller.setSpeedAndPitch(sp, 1.0f) },
                            label = { Text("${sp}x", fontSize = 11.sp) },
                        )
                    }
                }
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    item(key = "sleep_icon") { Icon(Icons.Rounded.Bedtime, "Sleep timer", tint = Color.White.copy(alpha = 0.72f), modifier = Modifier.size(16.dp)) }
                    items(SLEEP_PRESETS, key = { it }) { mins ->
                        FilterChip(
                            selected = ui.sleepTimerMinutes == mins && !ui.sleepTimerEndOfTrack,
                            onClick = { controller.setSleepTimerMinutes(mins) },
                            label = { Text(if (mins == 0) "Off" else "${mins}m", fontSize = 11.sp) },
                        )
                    }
                    item(key = "trim_silence") {
                        FilterChip(
                            selected = ui.skipSilence,
                            onClick = { controller.setSkipSilence(!ui.skipSilence) },
                            label = { Text(stringResource(R.string.mediahub_trim_silence), fontSize = 11.sp) },
                        )
                    }
                }
            }
        }

        val episodeQueue = remember(visibleEpisodes) {
            visibleEpisodes.map { e ->
                PlaybackTrack(
                    id = "pod:${e.id}", uri = e.audioUrl, title = e.title,
                    artist = "Podcast", album = "Open RSS", artworkUrl = e.artworkUrl,
                    durationMs = e.durationSec.coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L,
                    source = "podcast",
                )
            }
        }
        visibleEpisodes.forEachIndexed { idx, ep ->
            val durMs = ep.durationSec.coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L
            val progress = if (durMs > 0L) (ep.positionMs.toDouble() / durMs.toDouble()).toFloat().coerceIn(0f, 1f) else 0f
            val isDone = ep.completed || PodcastCompletionPolicy.isCompleted(ep.positionMs, durMs)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.45f))
                    .clickable {
                        controller.playTrack(episodeQueue[idx], episodeQueue)
                    }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text(ep.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(
                        if (isDone) "Played · ${(ep.durationSec / 60).coerceAtLeast(1)}m" else "${(ep.durationSec / 60).coerceAtLeast(1)}m",
                        color = if (isDone) MaterialTheme.colorScheme.primary else Color.White.copy(alpha = 0.65f),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(start = 8.dp),
                    )
                }
                if (progress > 0.01f) {
                    LinearProgressIndicator(
                        progress = { progress },
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                    )
                }
            }
        }
    }
}
