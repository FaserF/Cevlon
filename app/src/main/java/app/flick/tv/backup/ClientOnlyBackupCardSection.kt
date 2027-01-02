// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.R
import de.faserf.common.M3ExpressiveTokens
import de.faserf.configbackup.GistDeviceBackupEntry
import de.faserf.configbackup.GistDeviceFlowStart
import de.faserf.configbackup.GitHubGistBackupClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date

/**
 * Opt-in Client-Only Backup section for Android TV (D-pad friendly) & Phone.
 * Supports local app-private snapshots and direct GitHub Secret Gist (`scope=gist` Device Flow).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ClientOnlyBackupCardSection(
    adapter: UnifiedLauncherConfigAdapter,
    passphrase: String,
    onPayloadLoaded: (rawJson: String, sourceLabel: String) -> Unit,
    onStatus: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val store = remember(context) { AndroidClientBackupStore(context) }
    val gistClient = remember { GitHubGistBackupClient() }

    var localMeta by remember { mutableStateOf<AndroidLocalBackupMeta?>(null) }
    var gistAuth by remember { mutableStateOf<AndroidGistAuth?>(null) }
    var gistDevices by remember { mutableStateOf<List<GistDeviceBackupEntry>>(emptyList()) }
    var deviceFlow by remember { mutableStateOf<GistDeviceFlowStart?>(null) }
    var pollJob by remember { mutableStateOf<Job?>(null) }
    var busy by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose { pollJob?.cancel() }
    }

    LaunchedEffect(Unit) {
        localMeta = withContext(Dispatchers.IO) { store.getLocalMeta() }
        val loaded = store.loadGistAuth()
        gistAuth = loaded
        if (loaded != null) {
            withContext(Dispatchers.IO) {
                gistClient.listDeviceBackups(loaded.token, loaded.gistId.ifBlank { null })
            }.onSuccess { gistDevices = it }
        }
    }

    val trimmedPw = passphrase.trim()
    val isEncrypted = trimmedPw.length >= 6
    val isShortPw = trimmedPw.length in 1..5

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(Color(0x28000000))
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(16.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.backup_client_only_title),
            color = Color.White,
            fontWeight = FontWeight.SemiBold,
            fontSize = 14.sp,
        )
        Text(
            stringResource(R.string.backup_client_only_subtitle),
            color = Color(0xB3FFFFFF),
            fontSize = 11.sp,
        )
        Text(
            text = when {
                isEncrypted -> stringResource(R.string.backup_mode_encrypted)
                isShortPw -> stringResource(R.string.backup_mode_short_passphrase)
                else -> stringResource(R.string.backup_mode_unencrypted)
            },
            color = when {
                isEncrypted -> Color(0xFF4ADE80)
                isShortPw -> Color(0xFFF87171)
                else -> Color(0xCCFFFFFF)
            },
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )

        // Local snapshot controls
        Text(stringResource(R.string.backup_local_title), color = Color.White, fontWeight = FontWeight.Medium, fontSize = 12.sp)
        localMeta?.let { meta ->
            val dateText = DateFormat.getDateTimeInstance().format(Date(meta.savedAtMs))
            Text(
                "$dateText · ${if (meta.encrypted) "AES-256" else "No secrets"} · ${meta.sizeBytes} B",
                color = Color(0xB3FFFFFF),
                fontSize = 11.sp,
            )
        } ?: Text(stringResource(R.string.backup_local_empty), color = Color(0x99FFFFFF), fontSize = 11.sp)

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch(Dispatchers.IO) {
                    val result = runCatching {
                        val payload = adapter.exportClientBackupPayload(trimmedPw.ifBlank { null })
                        store.saveLocal(
                            payload.payloadJson,
                            AndroidLocalBackupMeta(
                                savedAtMs = System.currentTimeMillis(),
                                encrypted = payload.encrypted,
                                containsSecrets = payload.containsSecrets,
                                deviceId = payload.deviceId,
                                sha256 = payload.sha256,
                                sizeBytes = 0,
                            ),
                        ) to payload
                    }
                    withContext(Dispatchers.Main) {
                        busy = false
                        result.onSuccess { (meta, payload) ->
                            localMeta = meta
                            onStatus("Saved local backup (${if (payload.encrypted) "encrypted" else "unencrypted"}, ${payload.sha256.take(8)})")
                        }.onFailure { err -> onStatus("Local save failed: ${err.message}") }
                    }
                }
            }) { Text(stringResource(R.string.backup_local_save)) }

            OutlinedButton(enabled = !busy && localMeta != null, onClick = {
                scope.launch(Dispatchers.IO) {
                    val raw = store.loadLocal()
                    withContext(Dispatchers.Main) {
                        if (raw != null) onPayloadLoaded(raw, "local")
                        else onStatus("Local backup not found")
                    }
                }
            }) { Text(stringResource(R.string.backup_local_restore)) }

            if (localMeta != null) {
                OutlinedButton(enabled = !busy, onClick = {
                    scope.launch(Dispatchers.IO) {
                        store.deleteLocal()
                        withContext(Dispatchers.Main) {
                            localMeta = null
                            onStatus("Deleted local backup")
                        }
                    }
                }) { Text(stringResource(R.string.backup_local_delete)) }
            }
        }

        // GitHub Secret Gist controls
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.backup_gist_title),
                color = Color.White,
                fontWeight = FontWeight.Medium,
                fontSize = 12.sp,
                maxLines = 1,
                overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            gistAuth?.let { auth ->
                Text("@${auth.login}", color = Color(0xFF4ADE80), fontSize = 11.sp, maxLines = 1, softWrap = false)
            }
        }

        val activeAuth = gistAuth
        if (activeAuth == null) {
            Button(enabled = !busy, onClick = {
                pollJob?.cancel()
                busy = true
                scope.launch(Dispatchers.IO) {
                    gistClient.startDeviceFlow(scope = "gist").onSuccess { start ->
                        withContext(Dispatchers.Main) {
                            deviceFlow = start
                            onStatus("Open ${start.verificationUri} · ${start.userCode}")
                            runCatching {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse(start.verificationUri))
                                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                        pollJob = scope.launch(Dispatchers.IO) {
                            val deadline = System.currentTimeMillis() + start.expiresInSec * 1000L
                            var waitMs = start.intervalSec.coerceAtLeast(5) * 1000L
                            while (isActive && System.currentTimeMillis() < deadline) {
                                delay(waitMs)
                                val poll = gistClient.pollDeviceFlow(start.deviceCode).getOrNull() ?: continue
                                when (poll.status) {
                                    "authorized" -> {
                                        val token = poll.accessToken.orEmpty()
                                        if (token.isNotBlank()) {
                                            val newAuth = AndroidGistAuth(token = token, login = poll.userLogin.orEmpty().ifBlank { "github" })
                                            store.saveGistAuth(newAuth)
                                            withContext(Dispatchers.Main) {
                                                gistAuth = newAuth
                                                deviceFlow = null
                                                busy = false
                                                onStatus("Connected GitHub Secret Gist as @${newAuth.login}")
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
            }) { Text(stringResource(R.string.issue_github_device_login)) }

            deviceFlow?.let { flow ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0x44000000))
                        .padding(10.dp),
                ) {
                    Text(flow.userCode, color = Color(0xFF93C5FD), fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    Text(flow.verificationUri, color = Color(0xCCFFFFFF), fontSize = 11.sp)
                }
            }
        } else {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Button(enabled = !busy, onClick = {
                    busy = true
                    scope.launch(Dispatchers.IO) {
                        val res = runCatching {
                            val payload = adapter.exportClientBackupPayload(trimmedPw.ifBlank { null })
                            val up = gistClient.uploadDeviceBackup(
                                token = activeAuth.token,
                                deviceId = payload.deviceId,
                                platform = payload.platform,
                                payloadJson = payload.payloadJson,
                                encrypted = payload.encrypted,
                                contentSha256 = payload.sha256,
                                knownGistId = activeAuth.gistId.ifBlank { null },
                            ).getOrThrow()
                            val updated = activeAuth.copy(gistId = up.gistId)
                            store.saveGistAuth(updated)
                            val list = gistClient.listDeviceBackups(updated.token, updated.gistId).getOrDefault(emptyList())
                            Triple(updated, up, list)
                        }
                        withContext(Dispatchers.Main) {
                            busy = false
                            res.onSuccess { (updated, up, list) ->
                                gistAuth = updated
                                gistDevices = list
                                onStatus("Saved to Secret Gist (${up.fileName})")
                            }.onFailure { err -> onStatus("Gist upload failed: ${err.message}") }
                        }
                    }
                }) { Text(stringResource(R.string.backup_gist_save)) }

                OutlinedButton(enabled = !busy, onClick = {
                    busy = true
                    scope.launch(Dispatchers.IO) {
                        val res = gistClient.listDeviceBackups(activeAuth.token, activeAuth.gistId.ifBlank { null })
                        withContext(Dispatchers.Main) {
                            busy = false
                            res.onSuccess { gistDevices = it }
                                .onFailure { err -> onStatus("Gist refresh failed: ${err.message}") }
                        }
                    }
                }) { Text(stringResource(R.string.backup_gist_refresh)) }

                OutlinedButton(onClick = {
                    pollJob?.cancel()
                    scope.launch {
                        store.clearGistAuth()
                        gistAuth = null
                        gistDevices = emptyList()
                        deviceFlow = null
                        onStatus("Disconnected GitHub Gist")
                    }
                }) { Text(stringResource(R.string.backup_gist_disconnect)) }
            }

            if (gistDevices.isEmpty()) {
                Text(stringResource(R.string.backup_gist_empty), color = Color(0x99FFFFFF), fontSize = 11.sp)
            } else {
                gistDevices.forEach { entry ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "${if (entry.encrypted) "🔒 " else ""}${entry.deviceId} (${entry.platform})",
                            color = Color.White,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(enabled = !busy, onClick = {
                            busy = true
                            scope.launch(Dispatchers.IO) {
                                val res = gistClient.downloadDeviceBackup(activeAuth.token, entry.fileName, activeAuth.gistId.ifBlank { null })
                                withContext(Dispatchers.Main) {
                                    busy = false
                                    res.onSuccess { raw -> onPayloadLoaded(raw, "Gist (${entry.fileName})") }
                                        .onFailure { err -> onStatus("Gist restore failed: ${err.message}") }
                                }
                            }
                        }) { Text(stringResource(R.string.backup_gist_restore), maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
    }
}
