// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import de.faserf.designsystem.components.FaserfGlassSearchBar
import de.faserf.designsystem.media.SwipeableTrackRow
import de.faserf.designsystem.shell.MediaArtworkPlaceholder
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.pwaengine.EmergencyMediaService
import kotlinx.coroutines.delay

/** Non-intrusive banner suggesting the shared Emergency PWA after repeated native failures. */
@Composable
fun EmergencyPwaSuggestionBanner(
    providerFilter: MusicProviderFilter,
    onOpenPwa: (EmergencyMediaService) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val target = if (providerFilter == MusicProviderFilter.SPOTIFY) {
        EmergencyMediaService.SPOTIFY
    } else {
        EmergencyMediaService.YOUTUBE_MUSIC
    }
    Surface(
        color = Color(0xFF451A03).copy(alpha = 0.88f),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.WarningAmber, null, tint = Color(0xFFFBBF24), modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.media_native_hiccup_title), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    "Switch to ${target.displayName} fallback with your saved login.",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 11.sp,
                    maxLines = 2,
                )
            }
            Button(onClick = { onOpenPwa(target) }, contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp)) {
                Icon(Icons.Rounded.OpenInBrowser, null, modifier = Modifier.size(14.dp))
                Text(stringResource(R.string.media_open_web_action), fontSize = 11.sp)
            }
            IconButton(onClick = onDismiss, modifier = Modifier.size(28.dp)) {
                Icon(Icons.Rounded.Close, "Dismiss", tint = Color.White.copy(alpha = 0.7f), modifier = Modifier.size(16.dp))
            }
        }
    }
}

/** Compact 2×3 quick-resume artwork grid inspired by YouTube Music Speed Dial & Spotify Shortcuts. */
@Composable
fun SpeedDialGrid(
    tracks: List<PlaybackTrack>,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    modifier: Modifier = Modifier,
) {
    val picks = tracks.take(6)
    if (picks.isEmpty()) return
    val ctx = LocalContext.current
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.media_speed_dial), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        picks.chunked(2).forEach { pair ->
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                pair.forEach { track ->
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .height(56.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.75f))
                            .clickable { onPlay(track, tracks) }
                            .padding(end = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(Modifier.size(56.dp)) {
                            if (track.artworkUrl.isNotBlank()) {
                                AsyncImage(
                                    model = remember(track.artworkUrl, ctx) {
                                        ImageRequest.Builder(ctx).data(track.artworkUrl).crossfade(true).size(144, 144).build()
                                    },
                                    contentDescription = track.title,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(topStart = 12.dp, bottomStart = 12.dp)),
                                )
                            } else {
                                MediaArtworkPlaceholder(seedKey = "${track.artist}:${track.title}", glyph = Icons.Rounded.MusicNote, modifier = Modifier.fillMaxSize())
                            }
                        }
                        Text(
                            track.title,
                            color = Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
                if (pair.size == 1) Box(Modifier.weight(1f))
            }
        }
    }
}

/** Grouped 4-row horizontal Quick Picks pager with swipe-to-queue gestures. */
@Composable
fun QuickPicksSection(
    title: String,
    tracks: List<PlaybackTrack>,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    onPlayNext: (PlaybackTrack) -> Unit,
    onAddToQueue: (PlaybackTrack) -> Unit,
    onAddToPlaylist: (PlaybackTrack) -> Unit,
) {
    if (tracks.isEmpty()) return
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        tracks.take(8).forEach { track ->
            SwipeableTrackRow(
                onPlayNext = { onPlayNext(track) },
                onAddToQueue = { onAddToQueue(track) },
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f))
                        .clickable { onPlay(track, tracks) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.size(46.dp)) {
                        if (track.artworkUrl.isNotBlank()) {
                            AsyncImage(
                                model = remember(track.artworkUrl, ctx) {
                                    ImageRequest.Builder(ctx).data(track.artworkUrl).crossfade(true).size(138, 138).build()
                                },
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(10.dp)),
                            )
                        } else {
                            MediaArtworkPlaceholder(seedKey = "${track.artist}:${track.title}", glyph = Icons.Rounded.MusicNote, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Column(Modifier.weight(1f)) {
                        Text(track.title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    IconButton(onClick = { onAddToPlaylist(track) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(19.dp))
                    }
                    IconButton(onClick = { onPlayNext(track) }, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Rounded.QueuePlayNext, "Play next", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
                    }
                }
            }
        }
    }
}

/** Horizontal square-artwork shelf carousel with Coil crossfade. */
@Composable
fun HorizontalShelfCarousel(
    title: String,
    tracks: List<PlaybackTrack>,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
    if (tracks.isEmpty()) return
    val ctx = LocalContext.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(tracks.distinctBy { "${it.source}:${it.id}" }.take(18), key = { "shelf:${title}:${it.source}:${it.id}" }) { track ->
                Column(
                    modifier = Modifier
                        .width(132.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .clickable { onPlay(track, tracks) },
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.fillMaxWidth().aspectRatio(1f).clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)) {
                        if (track.artworkUrl.isNotBlank()) {
                            AsyncImage(
                                model = remember(track.artworkUrl, ctx) {
                                    ImageRequest.Builder(ctx).data(track.artworkUrl).crossfade(true).size(264, 264).build()
                                },
                                contentDescription = track.title,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize(),
                            )
                        } else {
                            MediaArtworkPlaceholder(seedKey = "${track.artist}:${track.title}", glyph = Icons.Rounded.MusicNote, modifier = Modifier.fillMaxSize())
                        }
                    }
                    Text(track.title, color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(track.artist, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Offline-first search view with debounced live autocomplete suggestions. */
@Composable
fun PhoneSearchSection(
    query: String,
    onQueryChange: (String) -> Unit,
    onSearch: (String) -> Unit,
    fetchSuggestions: suspend (String) -> List<String>,
    recentSearches: List<String>,
    results: List<PlaybackTrack>,
    error: String,
    accentColor: Color,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    onPlayNext: (PlaybackTrack) -> Unit,
    onAddToQueue: (PlaybackTrack) -> Unit,
    onAddToPlaylist: (PlaybackTrack) -> Unit,
) {
    var suggestions by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(query) {
        if (query.trim().length >= 2) {
            delay(220)
            suggestions = fetchSuggestions(query)
        } else {
            suggestions = emptyList()
        }
    }
    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        FaserfGlassSearchBar(
            query = query,
            onQueryChange = onQueryChange,
            onSubmit = { onSearch(query) },
            placeholder = "Search songs, artists, albums",
        )
        val chips = (if (suggestions.isNotEmpty()) suggestions else recentSearches.take(6)).distinct()
        if (chips.isNotEmpty()) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(chips, key = { it }) { term ->
                    FilterChip(
                        selected = false,
                        onClick = { onQueryChange(term); onSearch(term) },
                        leadingIcon = if (suggestions.isEmpty()) {
                            { Icon(Icons.Rounded.History, null, modifier = Modifier.size(14.dp)) }
                        } else null,
                        label = { Text(term, maxLines = 1, fontSize = 11.5.sp) },
                    )
                }
            }
        }
        if (results.isEmpty() && error.isNotBlank()) {
            Box(Modifier.weight(1f).fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
            }
        } else if (results.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.media_search_music_hint), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 13.sp)
            }
        } else {
            if (error.isNotBlank()) {
                Text(error, color = MaterialTheme.colorScheme.error, fontSize = 11.5.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                contentPadding = PaddingValues(bottom = de.faserf.designsystem.components.LocalBottomBarInsetDp.current + 24.dp),
            ) {
                items(results.distinctBy { "${it.source}:${it.id}" }, key = { "srch:${it.source}:${it.id}" }) { track ->
                    SwipeableTrackRow(
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.85f))
                                .clickable { onPlay(track, results) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.MusicNote, null, tint = accentColor, modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text(track.title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${track.artist} · ${providerBadgeLabel(track.source)}", color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp, maxLines = 1)
                            }
                            IconButton(onClick = { onAddToPlaylist(track) }) {
                                Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add to playlist", tint = accentColor, modifier = Modifier.size(20.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}
