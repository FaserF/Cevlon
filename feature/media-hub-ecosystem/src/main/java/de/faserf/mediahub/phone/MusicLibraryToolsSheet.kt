// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import de.faserf.mediahub.service.MusicOfflineCacheProvider
import de.faserf.mediahub.service.OfflineStoragePolicy
import de.faserf.mediahub.service.OfflineStorageSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.ui.res.stringResource
import de.faserf.mediahub.R
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.buildLocalFolderTree
import de.faserf.mediahub.controller.buildOfflineDailyMix
import de.faserf.mediahub.controller.defaultSmartPlaylistPresets
import de.faserf.mediahub.controller.evaluateSmartPlaylist
import de.faserf.mediahub.controller.exportMusicBackupJson
import de.faserf.mediahub.controller.importMusicBackupJson
import de.faserf.mediahub.controller.scanDuplicateTracks
import de.faserf.mediahub.controller.syncSmartPlaylistsToHub
import de.faserf.mediahub.controller.tracksInFolder

private enum class MusicToolTab(val label: String) {
    MIX("Daily Mix"),
    SMART("Smart"),
    DUPES("Duplicates"),
    FOLDERS("Folders"),
    STORAGE("Storage"),
    BACKUP("Backup"),
}

/** Shared Phone & TV modal surfacing PixelMusic library tools: Daily Mix, Smart Playlists, Duplicates, Folders & Backup. */
@Composable
fun MusicLibraryToolsDialog(
    controller: FaserfPlaybackController,
    isTv: Boolean,
    onPlayStarted: () -> Unit,
    onDismiss: () -> Unit,
) {
    var tab by remember { mutableStateOf(MusicToolTab.MIX) }
    var status by remember { mutableStateOf("") }
    var backupPreview by remember { mutableStateOf("") }
    var storageSeq by remember { mutableIntStateOf(0) }
    var storageSnap by remember { mutableStateOf<OfflineStorageSnapshot?>(null) }
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    LaunchedEffect(tab, storageSeq) {
        if (tab == MusicToolTab.STORAGE) {
            storageSnap = withContext(Dispatchers.IO) { MusicOfflineCacheProvider.inspectStorageSnapshot(ctx) }
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(max = 560.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(Color(0xF50F172A))
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, null, tint = Color(0xFF38BDF8))
                    Text(stringResource(R.string.mediahub_library_tools_title), color = Color.White, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                }
                IconButton(onClick = onDismiss, modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(50), accent = Color.White) else it }) {
                    Icon(Icons.Rounded.Close, "Close", tint = Color.White)
                }
            }
            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                MusicToolTab.entries.forEach { t ->
                    FilterChip(
                        selected = tab == t,
                        onClick = { tab = t; status = "" },
                        label = { Text(t.label, fontSize = 11.sp, maxLines = 1) },
                        modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it },
                    )
                }
            }
            if (status.isNotBlank()) {
                Text(status, color = Color(0xFF34D399), fontSize = 12.sp)
            }
            LazyColumn(modifier = Modifier.weight(1f, fill = false), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (tab) {
                    MusicToolTab.MIX -> {
                        val mix = controller.buildOfflineDailyMix(25)
                        item {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "On-Device Daily Mix (${mix.size} tracks)",
                                    color = Color(0xFFE2E8F0),
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f).padding(end = 8.dp),
                                )
                                Button(
                                    enabled = mix.isNotEmpty(),
                                    onClick = { controller.playTrack(mix.first(), mix); onPlayStarted(); onDismiss() },
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp), accent = Color.White) else it },
                                ) {
                                    Icon(Icons.Rounded.PlayArrow, null)
                                    Text(stringResource(R.string.mediahub_play_mix), fontSize = 12.sp, maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        items(mix.distinctBy { it.id }.take(12), key = { it.id }) { t ->
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                                    .background(Color.White.copy(alpha = 0.06f))
                                    .let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it }
                                    .clickable { controller.playTrack(t, mix); onPlayStarted(); onDismiss() }
                                    .padding(10.dp),
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(t.title, color = Color.White, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(t.artist, color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                    MusicToolTab.SMART -> {
                        val presets = defaultSmartPlaylistPresets()
                        items(presets, key = { it.id }) { def ->
                            val hits = controller.evaluateSmartPlaylist(def)
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.07f))
                                    .let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp), accent = Color.White) else it }
                                    .clickable(enabled = hits.isNotEmpty()) {
                                        controller.playTrack(hits.first(), hits); onPlayStarted(); onDismiss()
                                    }
                                    .padding(12.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(def.name, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                    Text("${hits.size} matching tracks", color = Color(0xFF94A3B8), fontSize = 11.sp)
                                }
                                Icon(Icons.Rounded.PlayArrow, null, tint = if (hits.isNotEmpty()) Color(0xFF38BDF8) else Color(0xFF475569))
                            }
                        }
                        item {
                            OutlinedButton(
                                onClick = { controller.syncSmartPlaylistsToHub(); status = "Synced smart playlist presets to Media Hub" },
                                modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp), accent = Color.White) else it },
                            ) { Text(stringResource(R.string.mediahub_sync_presets_to_hub), fontSize = 12.sp) }
                        }
                    }
                    MusicToolTab.DUPES -> {
                        val groups = controller.scanDuplicateTracks()
                        if (groups.isEmpty()) {
                            item { Text(stringResource(R.string.mediahub_no_duplicate_tracks), color = Color(0xFF94A3B8), fontSize = 12.sp) }
                        } else {
                            items(groups, key = { it.signature }) { g ->
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .background(Color.White.copy(alpha = 0.06f)).padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text("${g.duplicates.size} copies · ${g.signature}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("Recommended keeper ID: ${g.keepId}", color = Color(0xFF34D399), fontSize = 11.sp, maxLines = 1)
                                }
                            }
                        }
                    }
                    MusicToolTab.FOLDERS -> {
                        val folders = controller.buildLocalFolderTree()
                        if (folders.isEmpty()) {
                            item { Text(stringResource(R.string.mediahub_no_local_folders), color = Color(0xFF94A3B8), fontSize = 12.sp) }
                        } else {
                            items(folders, key = { it.path }) { node ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                        .background(Color.White.copy(alpha = 0.06f))
                                        .let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp), accent = Color.White) else it }
                                        .clickable {
                                            val list = controller.tracksInFolder(node.path)
                                            if (list.isNotEmpty()) { controller.playTrack(list.first(), list); onPlayStarted(); onDismiss() }
                                        }
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(Icons.Rounded.Folder, null, tint = Color(0xFFFBBF24))
                                    Column(Modifier.weight(1f)) {
                                        Text(node.name, color = Color.White, fontSize = 13.sp, maxLines = 1)
                                        Text("${node.totalTrackCount} tracks · ${node.path}", color = Color(0xFF94A3B8), fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                    MusicToolTab.STORAGE -> {
                        val snap = storageSnap
                        item {
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(Color.White.copy(alpha = 0.06f)).padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    if (snap == null) "Calculating cache usage…"
                                    else "Used ${OfflineStorageSnapshot.formatMb(snap.usedBytes)} / ${OfflineStorageSnapshot.formatBudgetMb(snap.budgetBytes)}",
                                    color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                                )
                                if (snap != null) {
                                    LinearProgressIndicator(progress = { snap.usageFraction }, modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)))
                                    Text(
                                        "Pinned: ${OfflineStorageSnapshot.formatMb(snap.pinnedBytes)} · Evictable: ${OfflineStorageSnapshot.formatMb(snap.evictableBytes)} (${snap.entryCount} items)",
                                        color = Color(0xFF94A3B8), fontSize = 11.sp,
                                    )
                                }
                                Text(stringResource(R.string.mediahub_cache_budget), color = Color(0xFFE2E8F0), fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    OfflineStoragePolicy.BUDGET_PRESETS_MB.forEach { mb ->
                                        val bytes = mb.toLong() * 1024L * 1024L
                                        val label = when {
                                            mb <= 0 -> "Unlimited"
                                            mb >= 1024 -> "${mb / 1024} GB"
                                            else -> "$mb MB"
                                        }
                                        FilterChip(
                                            selected = (snap?.budgetBytes ?: MusicOfflineCacheProvider.getCacheBudgetBytes()) == bytes,
                                            onClick = {
                                                scope.launch {
                                                    val evicted = withContext(Dispatchers.IO) { MusicOfflineCacheProvider.setCacheBudgetBytes(ctx, bytes) }
                                                    status = "Budget set to $label (evicted $evicted item(s))"
                                                    storageSeq++
                                                }
                                            },
                                            label = { Text(label, fontSize = 11.sp) },
                                            modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(10.dp), accent = Color.White) else it },
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = {
                                        scope.launch {
                                            val removed = withContext(Dispatchers.IO) { MusicOfflineCacheProvider.clearUnpinnedCache(ctx) }
                                            status = "Cleared $removed unpinned cache entry/entries"
                                            storageSeq++
                                        }
                                    },
                                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp), accent = Color.White) else it },
                                ) { Text(stringResource(R.string.mediahub_clear_unpinned_cache), fontSize = 12.sp) }
                            }
                        }
                        item { PreloadAndPlaybackPrefsCard() }
                    }
                    MusicToolTab.BACKUP -> {
                        item { PortabilityAndDiagnosticsCard(controller = controller, onStatus = { status = it }) }
                        item {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = {
                                        val raw = controller.exportMusicBackupJson()
                                        backupPreview = raw.take(360)
                                        clipboard.setText(AnnotatedString(raw))
                                        status = "Backup exported (${raw.length} bytes) & copied to clipboard"
                                    },
                                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp), accent = Color.White) else it },
                                ) {
                                    Icon(Icons.Rounded.Save, null)
                                    Text(stringResource(R.string.mediahub_export_json), fontSize = 12.sp)
                                }
                                OutlinedButton(
                                    onClick = {
                                        val pasted = clipboard.getText()?.text.orEmpty()
                                        val ok = pasted.isNotBlank() && controller.importMusicBackupJson(pasted)
                                        status = if (ok) "Backup imported successfully" else "No valid backup JSON in clipboard"
                                    },
                                    modifier = Modifier.let { if (isTv) it.faserfFocus(RoundedCornerShape(12.dp), accent = Color.White) else it },
                                ) { Text(stringResource(R.string.mediahub_import_clipboard), fontSize = 12.sp) }
                            }
                        }
                        if (backupPreview.isNotBlank()) {
                            item {
                                Text(backupPreview, color = Color(0xFFCBD5E1), fontSize = 10.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}
