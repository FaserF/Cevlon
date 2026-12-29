// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.LauncherConfigDocument
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopConfigBackupAdapter
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.state.backupNow
import de.faserf.desktop.state.restoreLatestFromServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopBackupRestoreCard(
    state: DesktopUiState,
    controller: DesktopAppController,
) {
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var pendingDoc by remember { mutableStateOf<LauncherConfigDocument?>(null) }
    var selectedSections by remember { mutableStateOf(ConfigSection.ALL) }
    var lastState by remember { mutableStateOf(controller.autoBackup.loadState()) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(tr("desk_backup_credits"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(tr("desk_ui_auto_backup_24h"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                    val ts = if (lastState.first > 0L) DateFormat.getDateTimeInstance().format(Date(lastState.first)) else "Never"
                    Text(
                        "$ts · ${lastState.second.take(8).ifBlank { "—" }}",
                        color = DesktopColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(
                    checked = state.preferences.autoBackupEnabled,
                    onCheckedChange = { enabled ->
                        controller.updatePreferences { it.copy(autoBackupEnabled = enabled) }
                    },
                )
            }

            OutlinedTextField(
                value = passphrase,
                onValueChange = { passphrase = it },
                label = { Text(tr("desk_ui_aes_passphrase_hint")) },
                visualTransformation = PasswordVisualTransformation(),
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )

            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    scope.launch {
                        val (doc, bytes) = withContext(Dispatchers.IO) {
                            DesktopConfigBackupAdapter.exportBytes(
                                state.preferences,
                                asZip = false,
                                passphrase = passphrase.ifBlank { null },
                            )
                        }
                        status = saveBytesDialogAsync(bytes, "launcher-config-${doc.meta.deviceId}.json", "Export JSON Config")
                    }
                }) { Text(tr("desk_ui_export_json")) }

                OutlinedButton(onClick = {
                    scope.launch {
                        val (doc, bytes) = withContext(Dispatchers.IO) {
                            DesktopConfigBackupAdapter.exportBytes(
                                state.preferences,
                                asZip = true,
                                passphrase = passphrase.ifBlank { null },
                            )
                        }
                        status = saveBytesDialogAsync(bytes, "launcher-config-${doc.meta.deviceId}.zip", "Export ZIP Backup")
                    }
                }) { Text(tr("desk_ui_export_zip")) }

                OutlinedButton(onClick = {
                    scope.launch {
                        val raw = loadBytesDialogAsync("Import Config JSON / ZIP") ?: return@launch
                        runCatching { withContext(Dispatchers.IO) { DesktopConfigBackupAdapter.parseBytes(raw) } }
                            .onSuccess { doc ->
                                pendingDoc = doc
                                status = "Loaded ${doc.meta.platform.wire} backup (${doc.meta.contentSha256.take(8)})"
                            }
                            .onFailure { err -> status = "Import parse failed: ${err.message}" }
                    }
                }) { Text(tr("desk_ui_import_file")) }

                OutlinedButton(onClick = {
                    scope.launch {
                        status = controller.backupNow()
                        lastState = controller.autoBackup.loadState()
                    }
                }) { Text(tr("desk_ui_backup_now")) }

                OutlinedButton(onClick = {
                    scope.launch {
                        controller.restoreLatestFromServer()
                            .onSuccess { doc ->
                                pendingDoc = doc
                                status = "Fetched latest from server (${doc.meta.contentSha256.take(8)})"
                            }
                            .onFailure { err -> status = "Server restore failed: ${err.message}" }
                    }
                }) { Text(tr("desk_ui_restore_latest")) }
            }

            pendingDoc?.let { doc ->
                val diff = remember(doc, state.preferences) {
                    DesktopConfigBackupAdapter.previewDiff(doc, state.preferences)
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "Preview: ${diff.platform.wire} · ${diff.sections.joinToString(" | ") { it.summary }}",
                        color = DesktopColors.AccentSecondary,
                        style = MaterialTheme.typography.bodySmall,
                    )
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        for (sec in ConfigSection.entries) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(
                                    checked = sec in selectedSections,
                                    onCheckedChange = { on ->
                                        selectedSections = if (on) selectedSections + sec else selectedSections - sec
                                    },
                                )
                                Text(sec.wire, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = {
                            val (nextPrefs, _) = DesktopConfigBackupAdapter.applyDocument(
                                state.preferences,
                                doc,
                                selectedSections.ifEmpty { ConfigSection.ALL },
                                passphrase.ifBlank { null },
                            )
                            controller.updatePreferences { nextPrefs }
                            pendingDoc = null
                            status = "Backup restored"
                        }) { Text(tr("desk_ui_apply_restore")) }
                        OutlinedButton(onClick = { pendingDoc = null }) { Text(tr("desk_cancel")) }
                    }
                }
            }

            if (status.isNotBlank()) {
                Text(status, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

private suspend fun saveBytesDialogAsync(bytes: ByteArray, defaultFile: String, title: String): String =
    withContext(Dispatchers.IO) {
        runCatching {
            val dialog = FileDialog(null as Frame?, title, FileDialog.SAVE).apply {
                file = defaultFile
                isVisible = true
            }
            val dir = dialog.directory ?: return@runCatching "Cancelled"
            val name = dialog.file ?: return@runCatching "Cancelled"
            val target = File(dir, name)
            target.writeBytes(bytes)
            "Saved ${target.name} (${bytes.size} bytes)"
        }.getOrElse { "Save failed: ${it.message}" }
    }

private suspend fun loadBytesDialogAsync(title: String): ByteArray? =
    withContext(Dispatchers.IO) {
        runCatching {
            val dialog = FileDialog(null as Frame?, title, FileDialog.LOAD).apply {
                isVisible = true
            }
            val dir = dialog.directory ?: return@runCatching null
            val name = dialog.file ?: return@runCatching null
            File(dir, name).readBytes()
        }.getOrNull()
    }
