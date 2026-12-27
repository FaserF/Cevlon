// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.buildAuthenticatedStreamUrl
import kotlinx.coroutines.launch

data class GlobalSearchHit(
    val category: String,
    val title: String,
    val subtitle: String,
    val onOpen: () -> Unit,
)

/**
 * Global Media & Super-App Search modal (`Ctrl+K`) querying Cinema, Video, Music, Live TV, and Routines.
 */
@Composable
fun DesktopGlobalSearchDialog(
    controller: DesktopAppController,
    onDismiss: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val videoState by controller.videoController.state.collectAsState()
    val scope = rememberCoroutineScope()
    val focusRequester = remember { FocusRequester() }
    var query by remember { mutableStateOf("") }
    var filterCat by remember { mutableStateOf("All") }

    LaunchedEffect(Unit) {
        runCatching { focusRequester.requestFocus() }
    }

    val q = query.trim().lowercase()
    val hits = remember(q, filterCat, state.cinemaItems, state.musicTracks, videoState.feedItems, videoState.searchResults) {
        buildList {
            if (q.isNotEmpty()) {
                state.cinemaItems.filter { it.name.lowercase().contains(q) }.take(5).forEach { item ->
                    add(
                        GlobalSearchHit("Cinema", item.name, "${item.type} · ${item.productionYear ?: ""}") {
                            val srv = state.vault.servers.firstOrNull { it.id == item.serverId } ?: state.vault.activeServer
                            if (srv != null) controller.playVideo(item.name, buildAuthenticatedStreamUrl(srv, item.id), tokenHeader = srv.token, mediaItemId = item.id)
                            onDismiss()
                        },
                    )
                }
                (videoState.searchResults + videoState.feedItems).distinctBy { it.videoId }
                    .filter { it.title.lowercase().contains(q) || it.channelName.lowercase().contains(q) }
                    .take(5).forEach { vid ->
                        add(
                            GlobalSearchHit("Video", vid.title, vid.channelName) {
                                controller.videoController.playItem(vid)
                                onDismiss()
                            },
                        )
                    }
                state.musicTracks.filter { it.title.lowercase().contains(q) || it.artist.lowercase().contains(q) }.take(5).forEach { trk ->
                    add(
                        GlobalSearchHit("Music", trk.title, "${trk.artist} · ${trk.provider.label}") {
                            controller.playMusicTrack(trk)
                            onDismiss()
                        },
                    )
                }
                DesktopRoutinePresets.all().filter { it.name.lowercase().contains(q) || it.description.lowercase().contains(q) }.take(4).forEach { rule ->
                    add(
                        GlobalSearchHit("Routines", rule.name, rule.description) {
                            controller.navigate(DesktopRoute.ROUTINES)
                            onDismiss()
                        },
                    )
                }
                if (controller.pluginHost.isPluginActive("switchcraft") &&
                    (q.startsWith("/sc") || q.startsWith("/winget") || "switchcraft".contains(q) || "package".contains(q) || "intune".contains(q))
                ) {
                    val hint = q.removePrefix("/winget").removePrefix("/sc").trim()
                    add(
                        GlobalSearchHit("SwitchCraft", "SwitchCraft Packaging Studio", if (hint.isNotBlank()) "Package '$hint' or inspect installer" else "Local Companion & Cloud Studio") {
                            if (hint.isNotBlank()) controller.switchCraft.wingetList(hint)
                            controller.navigate(DesktopRoute.SWITCHCRAFT)
                            onDismiss()
                        },
                    )
                }
                listOf(
                    Triple("Agents Super-Hub", "Fleet, Paseo/Jules Coding & Agora Kanban", DesktopRoute.AGENTS),
                    Triple("Memory & OpenWiki", "Hybrid RAG notes, OpenWiki & action receipts", DesktopRoute.HUB),
                    Triple("Finance & Beleg-OCR", "Net worth, tax classifier & trading alerts", DesktopRoute.HUB),
                    Triple("Integrations (13)", "Tailscale, DBF, Paperless, OpenWrt & more", DesktopRoute.HUB),
                    Triple("OmniDesk", "Keyboard, GPU Ambilight & Desk Glow", DesktopRoute.OMNIDESK),
                    Triple("Plugin Store", "Official & community plugins", DesktopRoute.STORE),
                ).filter { (title, sub, _) ->
                    title.lowercase().contains(q) || sub.lowercase().contains(q)
                }.forEach { (title, sub, route) ->
                    add(
                        GlobalSearchHit("Apps", title, sub) {
                            controller.navigate(route)
                            onDismiss()
                        },
                    )
                }
            }
        }.filter { filterCat == "All" || it.category == filterCat }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Global Media Search (Ctrl+K)", fontWeight = FontWeight.SemiBold) },
        text = {
            Column(modifier = Modifier.fillMaxWidth().heightIn(max = 460.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search Cinema, Video, Music, Live TV, Routines...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("All", "Cinema", "Video", "Music", "Routines", "Apps").forEach { cat ->
                        ProviderPill(cat, filterCat == cat) { filterCat = cat }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    TextButton(enabled = query.isNotBlank(), onClick = {
                        controller.searchMusic(query)
                        controller.videoController.search(query)
                        scope.launch { controller.refreshActiveServer() }
                    }) { Text("Query Live Backends") }
                    TextButton(onClick = { controller.navigate(DesktopRoute.CINEMA); onDismiss() }) { Text("Live TV & Cinema") }
                }
                if (hits.isEmpty()) {
                    Text(
                        if (q.isEmpty()) "Type to search across Cinema, Video Hub, Music, Live TV, and Routines." else "No cached hits yet — click Query Live Backends.",
                        color = DesktopColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(hits, key = { "${it.category}:${it.title}:${it.subtitle}" }) { hit ->
                            GlassCard(modifier = Modifier.fillMaxWidth(), onClick = hit.onOpen) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(hit.title, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.SemiBold)
                                        Text("${hit.category} · ${hit.subtitle}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelSmall)
                                    }
                                    TextButton(onClick = hit.onOpen) { Text("Open") }
                                }
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(enabled = query.isNotBlank(), onClick = {
                controller.searchMusic(query)
                controller.videoController.search(query)
                controller.navigate(DesktopRoute.MUSIC)
                onDismiss()
            }) { Text(tr("desk_search")) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(tr("desk_close")) } },
    )
}
