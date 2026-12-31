// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopMiniBarTrack
import de.faserf.desktop.state.DesktopMusicParityEnhancements

@Composable
fun DesktopPortabilityDialog(
    tracks: List<DesktopMiniBarTrack>,
    playlistName: String = "Cevlon Desktop Queue",
    onDismiss: () -> Unit,
) {
    val clipboard = LocalClipboardManager.current
    var importText by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("desk_ui_portability_diag_title")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Button(onClick = {
                        val csv = DesktopMusicParityEnhancements.exportCsv(tracks)
                        clipboard.setText(AnnotatedString(csv))
                        status = "Copied Exportify CSV (${tracks.size} track(s))"
                    }) { Text("CSV") }
                    OutlinedButton(onClick = {
                        val m3u = DesktopMusicParityEnhancements.exportM3u(tracks)
                        clipboard.setText(AnnotatedString(m3u))
                        status = "Copied M3U (${tracks.size} track(s))"
                    }) { Text("M3U") }
                    OutlinedButton(onClick = {
                        val json = DesktopMusicParityEnhancements.exportJson(playlistName, tracks)
                        clipboard.setText(AnnotatedString(json))
                        status = "Copied JSON (${tracks.size} track(s))"
                    }) { Text("JSON") }
                }
                OutlinedTextField(
                    value = importText,
                    onValueChange = { importText = it },
                    label = { Text(tr("desk_ui_paste_csv_json")) },
                    maxLines = 4,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = {
                        val parsed = runCatching {
                            if (importText.trimStart().startsWith("{")) DesktopMusicParityEnhancements.parseJson(importText).second
                            else DesktopMusicParityEnhancements.parseCsv(importText)
                        }.getOrDefault(emptyList())
                        val plan = DesktopMusicParityEnhancements.planMerge(
                            tracks.map { it.streamUrl.ifBlank { it.id } },
                            parsed.map { it.uri.ifBlank { it.title } },
                        )
                        status = "Parsed ${parsed.size} item(s): ${plan.fresh.size} new, ${plan.duplicateCount} duplicate(s)"
                    }) { Text(tr("desk_ui_check_merge")) }
                    OutlinedButton(onClick = {
                        val masked = DesktopMusicParityEnhancements.maskDiagnostics(
                            "playlist=$playlistName tracks=${tracks.size}\n$importText",
                        )
                        clipboard.setText(AnnotatedString(masked))
                        status = "Copied masked diagnostic digest (${DesktopMusicParityEnhancements.utf8Size(masked)} B)"
                    }) { Text(tr("desk_ui_diagnostics")) }
                }
                if (status.isNotBlank()) Text(status)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(tr("desk_ui_close")) } },
    )
}
