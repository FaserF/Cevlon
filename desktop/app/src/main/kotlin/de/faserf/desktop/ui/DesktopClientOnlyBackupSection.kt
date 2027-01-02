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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.configbackup.GistDeviceBackupEntry
import de.faserf.configbackup.GistDeviceFlowStart
import de.faserf.configbackup.GitHubGistBackupClient
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopClientBackupStore
import de.faserf.desktop.state.DesktopConfigBackupAdapter
import de.faserf.desktop.state.DesktopGistMeta
import de.faserf.desktop.state.DesktopLocalBackupMeta
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.state.getSecretAsync
import de.faserf.desktop.state.persistSecretAsync
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.Desktop
import java.net.URI
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopClientOnlyBackupSection(
    state: DesktopUiState,
    controller: DesktopAppController,
    passphrase: String,
    secretsLoader: suspend () -> Map<String, String>,
    onPayloadLoaded: (rawBytes: ByteArray, sourceLabel: String) -> Unit,
    onStatus: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val store = remember { DesktopClientBackupStore() }
    val gistClient = remember { GitHubGistBackupClient() }

    var localMeta by remember { mutableStateOf<DesktopLocalBackupMeta?>(null) }
    var gistMeta by remember { mutableStateOf(DesktopGistMeta()) }
    var gistToken by remember { mutableStateOf("") }
    var gistDevices by remember { mutableStateOf<List<GistDeviceBackupEntry>>(emptyList()) }
    var deviceFlow by remember { mutableStateOf<GistDeviceFlowStart?>(null) }
    var pollJob by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { pollJob?.cancel() }
    }

    LaunchedEffect(Unit) {
        localMeta = withContext(Dispatchers.IO) { store.getLocalMeta() }
        val meta = withContext(Dispatchers.IO) { store.loadGistMeta() }
        val tok = controller.getSecretAsync(DesktopClientBackupStore.GIST_TOKEN_SECRET_KEY)
        gistMeta = meta
        gistToken = tok
        if (tok.isNotBlank()) {
            withContext(Dispatchers.IO) {
                gistClient.listDeviceBackups(tok, meta.gistId.ifBlank { null })
            }.onSuccess { gistDevices = it }
        }
    }

    val trimmedPw = passphrase.trim()
    val isEncrypted = trimmedPw.length >= 6
    val isShortPw = trimmedPw.length in 1..5

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        HorizontalDivider(color = DesktopColors.Border)
        Text(tr("desk_ui_client_only_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
        Text(tr("desk_ui_client_only_subtitle"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        Text(
            text = when {
                isEncrypted -> tr("desk_ui_mode_encrypted")
                isShortPw -> tr("desk_ui_mode_short_passphrase")
                else -> tr("desk_ui_mode_unencrypted")
            },
            color = if (isEncrypted) DesktopColors.AccentSecondary else DesktopColors.TextMuted,
            style = MaterialTheme.typography.bodySmall,
        )

        // Local snapshot controls
        Text(tr("desk_ui_local_title"), fontWeight = FontWeight.Medium, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
        localMeta?.let { meta ->
            val dateText = DateFormat.getDateTimeInstance().format(Date(meta.savedAtMs))
            Text(
                "$dateText · ${if (meta.encrypted) "AES-256" else "No secrets"} · ${meta.sizeBytes} B",
                color = DesktopColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )
        } ?: Text(tr("desk_ui_local_empty"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    val result = runCatching {
                        val secrets = if (isEncrypted) secretsLoader() else emptyMap()
                        val payload = withContext(Dispatchers.IO) {
                            DesktopConfigBackupAdapter.exportClientBackupPayload(
                                preferences = state.preferences,
                                desktopSecrets = secrets,
                                passphrase = trimmedPw.ifBlank { null },
                            )
                        }
                        val meta = withContext(Dispatchers.IO) {
                            store.saveLocal(
                                payload.payloadJson,
                                DesktopLocalBackupMeta(
                                    savedAtMs = System.currentTimeMillis(),
                                    encrypted = payload.encrypted,
                                    containsSecrets = payload.containsSecrets,
                                    deviceId = payload.deviceId,
                                    sha256 = payload.sha256,
                                    sizeBytes = 0,
                                ),
                            )
                        }
                        meta to payload
                    }
                    busy = false
                    result.onSuccess { (meta, payload) ->
                        localMeta = meta
                        onStatus("Saved local backup (${if (payload.encrypted) "encrypted" else "unencrypted"}, ${payload.sha256.take(8)})")
                    }.onFailure { err -> onStatus("Local save failed: ${err.message}") }
                }
            }) { Text(tr("desk_ui_local_save")) }

            OutlinedButton(enabled = !busy && localMeta != null, onClick = {
                scope.launch {
                    val raw = withContext(Dispatchers.IO) { store.loadLocal() }
                    if (raw != null) onPayloadLoaded(raw.toByteArray(Charsets.UTF_8), "local")
                    else onStatus("Local backup not found")
                }
            }) { Text(tr("desk_ui_local_restore")) }

            if (localMeta != null) {
                OutlinedButton(enabled = !busy, onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { store.deleteLocal() }
                        localMeta = null
                        onStatus("Deleted local backup")
                    }
                }) { Text(tr("desk_ui_local_delete")) }
            }
        }

        // GitHub Secret Gist controls
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                tr("desk_ui_gist_title"),
                fontWeight = FontWeight.Medium,
                color = DesktopColors.TextPrimary,
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (gistToken.isNotBlank()) {
                Text("@${gistMeta.login.ifBlank { "github" }}", color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false)
            }
        }

        if (gistToken.isBlank()) {
            Button(enabled = !busy, onClick = {
                pollJob?.cancel()
                busy = true
                scope.launch(Dispatchers.IO) {
                    gistClient.startDeviceFlow(scope = "gist").onSuccess { start ->
                        withContext(Dispatchers.Main) {
                            deviceFlow = start
                            onStatus("Open ${start.verificationUri} · ${start.userCode}")
                        }
                        pollJob = scope.launch(Dispatchers.IO) {
                            val deadline = System.currentTimeMillis() + start.expiresInSec * 1000L
                            var waitMs = start.intervalSec.coerceAtLeast(5) * 1000L
                            while (isActive && System.currentTimeMillis() < deadline) {
                                delay(waitMs)
                                val poll = gistClient.pollDeviceFlow(start.deviceCode).getOrNull() ?: continue
                                when (poll.status) {
                                    "authorized" -> {
                                        val tok = poll.accessToken.orEmpty()
                                        if (tok.isNotBlank()) {
                                            val newMeta = DesktopGistMeta(login = poll.userLogin.orEmpty().ifBlank { "github" })
                                            controller.persistSecretAsync(DesktopClientBackupStore.GIST_TOKEN_SECRET_KEY, tok)
                                            store.saveGistMeta(newMeta)
                                            withContext(Dispatchers.Main) {
                                                gistToken = tok
                                                gistMeta = newMeta
                                                deviceFlow = null
                                                busy = false
                                                onStatus("Connected GitHub Secret Gist as @${newMeta.login}")
                                            }
                                            return@launch
                                        }
                                    }
                                    "slow_down" -> waitMs += 5000L
                                    "authorization_pending" -> Unit
                                    else -> {
                                        withContext(Dispatchers.Main) {
                                            deviceFlow = null
                                            busy = false
                                            onStatus(poll.error ?: poll.status)
                                        }
                                        return@launch
                                    }
                                }
                            }
                            withContext(Dispatchers.Main) {
                                deviceFlow = null
                                busy = false
                            }
                        }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) {
                            busy = false
                            onStatus("Device Login failed: ${err.message}")
                        }
                    }
                }
            }) { Text(tr("desk_ui_gist_device_login")) }

            deviceFlow?.let { flow ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(flow.userCode, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, color = DesktopColors.AccentSecondary)
                    OutlinedButton(onClick = {
                        runCatching { Desktop.getDesktop().browse(URI(flow.verificationUri)) }
                    }) { Text(tr("desk_ui_gist_open_browser")) }
                }
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val res = runCatching {
                            val secrets = if (isEncrypted) secretsLoader() else emptyMap()
                            val payload = withContext(Dispatchers.IO) {
                                DesktopConfigBackupAdapter.exportClientBackupPayload(
                                    preferences = state.preferences,
                                    desktopSecrets = secrets,
                                    passphrase = trimmedPw.ifBlank { null },
                                )
                            }
                            val up = withContext(Dispatchers.IO) {
                                gistClient.uploadDeviceBackup(
                                    token = gistToken,
                                    deviceId = payload.deviceId,
                                    platform = payload.platform,
                                    payloadJson = payload.payloadJson,
                                    encrypted = payload.encrypted,
                                    contentSha256 = payload.sha256,
                                    knownGistId = gistMeta.gistId.ifBlank { null },
                                ).getOrThrow()
                            }
                            val updatedMeta = gistMeta.copy(gistId = up.gistId)
                            withContext(Dispatchers.IO) { store.saveGistMeta(updatedMeta) }
                            val list = withContext(Dispatchers.IO) {
                                gistClient.listDeviceBackups(gistToken, updatedMeta.gistId).getOrDefault(emptyList())
                            }
                            Triple(updatedMeta, up, list)
                        }
                        busy = false
                        res.onSuccess { (updatedMeta, up, list) ->
                            gistMeta = updatedMeta
                            gistDevices = list
                            onStatus("Saved to Secret Gist (${up.fileName})")
                        }.onFailure { err -> onStatus("Gist upload failed: ${err.message}") }
                    }
                }) { Text(tr("desk_ui_gist_save")) }

                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch {
                        val res = withContext(Dispatchers.IO) {
                            gistClient.listDeviceBackups(gistToken, gistMeta.gistId.ifBlank { null })
                        }
                        busy = false
                        res.onSuccess { gistDevices = it }
                            .onFailure { err -> onStatus("Gist refresh failed: ${err.message}") }
                    }
                }) { Text(tr("desk_ui_gist_refresh")) }

                OutlinedButton(onClick = {
                    pollJob?.cancel()
                    controller.persistSecretAsync(DesktopClientBackupStore.GIST_TOKEN_SECRET_KEY, "")
                    store.clearGistMeta()
                    gistToken = ""
                    gistMeta = DesktopGistMeta()
                    gistDevices = emptyList()
                    deviceFlow = null
                    onStatus("Disconnected GitHub Gist")
                }) { Text(tr("desk_ui_gist_disconnect")) }
            }

            if (gistDevices.isEmpty()) {
                Text(tr("desk_ui_gist_empty"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
            } else {
                gistDevices.forEach { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${if (entry.encrypted) "AES-256 · " else ""}${entry.deviceId} (${entry.platform})",
                            color = DesktopColors.TextPrimary,
                            style = MaterialTheme.typography.bodySmall,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    gistClient.downloadDeviceBackup(gistToken, entry.fileName, gistMeta.gistId.ifBlank { null })
                                }
                                busy = false
                                res.onSuccess { raw -> onPayloadLoaded(raw.toByteArray(Charsets.UTF_8), "Gist (${entry.fileName})") }
                                    .onFailure { err -> onStatus("Gist restore failed: ${err.message}") }
                            }
                        }) { Text(tr("desk_ui_gist_restore"), maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
    }
}
