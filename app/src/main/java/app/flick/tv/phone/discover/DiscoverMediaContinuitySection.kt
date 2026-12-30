// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OndemandVideo
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SkipNext
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.res.stringResource
import app.flick.tv.home.EveningQuickPresets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.PhoneContinuityCard
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.JellyfinRecItem
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.recommendation.EveningPresetSelector
import de.faserf.videohub.VideoHubItem

internal const val WATCH_FILTER_VIDEOS = "videos"

/**
 * Resolves the filtered Watch & Continue video + Jellyfin lists for a given preset.
 * Pure helper so unit tests can assert that non-"all" Jellyfin presets never leak videoItems.
 */
internal fun resolveWatchAndContinueItems(
    videoItems: List<VideoHubItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    selectedPreset: String,
    surpriseSeed: Int = 0,
): Pair<List<VideoHubItem>, List<JellyfinRecItem>> {
    val rawKey = selectedPreset.trim().lowercase()
    if (rawKey == WATCH_FILTER_VIDEOS) {
        return videoItems.take(8) to emptyList()
    }
    val key = EveningPresetSelector.normalizePresetId(rawKey)
    return when {
        key == "all" -> when {
            jellyfinRecs.isEmpty() -> videoItems.take(8) to emptyList()
            videoItems.isEmpty() -> emptyList<VideoHubItem>() to jellyfinRecs.take(8)
            else -> videoItems.take(4) to jellyfinRecs.take(8)
        }
        key == EveningQuickPresets.SURPRISE_ID -> {
            if (jellyfinRecs.isEmpty()) emptyList<VideoHubItem>() to emptyList()
            else {
                val idx = ((surpriseSeed % jellyfinRecs.size) + jellyfinRecs.size) % jellyfinRecs.size
                emptyList<VideoHubItem>() to listOf(jellyfinRecs[idx])
            }
        }
        else -> emptyList<VideoHubItem>() to EveningQuickPresets.filterItems(jellyfinRecs, key).take(8)
    }
}

@Immutable
internal data class DiscoverMiniDeckSlice(
    val trackId: String = "",
    val title: String = "",
    val artist: String = "",
    val artworkUrl: String = "",
    val uri: String = "",
    val durationMs: Long = 0L,
    val isPlaying: Boolean = false,
    val shuffle: Boolean = false,
    val queueIds: List<String> = emptyList(),
)

/**
 * Media & TV Continuity section: Music Deck + active TV peer continuity + 16:9 Watch & Continue strip.
 */
@Composable
internal fun DiscoverMediaContinuitySection(
    deck: DiscoverMiniDeckSlice,
    playbackController: FaserfPlaybackController?,
    videoItems: List<VideoHubItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    german: Boolean,
    onOpenMusic: () -> Unit,
    onOpenVideoItem: (VideoHubItem) -> Unit,
    onOpenJellyfinItem: (JellyfinRecItem) -> Unit,
    onRequestHandoff: (UniversalHandoffPayload) -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        PhoneContinuityCard()

        if (deck.title.isNotBlank() || deck.isPlaying) {
            Surface(
                onClick = onOpenMusic,
                shape = RoundedCornerShape(24.dp),
                color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth()
                        .background(Brush.horizontalGradient(listOf(cs.primary.copy(alpha = 0.2f), Color.Transparent)))
                        .padding(14.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(modifier = Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(cs.surfaceContainerHighest), contentAlignment = Alignment.Center) {
                            if (deck.artworkUrl.isNotBlank()) {
                                val req = remember(deck.artworkUrl) { ImageRequest.Builder(ctx).data(deck.artworkUrl).size(144, 144).crossfade(false).build() }
                                AsyncImage(model = req, contentDescription = deck.title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                            } else Icon(Icons.Rounded.MusicNote, null, tint = cs.primary)
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            Text(deck.title.ifBlank { "Now Playing" }, color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(deck.artist.ifBlank { "Music Hub" }, color = cs.onSurfaceVariant, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (playbackController != null) {
                            IconButton(onClick = { playbackController.togglePlayPause() }, modifier = Modifier.size(48.dp).clip(CircleShape).background(cs.surfaceContainerHighest)) {
                                Icon(if (deck.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, contentDescription = if (deck.isPlaying) "Pause" else "Play", tint = cs.onSurface)
                            }
                            IconButton(onClick = { playbackController.skipNext() }, modifier = Modifier.size(48.dp).clip(CircleShape).background(cs.surfaceContainer)) {
                                Icon(Icons.Rounded.SkipNext, contentDescription = "Next", tint = cs.onSurface)
                            }
                        }
                        IconButton(
                            onClick = {
                                val ids = deck.queueIds.ifEmpty { listOf(deck.trackId.ifBlank { "current" }) }
                                onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.MUSIC_AUDIO, deck.title, deck.artist, deck.artworkUrl, streamUrl = deck.uri, contentType = "audio/mpeg", durationMs = deck.durationMs, isPlaying = deck.isPlaying, trackIds = ids, startIndex = ids.indexOf(deck.trackId).coerceAtLeast(0), shuffle = deck.shuffle))
                            },
                            modifier = Modifier.size(48.dp).clip(CircleShape).background(cs.primaryContainer.copy(alpha = 0.7f)),
                        ) { Icon(Icons.Rounded.Cast, contentDescription = "Cast music", tint = cs.onPrimaryContainer, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
        }

        if (videoItems.isNotEmpty() || jellyfinRecs.isNotEmpty()) {
            var selectedPreset by rememberSaveable { mutableStateOf("all") }
            var surpriseNonce by rememberSaveable { mutableIntStateOf(0) }
            val cardsScrollState = rememberScrollState()
            val normalizedSelected = if (selectedPreset == WATCH_FILTER_VIDEOS) WATCH_FILTER_VIDEOS else EveningPresetSelector.normalizePresetId(selectedPreset)
            val (filteredVideos, filteredRecs) = remember(videoItems, jellyfinRecs, normalizedSelected, surpriseNonce) {
                resolveWatchAndContinueItems(videoItems, jellyfinRecs, normalizedSelected, surpriseNonce)
            }
            LaunchedEffect(normalizedSelected, surpriseNonce) {
                cardsScrollState.scrollTo(0)
            }
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Icon(Icons.Rounded.OndemandVideo, null, tint = cs.error, modifier = Modifier.size(16.dp))
                Text(if (german) "Weiterschauen & Mehr" else "Watch & Continue", color = cs.onSurface, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            if (jellyfinRecs.isNotEmpty()) {
                val visiblePresets = remember(jellyfinRecs, normalizedSelected) {
                    EveningQuickPresets.visibleOptions(jellyfinRecs, if (normalizedSelected == WATCH_FILTER_VIDEOS) "all" else normalizedSelected)
                }
                Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    visiblePresets.forEach { opt ->
                        val isSelected = normalizedSelected == opt.id
                        FilterChip(
                            selected = isSelected,
                            onClick = {
                                if (opt.id == EveningQuickPresets.SURPRISE_ID) {
                                    selectedPreset = EveningQuickPresets.SURPRISE_ID
                                    surpriseNonce++
                                } else {
                                    selectedPreset = if (isSelected) "all" else opt.id
                                }
                            },
                            label = { Text(stringResource(opt.labelRes), maxLines = 1) },
                        )
                    }
                    if (videoItems.isNotEmpty()) {
                        val videosSelected = normalizedSelected == WATCH_FILTER_VIDEOS
                        FilterChip(
                            selected = videosSelected,
                            onClick = { selectedPreset = if (videosSelected) "all" else WATCH_FILTER_VIDEOS },
                            label = { Text(if (german) "Videos" else "Videos", maxLines = 1) },
                        )
                    }
                }
            }
            if (filteredVideos.isEmpty() && filteredRecs.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = cs.surfaceContainerHigh.copy(alpha = 0.65f),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text(
                            text = if (german) "Keine Einträge in diesem Filter." else "No items match this filter.",
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                        )
                        FilterChip(
                            selected = false,
                            onClick = { selectedPreset = "all" },
                            label = { Text(if (german) "Alle zeigen" else "Show all", maxLines = 1) },
                        )
                    }
                }
            } else {
                Row(modifier = Modifier.horizontalScroll(cardsScrollState), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    filteredVideos.forEach { vid ->
                        DiscoverMediaCard(vid.title, vid.channelName.orEmpty().ifBlank { "Video" }, vid.thumbnailUrl, vid.videoId.ifBlank { vid.watchUrl }, { onOpenVideoItem(vid) }) {
                            onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.VIDEO_YOUTUBE, vid.title, vid.channelName.orEmpty(), vid.thumbnailUrl.orEmpty(), videoId = vid.videoId, itemId = vid.id))
                        }
                    }
                    filteredRecs.forEach { rec ->
                        val newEpTag = if (rec.newRegularEpisodeCount > 0) "+${rec.newRegularEpisodeCount} ${if (german) "NEU" else "NEW"}" else if (rec.hasNewEpisodesWithin30d) (if (german) "Neue Folge" else "New Ep") else null
                        val ratingTag = rec.imdb.takeIf { it.isNotBlank() }?.let { "★ $it" }
                        val sub = listOfNotNull(newEpTag, ratingTag, rec.year.ifBlank { null }, rec.reasonTag.ifBlank { null }).joinToString(" · ").ifBlank { "Cinema" }
                        DiscoverMediaCard(rec.title, sub, rec.backdropUrl, null, { onOpenJellyfinItem(rec) }) {
                            onRequestHandoff(UniversalHandoffPayload(HandoffContentKind.CINEMA_VIDEO, rec.title, rec.subtitle, rec.backdropUrl, itemId = rec.id))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DiscoverMediaCard(
    title: String,
    subtitle: String,
    thumbUrl: String?,
    videoIdForPreview: String?,
    onClick: () -> Unit,
    onCast: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(20.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = Modifier.width(216.dp),
    ) {
        Column {
            Box(modifier = Modifier.fillMaxWidth().height(120.dp).background(cs.surfaceContainerLowest)) {
                if (!thumbUrl.isNullOrBlank()) {
                    val req = remember(thumbUrl) { ImageRequest.Builder(ctx).data(thumbUrl).size(512, 288).crossfade(false).build() }
                    AsyncImage(model = req, contentDescription = title, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                Box(
                    modifier = Modifier.align(Alignment.BottomEnd).size(48.dp).clip(CircleShape).clickable { onCast() },
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier.size(32.dp).clip(CircleShape).background(cs.surface.copy(alpha = 0.82f)),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Rounded.Cast, contentDescription = "Cast to TV", tint = cs.primary, modifier = Modifier.size(16.dp)) }
                }
            }
            Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                Text(title, color = cs.onSurface, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(subtitle, color = cs.onSurfaceVariant, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}
