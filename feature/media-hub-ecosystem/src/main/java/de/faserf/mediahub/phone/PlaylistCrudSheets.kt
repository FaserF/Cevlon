// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistAdd
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.DownloadForOffline
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.util.UnstableApi
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.mediacore.providers.DirectPlaylistSummary
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.providerBadgeLabel
import de.faserf.mediahub.service.ExoDownloadService

/** Schedules resolved direct-URL tracks for offline caching via [ExoDownloadService]. */
@androidx.annotation.OptIn(UnstableApi::class)
fun FaserfPlaybackController.keepPlaylistTracksOffline(
    context: Context,
    tracks: List<PlaybackTrack>,
): Int {
    val resolved = tracks.mapNotNull { t -> t.uri.takeIf { it.startsWith("http") }?.let { t.id to it } }.toMap()
    if (resolved.isEmpty()) return 0
    return ExoDownloadService.enqueuePlaylistOffline(context, tracks, resolved)
}

/** Modal dialog to create a direct Spotify or YouTube Music playlist on-device. */
@Composable
fun CreatePlaylistDialog(
    onCreate: (MusicSourceProvider, String, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var provider by remember { mutableStateOf(MusicSourceProvider.SPOTIFY) }
    var name by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    androidx.activity.compose.BackHandler(onBack = onDismiss)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss)
            .padding(20.dp),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(FaserfDarkColors.Surface2)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.media_new_playlist), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(MusicSourceProvider.SPOTIFY, MusicSourceProvider.YOUTUBE_MUSIC).forEach { p ->
                    FilterChip(
                        selected = provider == p,
                        onClick = { provider = p },
                        label = { Text(p.displayName) },
                    )
                }
            }
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.media_playlist_name)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedTextField(
                value = description,
                onValueChange = { description = it },
                label = { Text(stringResource(R.string.media_description_optional)) },
                maxLines = 2,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                OutlinedButton(onClick = onDismiss, modifier = Modifier.padding(end = 8.dp)) {
                    Text(stringResource(R.string.media_cancel))
                }
                Button(
                    enabled = name.trim().isNotEmpty(),
                    onClick = {
                        onCreate(provider, name.trim(), description.trim())
                        onDismiss()
                    },
                ) {
                    Text(stringResource(R.string.media_create))
                }
            }
        }
    }
}

/** Bottom modal listing direct Spotify/YTM playlists with Add Track + Keep Offline controls. */
@Composable
fun AddToPlaylistSheet(
    track: PlaybackTrack,
    playlists: List<DirectPlaylistSummary>,
    onSelectPlaylist: (DirectPlaylistSummary) -> Unit,
    onCreateNew: () -> Unit,
    onKeepOffline: (DirectPlaylistSummary) -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp))
                .background(FaserfDarkColors.Surface2)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                    onClick = {},
                )
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.media_add_to_playlist), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(
                        "${track.title} · ${track.artist}",
                        color = Color.White.copy(alpha = 0.7f),
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            }
            OutlinedButton(
                onClick = {
                    onDismiss()
                    onCreateNew()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Icon(Icons.Rounded.Add, null, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.media_create_new_playlist))
            }
            if (playlists.isEmpty()) {
                Text(
                    "No playlists synced yet. Sign in to Spotify or YT Music in Accounts, or create one above.",
                    color = Color.White.copy(alpha = 0.72f),
                    fontSize = 12.5.sp,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(playlists, key = { "${it.provider}:${it.id}" }) { pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.65f))
                                .clickable {
                                    onSelectPlaylist(pl)
                                    onDismiss()
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Rounded.MusicNote, null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                            Column(Modifier.weight(1f)) {
                                Text(pl.title, color = Color.White, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${providerBadgeLabel(pl.provider)} · ${pl.trackCount} tracks", color = Color.White.copy(alpha = 0.65f), fontSize = 11.sp)
                            }
                            IconButton(onClick = { onKeepOffline(pl) }) {
                                Icon(Icons.Rounded.DownloadForOffline, "Keep offline", tint = Color.White.copy(alpha = 0.85f), modifier = Modifier.size(20.dp))
                            }
                            Icon(Icons.AutoMirrored.Rounded.PlaylistAdd, "Add", tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                        }
                    }
                }
            }
        }
    }
}
