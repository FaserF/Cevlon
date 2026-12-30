// SPDX-License-Identifier: MIT
package app.flick.tv.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.flick.tv.phone.ai.AiProvenanceBadge
import app.flick.tv.phone.ai.OnDeviceAiSummaryCoordinator
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.pixelai.AiSummaryResult
import de.faserf.pixelai.GenAiDownloadState
import de.faserf.pixelai.GenAiModelStatus
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Interactive settings dialog for Pixel AI / Gemini Nano (AICore):
 * - Live model readiness & thermal/NPU budget
 * - Local-first and opt-in OmniRoute cloud fallback toggles
 * - On-demand Gemini Nano download trigger with progress
 * - Live on-device summary test showing output, tier badge, and latency
 */
@Composable
internal fun PixelAiSettingsDialog(
    cfg: FaserfRuntimeConfig,
    configStore: EcosystemConfigStore,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val coordinator = remember(ctx) { OnDeviceAiSummaryCoordinator.get(ctx) }
    val german = androidx.compose.ui.platform.LocalConfiguration.current.locales.get(0)
        ?.language.equals("de", ignoreCase = true)

    var modelStatus by remember { mutableStateOf(GenAiModelStatus.UNKNOWN) }
    var hwInfo by remember { mutableStateOf("") }
    var downloadLabel by remember { mutableStateOf<String?>(null) }
    var downloading by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var testOutput by remember { mutableStateOf<Pair<AiSummaryResult, Long>?>(null) }

    LaunchedEffect(Unit) {
        hwInfo = coordinator.hardwareSummary()
        modelStatus = coordinator.probeModelStatus()
    }

    val statusText = when (modelStatus) {
        GenAiModelStatus.AVAILABLE -> if (german) "Bereit · Gemini Nano (AICore)" else "Available · Gemini Nano (AICore)"
        GenAiModelStatus.DOWNLOADABLE -> if (german) "Download verfügbar (Gemini Nano)" else "Downloadable (Gemini Nano)"
        GenAiModelStatus.DOWNLOADING -> if (german) "Wird heruntergeladen…" else "Downloading…"
        GenAiModelStatus.UNAVAILABLE -> if (german) "Nicht verfügbar auf diesem Gerät" else "Unavailable on this device"
        GenAiModelStatus.UNKNOWN -> if (german) "Prüfe AICore…" else "Probing AICore…"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.AutoAwesome, null, tint = cs.primary) },
        title = { Text(if (german) "Pixel AI & Gemini Nano" else "Pixel AI & Gemini Nano") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(cs.surfaceContainerHigh)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(statusText, fontWeight = FontWeight.SemiBold, color = cs.onSurface, fontSize = 13.sp)
                    if (hwInfo.isNotBlank()) {
                        Text(hwInfo, color = cs.onSurfaceVariant, fontSize = 11.sp)
                    }
                    downloadLabel?.let {
                        Text(it, color = cs.primary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(if (german) "On-Device bevorzugen" else "Prefer On-Device AI", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        Text(if (german) "AICore / Gemini Nano zuerst nutzen" else "Use AICore / Gemini Nano first", color = cs.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(
                        checked = cfg.pixelAiPreferLocal,
                        onCheckedChange = { on -> configStore.update { it.copy(pixelAiPreferLocal = on) } },
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(if (german) "OmniRoute Cloud-Fallback" else "OmniRoute Cloud Fallback", fontWeight = FontWeight.Medium, fontSize = 13.sp)
                        Text(if (german) "Nur wenn lokal nicht verfügbar (Opt-in)" else "Only when Nano is unavailable (opt-in)", color = cs.onSurfaceVariant, fontSize = 11.sp)
                    }
                    Switch(
                        checked = cfg.omniRouteFallbackEnabled,
                        onCheckedChange = { on -> configStore.update { it.copy(omniRouteFallbackEnabled = on) } },
                    )
                }

                if (modelStatus == GenAiModelStatus.DOWNLOADABLE || downloading) {
                    Button(
                        enabled = !downloading,
                        onClick = {
                            downloading = true
                            scope.launch {
                                coordinator.downloadModel().collect { state ->
                                    when (state) {
                                        is GenAiDownloadState.Started ->
                                            downloadLabel = if (german) "Gestartet (${state.bytesToDownload / (1024 * 1024)} MB)" else "Started (${state.bytesToDownload / (1024 * 1024)} MB)"
                                        is GenAiDownloadState.Progress ->
                                            downloadLabel = "${state.totalBytesDownloaded / (1024 * 1024)} MB…"
                                        GenAiDownloadState.Completed -> {
                                            downloading = false
                                            modelStatus = GenAiModelStatus.AVAILABLE
                                            downloadLabel = if (german) "Download abgeschlossen" else "Download complete"
                                        }
                                        is GenAiDownloadState.Failed -> {
                                            downloading = false
                                            downloadLabel = state.message
                                        }
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (downloading) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = cs.onPrimary)
                        }
                        Text(if (german) "  Gemini Nano herunterladen" else "  Download Gemini Nano")
                    }
                }

                OutlinedButton(
                    enabled = !testing,
                    onClick = {
                        testing = true
                        scope.launch {
                            testOutput = coordinator.runDiagnosticTest(german)
                            testing = false
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    if (testing) {
                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    }
                    Text(if (german) "  On-Device-Test ausführen" else "  Test On-Device Summary")
                }

                testOutput?.let { (res, ms) ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(cs.tertiaryContainer.copy(alpha = 0.25f))
                            .padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AiProvenanceBadge(res.tier)
                            Text("${ms} ms", color = cs.onSurfaceVariant, fontSize = 11.sp)
                        }
                        Text(res.text, color = cs.onSurface, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(if (german) "Schließen" else "Close") }
        },
    )
}
