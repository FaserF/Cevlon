// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import de.faserf.desktop.i18n.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Groups
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.QueuePlayNext
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import de.faserf.desktop.state.DesktopMusicController
import de.faserf.desktop.state.DesktopMusicDeepLinkKind
import de.faserf.desktop.state.DesktopMusicDeepLinkPreview
import de.faserf.desktop.state.DesktopMusicDeepLinkResolver
import de.faserf.desktop.ui.DesktopColors
import kotlinx.coroutines.launch

/**
 * Non-autoplaying Compose Desktop preview modal matching `FaserfDeepLinkPreviewModal` (`A2`).
 * Supports Play Now / Play Next or Shuffle / Add to Queue / Join Hybrid Jam & Together Room
 * via `/api/v1/together/spotify-jam`.
 */
@Composable
fun DesktopMusicDeepLinkDialog(
    rawUrl: String,
    mediaHubUrl: String,
    mediaHubToken: String,
    displayName: String,
    musicCtl: DesktopMusicController,
    onOpenTogether: () -> Unit,
    onDismiss: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var loading by remember(rawUrl) { mutableStateOf(true) }
    var preview by remember(rawUrl) { mutableStateOf<DesktopMusicDeepLinkPreview?>(null) }

    LaunchedEffect(rawUrl, mediaHubUrl) {
        loading = true
        preview = DesktopMusicDeepLinkResolver.resolvePreview(
            rawUrl = rawUrl,
            mediaHubUrl = mediaHubUrl,
            mediaHubToken = mediaHubToken,
        )
        loading = false
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(20.dp))
                .background(DesktopColors.SurfaceElevated)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            val cur = preview
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (cur?.isSessionInvite == true) "Session Invite" else "Open Music Link",
                    color = DesktopColors.TextPrimary,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                )
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Rounded.Close, contentDescription = "Close", tint = DesktopColors.TextPrimary)
                }
            }

            if (loading || cur == null) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Column {
                        Text(tr("desk_ui_resolving_link"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                        Text(rawUrl, color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                return@Column
            }

            val track = DesktopMusicDeepLinkResolver.previewAsTrack(cur)
            val list = cur.tracks.ifEmpty { listOf(track) }
            val isCollection = cur.request.kind in setOf(
                DesktopMusicDeepLinkKind.ALBUM,
                DesktopMusicDeepLinkKind.PLAYLIST,
                DesktopMusicDeepLinkKind.ARTIST,
                DesktopMusicDeepLinkKind.SHOW,
                DesktopMusicDeepLinkKind.CHANNEL,
                DesktopMusicDeepLinkKind.BROWSE,
            )
            val badge = "${cur.request.provider.replace('_', ' ').uppercase()} · ${cur.request.kind.name.replace('_', ' ')}"

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(color = DesktopColors.SurfaceHighlight, shape = RoundedCornerShape(12.dp), modifier = Modifier.size(56.dp)) {
                    Icon(
                        if (cur.isSessionInvite) Icons.Rounded.Groups else Icons.Rounded.MusicNote,
                        contentDescription = null,
                        tint = DesktopColors.Accent,
                        modifier = Modifier.padding(14.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(cur.title, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (cur.artist.isNotBlank()) {
                        Text(cur.artist, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(badge, color = DesktopColors.Accent, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.SemiBold)
                }
            }

            if (cur.error.isNotBlank()) {
                Text(cur.error, color = DesktopColors.Danger, style = MaterialTheme.typography.bodySmall)
            } else if (cur.isSessionInvite) {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        scope.launch {
                            val joined = DesktopMusicDeepLinkResolver.joinSpotifyJamHybrid(cur, mediaHubUrl, mediaHubToken)
                            musicCtl.joinOrCreateTogetherRoom(
                                code = joined.roomCode,
                                displayName = displayName,
                                baseUrl = mediaHubUrl,
                                token = mediaHubToken,
                            )
                            onDismiss()
                            onOpenTogether()
                        }
                    },
                ) {
                    Icon(Icons.Rounded.Groups, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(tr("desk_ui_join_together_jam"), modifier = Modifier.padding(start = 8.dp), maxLines = 1)
                }
                OutlinedButton(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        onDismiss()
                        onOpenTogether()
                    },
                ) {
                    Text(tr("desk_ui_open_together_panel"))
                }
            } else {
                Button(
                    modifier = Modifier.fillMaxWidth(),
                    onClick = {
                        musicCtl.playTrack(list.first(), list)
                        onDismiss()
                    },
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(if (isCollection) "Play All (${list.size})" else "Play Now", modifier = Modifier.padding(start = 6.dp), maxLines = 1)
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            if (isCollection) {
                                val shuffled = list.shuffled()
                                musicCtl.playTrack(shuffled.first(), shuffled)
                            } else {
                                musicCtl.playNext(track)
                            }
                            onDismiss()
                        },
                    ) {
                        Icon(if (isCollection) Icons.Rounded.Shuffle else Icons.Rounded.QueuePlayNext, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(if (isCollection) "Shuffle" else "Play Next", modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                    }
                    OutlinedButton(
                        modifier = Modifier.weight(1f),
                        onClick = {
                            musicCtl.addAllToQueue(list)
                            onDismiss()
                        },
                    ) {
                        Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(tr("desk_ui_queue"), modifier = Modifier.padding(start = 4.dp), maxLines = 1)
                    }
                }
            }
        }
    }
}
