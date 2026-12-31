// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfGlassCard
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.desktop.state.DesktopMiniBarTrack
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.DesktopPodcastEpisode
import de.faserf.desktop.state.DesktopPodcastSubscription
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.ProviderPill
import kotlinx.coroutines.launch
import de.faserf.desktop.i18n.tr

/** Short-form Music Samples preview feed panel. */
@Composable
fun MusicSamplesPanel(baseUrl: String, musicCtl: DesktopMusicController) {
    val palette = LocalFaserfPalette.current
    var samples by remember { mutableStateOf<List<DesktopMiniBarTrack>>(emptyList()) }
    LaunchedEffect(baseUrl) {
        if (baseUrl.isNotBlank()) samples = musicCtl.parityClient.fetchSamples(baseUrl)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("desk_ui_samples_feed"), color = palette.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        if (samples.isEmpty()) {
            Text(tr("desk_ui_no_samples"), color = palette.textMuted, style = MaterialTheme.typography.bodySmall)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                itemsIndexed(
                    samples,
                    key = { index, track -> "smp:${track.id.ifBlank { "idx" }}:$index" },
                ) { _, track ->
                    FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(track.title, color = palette.text, fontWeight = FontWeight.SemiBold)
                                Text("${track.artist} · ${track.durationSec.toInt()}s preview", color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                OutlinedButton(onClick = { musicCtl.toggleLike(track.id) }) { Text(tr("desk_save")) }
                                Button(onClick = { musicCtl.playTrack(track) }) { Text(tr("desk_ui_play_full")) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Dynamic multi-artist Radio Tuner panel. */
@Composable
fun MusicRadioTunerPanel(baseUrl: String, musicCtl: DesktopMusicController) {
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    var seedsInput by remember { mutableStateOf("") }
    var variety by remember { mutableStateOf("blend") }
    var mood by remember { mutableStateOf("any") }
    var results by remember { mutableStateOf<List<DesktopMiniBarTrack>>(emptyList()) }

    FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("desk_ui_dynamic_radio_tuner"), color = palette.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            OutlinedTextField(
                value = seedsInput,
                onValueChange = { seedsInput = it },
                label = { Text(tr("desk_ui_seed_artists_hint")) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("familiar" to "Familiar", "blend" to "Blend", "discover" to "Discover", "deep_cuts" to "Deep Cuts", "popular" to "Popular").forEach { (k, label) ->
                    ProviderPill(label, variety == k) { variety = k }
                }
            }
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("any" to "Any", "upbeat" to "Upbeat", "chill" to "Chill", "focus" to "Focus", "workout" to "Workout").forEach { (k, label) ->
                    ProviderPill(label, mood == k) { mood = k }
                }
            }
            Button(onClick = {
                scope.launch {
                    val seeds = seedsInput.split(",").map(String::trim).filter(String::isNotEmpty)
                    results = musicCtl.parityClient.fetchRadioTuner(baseUrl, seeds, variety, mood)
                    if (results.isNotEmpty()) musicCtl.playTrack(results.first(), results)
                }
            }) { Text(tr("desk_ui_start_tuned_radio")) }
            if (results.isNotEmpty()) {
                Text("Queued ${results.size} tuned track(s)", color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

/** Podcasts RSS/Atom subscriptions & episodes panel. */
@Composable
fun MusicPodcastsPanel(baseUrl: String, musicCtl: DesktopMusicController) {
    val palette = LocalFaserfPalette.current
    val scope = rememberCoroutineScope()
    var subs by remember { mutableStateOf<List<DesktopPodcastSubscription>>(emptyList()) }
    var episodes by remember { mutableStateOf<List<DesktopPodcastEpisode>>(emptyList()) }
    var feedInput by remember { mutableStateOf("") }

    LaunchedEffect(baseUrl) {
        if (baseUrl.isNotBlank()) subs = musicCtl.parityClient.fetchPodcastSubscriptions(baseUrl)
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("desk_ui_podcasts"), color = palette.text, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = feedInput,
                onValueChange = { feedInput = it },
                label = { Text(tr("desk_ui_rss_feed_url")) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(enabled = feedInput.startsWith("https://"), onClick = {
                scope.launch { episodes = musicCtl.parityClient.fetchPodcastFeed(baseUrl, feedInput.trim()) }
            }) { Text(tr("desk_ui_load_feed")) }
        }
        if (subs.isNotEmpty()) {
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                subs.forEach { sub ->
                    ProviderPill(sub.title, false) {
                        scope.launch { episodes = musicCtl.parityClient.fetchPodcastFeed(baseUrl, sub.feedUrl) }
                    }
                }
            }
        }
        if (episodes.isNotEmpty()) {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(episodes, key = { "pod:${it.id}" }) { ep ->
                    FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(ep.title, color = palette.text, fontWeight = FontWeight.Medium)
                                Text("${ep.durationSec / 60} min${if (ep.completed) " · Completed" else ""}", color = palette.textMuted, style = MaterialTheme.typography.labelSmall)
                            }
                            Button(onClick = {
                                musicCtl.playTrack(
                                    DesktopMiniBarTrack(id = "pod:${ep.id}", title = ep.title, artist = "Podcast", streamUrl = ep.audioUrl, artworkUrl = ep.artworkUrl, durationSec = ep.durationSec.toDouble(), provider = "podcast"),
                                )
                            }) { Text(tr("desk_play")) }
                        }
                    }
                }
            }
        }
        DesktopPreloadAndPortabilityCard(musicCtl)
    }
}

@Composable
private fun DesktopPreloadAndPortabilityCard(musicCtl: DesktopMusicController) {
    val palette = LocalFaserfPalette.current
    var showDialog by remember { mutableStateOf(false) }
    var capMb by remember { mutableStateOf(1024) }
    var preloadCount by remember { mutableStateOf(2) }
    FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Preload & Cache Policy (Count: $preloadCount, Cap: ${de.faserf.desktop.state.DesktopMusicParityEnhancements.formatBytesLabel(capMb)})", color = palette.text, style = MaterialTheme.typography.labelLarge)
            Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                de.faserf.desktop.state.DesktopMusicParityEnhancements.CAP_PRESETS_MB.forEach { preset ->
                    ProviderPill(de.faserf.desktop.state.DesktopMusicParityEnhancements.formatBytesLabel(preset), capMb == preset) { capMb = preset }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { preloadCount = (preloadCount - 1).coerceAtLeast(1) }) { Text(tr("desk_ui_preload_minus")) }
                OutlinedButton(onClick = { preloadCount = (preloadCount + 1).coerceAtMost(10) }) { Text(tr("desk_ui_preload_plus")) }
                Button(onClick = { showDialog = true }) { Text(tr("desk_ui_portability_diag")) }
            }
        }
    }
    if (showDialog) {
        DesktopPortabilityDialog(tracks = musicCtl.state.value.queue, onDismiss = { showDialog = false })
    }
}
