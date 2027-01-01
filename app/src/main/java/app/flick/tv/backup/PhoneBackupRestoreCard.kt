// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.FlickApplication
import app.flick.tv.security.BiometricGateManager
import de.faserf.common.M3ExpressiveTokens
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.DecodedBackupPayload
import de.faserf.configbackup.LauncherConfigBundle
import de.faserf.configbackup.LauncherConfigDocument
import de.faserf.configbackup.RemoteBackupClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import androidx.compose.ui.res.stringResource
import app.flick.tv.R

/**
 * Unified Phone & Mobile Backup/Restore card supporting JSON & ZIP export/import,
 * selective section restore, diff preview, optional AES-256-GCM passphrase,
 * and 24h single-latest server auto-backup controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhoneBackupRestoreCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = context.applicationContext as? FlickApplication
    val ecoState by (app?.ecosystem?.configStore?.state
        ?: kotlinx.coroutines.flow.MutableStateFlow(de.faserf.common.FaserfRuntimeConfig())).collectAsState()
    val adapter = remember(context) { UnifiedLauncherConfigAdapter(context) }

    var status by remember { mutableStateOf("") }
    var passphrase by remember { mutableStateOf("") }
    var unlockPassphrase by remember { mutableStateOf("") }
    var lockedRawJson by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingDoc by remember { mutableStateOf<LauncherConfigDocument?>(null) }
    var selectedSections by remember { mutableStateOf(ConfigSection.ALL) }
    var lastAt by remember { mutableStateOf(AutoBackupScheduler.lastUploadedAt(context)) }
    var lastSha by remember { mutableStateOf(AutoBackupScheduler.lastUploadedSha256(context)) }

    fun handleIncomingPayload(rawJson: String, sourceLabel: String) {
        runCatching { adapter.decodeClientBackupPayload(rawJson, passphrase.trim().ifBlank { null }) }
            .onSuccess { decoded ->
                when (decoded) {
                    is DecodedBackupPayload.LockedEncrypted -> {
                        lockedRawJson = rawJson to sourceLabel
                        pendingDoc = null
                        status = "Encrypted backup from $sourceLabel — enter password"
                    }
                    is DecodedBackupPayload.Decrypted -> {
                        lockedRawJson = null
                        pendingDoc = decoded.document
                        status = "Decrypted $sourceLabel backup (${decoded.document.meta.contentSha256.take(8)})"
                    }
                    is DecodedBackupPayload.Plaintext -> {
                        lockedRawJson = null
                        pendingDoc = decoded.document
                        status = "Loaded ${decoded.document.meta.platform.wire} backup from $sourceLabel (${decoded.document.meta.contentSha256.take(8)})"
                    }
                }
            }
            .onFailure { err -> status = "Invalid config: ${err.message}" }
    }

    val exportJsonLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val payload = adapter.exportClientBackupPayload(passphrase = passphrase.ifBlank { null })
                context.contentResolver.openOutputStream(uri)?.use { it.write(payload.payloadJson.toByteArray(Charsets.UTF_8)) } ?: error("Cannot open output")
                payload
            }.onSuccess { payload ->
                withContext(Dispatchers.Main) {
                    status = if (payload.encrypted) "Exported encrypted JSON with secrets (${payload.sha256.take(8)})"
                    else "Exported unencrypted JSON without secrets (${payload.sha256.take(8)})"
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { status = "Export failed: ${err.message}" }
            }
        }
    }

    val exportZipLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip"),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val (doc, bytes) = adapter.exportBytes(asZip = true, secretsPassphrase = passphrase.ifBlank { null })
                context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: error("Cannot open output")
                doc.meta.contentSha256
            }.onSuccess { sha ->
                withContext(Dispatchers.Main) { status = "Exported ZIP (${sha.take(8)})" }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { status = "Export failed: ${err.message}" }
            }
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val maxBytes = 16 * 1024 * 1024
                val bytes = context.contentResolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        total += n
                        if (total > maxBytes) error("Backup exceeds 16 MB limit")
                        out.write(buf, 0, n)
                    }
                    out.toByteArray()
                } ?: error("Cannot read file")
                val asText = String(bytes, Charsets.UTF_8)
                val isZip = bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()
                if (isZip) null to LauncherConfigBundle.read(bytes).document else asText to null
            }.onSuccess { (rawText, zipDoc) ->
                withContext(Dispatchers.Main) {
                    if (zipDoc != null) {
                        lockedRawJson = null
                        pendingDoc = zipDoc
                        status = "Loaded ${zipDoc.meta.platform.wire} backup (${zipDoc.meta.contentSha256.take(8)})"
                    } else if (rawText != null) {
                        handleIncomingPayload(rawText, "file")
                    }
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) { status = "Invalid config: ${err.message}" }
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0x330F172A))
            .border(1.dp, M3ExpressiveTokens.GlassHairline, RoundedCornerShape(20.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(stringResource(R.string.backup_card_title), color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Text(
            "${stringResource(R.string.backup_live_server_sync)}: ${
                if (ecoState.autoBackupEnabled) stringResource(R.string.backup_live_server_active)
                else stringResource(R.string.backup_live_server_manual)
            }",
            color = Color(0xFF4ADE80),
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.backup_auto_24h), color = Color.White, fontSize = 13.sp)
                val tsText = if (lastAt > 0L) DateFormat.getDateTimeInstance().format(Date(lastAt)) else "Never"
                Text("$tsText · ${lastSha.take(8).ifBlank { "—" }}", color = Color(0xB3FFFFFF), fontSize = 11.sp)
            }
            Switch(
                checked = ecoState.autoBackupEnabled,
                onCheckedChange = { enabled ->
                    app?.ecosystem?.configStore?.update { it.copy(autoBackupEnabled = enabled) }
                    AutoBackupScheduler.syncWithConfig(context)
                },
            )
        }

        OutlinedTextField(
            value = passphrase,
            onValueChange = { passphrase = it },
            label = { Text(stringResource(R.string.backup_passphrase_label)) },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )

        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { exportJsonLauncher.launch("launcher-config-${ecoState.deviceId.ifBlank { "phone" }}.json") }) {
                Text(stringResource(R.string.backup_export_json))
            }
            OutlinedButton(onClick = { exportZipLauncher.launch("launcher-config-${ecoState.deviceId.ifBlank { "phone" }}.zip") }) {
                Text(stringResource(R.string.backup_export_zip))
            }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("application/json", "application/zip", "*/*")) }) {
                Text(stringResource(R.string.backup_import_file))
            }
            OutlinedButton(onClick = {
                scope.launch(Dispatchers.IO) {
                    val res = AutoBackupWorker.runBackupNow(context, auto = false, force = true)
                    withContext(Dispatchers.Main) {
                        lastAt = AutoBackupScheduler.lastUploadedAt(context)
                        lastSha = AutoBackupScheduler.lastUploadedSha256(context)
                        status = if (res.optBoolean("ok")) {
                            if (res.optBoolean("unchanged")) "Server already up to date" else "Uploaded latest backup"
                        } else {
                            res.optString("error", "Upload failed")
                        }
                    }
                }
            }) { Text(stringResource(R.string.backup_now)) }
            OutlinedButton(onClick = {
                scope.launch(Dispatchers.IO) {
                    val res = RemoteBackupClient().downloadLatest(
                        ecoState.mediaHubUrl,
                        ecoState.mediaHubToken,
                        ecoState.deviceId.ifBlank { "default" },
                    )
                    res.onSuccess { bytes ->
                        runCatching { LauncherConfigBundle.read(bytes).document }
                            .onSuccess { doc ->
                                withContext(Dispatchers.Main) {
                                    pendingDoc = doc
                                    status = "Fetched latest from server (${doc.meta.contentSha256.take(8)})"
                                }
                            }
                            .onFailure { err -> withContext(Dispatchers.Main) { status = "Parse failed: ${err.message}" } }
                    }.onFailure { err ->
                        withContext(Dispatchers.Main) { status = "Download failed: ${err.message}" }
                    }
                }
            }) { Text(stringResource(R.string.backup_restore_latest)) }
        }

        lockedRawJson?.let { (rawJson, sourceLabel) ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x44000000))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("${stringResource(R.string.backup_unlock_title)} ($sourceLabel)", color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                Text(stringResource(R.string.backup_unlock_hint), color = Color(0xCCFFFFFF), fontSize = 11.sp)
                OutlinedTextField(
                    value = unlockPassphrase,
                    onValueChange = { unlockPassphrase = it },
                    label = { Text(stringResource(R.string.backup_passphrase_label)) },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        runCatching { adapter.decodeClientBackupPayload(rawJson, unlockPassphrase) }
                            .onSuccess { decoded ->
                                if (decoded is DecodedBackupPayload.Decrypted) {
                                    lockedRawJson = null
                                    unlockPassphrase = ""
                                    pendingDoc = decoded.document
                                    status = "Decrypted $sourceLabel (${decoded.document.meta.contentSha256.take(8)})"
                                } else {
                                    status = "Password required"
                                }
                            }
                            .onFailure { err -> status = "Decrypt failed: ${err.message}" }
                    }) { Text(stringResource(R.string.backup_unlock_button)) }
                    OutlinedButton(onClick = {
                        lockedRawJson = null
                        unlockPassphrase = ""
                    }) { Text(stringResource(R.string.action_cancel)) }
                }
            }
        }

        pendingDoc?.let { doc ->
            val diff = remember(doc) { adapter.previewDiff(doc) }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0x44000000))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "Preview: ${diff.platform.wire} · ${diff.phonePages}p / ${diff.phoneItems} items / ${diff.smartWidgets} smart widgets",
                    color = MaterialTheme.colorScheme.primary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (sec in ConfigSection.entries) {
                        val checked = sec in selectedSections
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = checked,
                                onCheckedChange = { on ->
                                    selectedSections = if (on) selectedSections + sec else selectedSections - sec
                                },
                            )
                            Text(sec.wire, color = Color.White, fontSize = 11.sp)
                        }
                    }
                }
                val applyRestoreTitle = stringResource(R.string.backup_apply_restore)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = {
                        BiometricGateManager.authenticateIfSupported(
                            context = context,
                            title = applyRestoreTitle,
                            onSuccess = {
                                scope.launch {
                                    val res = adapter.importDocument(doc, selectedSections.ifEmpty { ConfigSection.ALL }, passphrase = passphrase.ifBlank { null })
                                    pendingDoc = null
                                    val warnings = res.optJSONArray("warnings")
                                    val warnNote = if (warnings != null && warnings.length() > 0) " (${warnings.length()} warning(s): ${warnings.optString(0)})" else ""
                                    status = if (res.optBoolean("ok")) "Restored ${res.optJSONArray("appliedSections")?.length() ?: 0} sections$warnNote" else "Restore failed$warnNote"
                                }
                            },
                            onError = { err -> status = "Authentication required: $err" },
                        )
                    }) { Text(stringResource(R.string.backup_apply_restore)) }
                    OutlinedButton(onClick = { pendingDoc = null }) { Text(stringResource(R.string.action_cancel)) }
                }
            }
        }

        ClientOnlyBackupCardSection(
            adapter = adapter,
            passphrase = passphrase,
            onPayloadLoaded = { raw, src -> handleIncomingPayload(raw, src) },
            onStatus = { status = it },
        )

        if (status.isNotBlank()) {
            Text(status, color = Color(0xCCFFFFFF), fontSize = 11.sp)
        }
    }
}
