// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.linux.LinuxOtaStatus
import de.faserf.desktop.linux.LinuxTvRuntime
import de.faserf.desktop.state.DesktopAppController
import de.faserf.tvshell.TvSettingsSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Slide-over Google-TV System Settings drawer covering Bluetooth, Network, Display/Audio,
 * Hub & HA, UI Mode (`Auto | TV | Desktop`), Unified OTA Updates, and Power/Boot (incl. macOS OpenCore).
 */
@Composable
fun TvOsSettingsOverlay(
    controller: DesktopAppController,
    linuxRuntime: LinuxTvRuntime?,
    language: String,
    onOpenOobe: () -> Unit,
    onSwitchToDesktop: () -> Unit,
    onClose: () -> Unit,
) {
    val state by controller.state.collectAsState()
    val scope = rememberCoroutineScope()
    val de = language == "de"
    var selectedSection by remember { mutableStateOf(TvSettingsSection.BLUETOOTH) }
    var otaStatus by remember { mutableStateOf(LinuxOtaStatus()) }
    var macOsBootAvailable by remember { mutableStateOf(false) }
    var actionFeedback by remember { mutableStateOf("") }

    LaunchedEffect(linuxRuntime) {
        if (linuxRuntime != null) {
            withContext(Dispatchers.IO) {
                macOsBootAvailable = linuxRuntime.systemControl.detectMacOsBootAvailable()
            }
        }
    }

    Column(
        modifier = Modifier
            .width(460.dp)
            .fillMaxHeight()
            .background(Color(0xF50B111E))
            .border(1.dp, Color.White.copy(alpha = 0.12f))
            .padding(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (de) "Einstellungen" else "Settings", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.weight(1f))
            TvActionPill(label = "✕", primary = false, accent = Color(0xFF38BDF8), onClick = onClose)
        }

        LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(TvSettingsSection.entries) { section ->
                val active = section == selectedSection
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(if (active) Color(0xFF38BDF8).copy(alpha = 0.22f) else Color.White.copy(alpha = 0.05f))
                        .border(1.dp, if (active) Color(0xFF38BDF8) else Color.Transparent, RoundedCornerShape(12.dp))
                        .clickable { selectedSection = section }
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                ) {
                    Text(section.localizedLabel(language), color = Color.White, fontSize = 15.sp, fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal)
                }
            }

            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color.White.copy(alpha = 0.06f))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    when (selectedSection) {
                        TvSettingsSection.BLUETOOTH -> {
                            Text(if (de) "Bluetooth-Pairing & Fernbedienungen" else "Bluetooth Pairing & Remotes", color = Color.White, fontWeight = FontWeight.SemiBold)
                            TvActionPill(label = if (de) "Pairing-Modus starten" else "Start Pairing Beacon", primary = true, accent = Color(0xFF38BDF8)) {
                                scope.launch(Dispatchers.IO) {
                                    val ok = linuxRuntime?.systemControl?.startBluetoothPairingBeacon(120) ?: false
                                    actionFeedback = if (ok) "Bluetooth pairing active (120s)" else "Bluetooth unavailable on this host"
                                }
                            }
                        }
                        TvSettingsSection.NETWORK -> {
                            val eth = remember(linuxRuntime) { linuxRuntime?.systemControl?.isEthernetConnected() ?: true }
                            Text(if (eth) "Ethernet: Connected" else "Ethernet: Disconnected", color = Color(0xFF34D399))
                        }
                        TvSettingsSection.DISPLAY_SOUND -> {
                            TvActionPill(label = "Prefer HDMI Audio", primary = true, accent = Color(0xFF38BDF8)) {
                                scope.launch(Dispatchers.IO) {
                                    val ok = linuxRuntime?.systemControl?.preferHdmiAudioSink() ?: false
                                    actionFeedback = if (ok) "Switched audio sink to HDMI" else "No HDMI sink detected"
                                }
                            }
                            TvActionPill(label = "Enforce HDMI-Only", primary = false, accent = Color(0xFF38BDF8)) {
                                scope.launch(Dispatchers.IO) {
                                    linuxRuntime?.systemControl?.enforceHdmiOnly()
                                    actionFeedback = "HDMI-only rule applied"
                                }
                            }
                        }
                        TvSettingsSection.UI_MODE -> {
                            Text(if (de) "Aktuell: ${state.preferences.uiMode.uppercase()}" else "Current: ${state.preferences.uiMode.uppercase()}", color = Color.White.copy(alpha = 0.8f))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionPill(label = "Auto", primary = state.preferences.uiMode == "auto", accent = Color(0xFF38BDF8)) {
                                    controller.updatePreferences { it.copy(uiMode = "auto", forceTvMode = false) }
                                }
                                TvActionPill(label = "Desktop", primary = false, accent = Color(0xFF38BDF8), onClick = onSwitchToDesktop)
                            }
                        }
                        TvSettingsSection.SYSTEM_OTA -> {
                            Text(otaStatus.summary, color = Color.White.copy(alpha = 0.85f), fontSize = 14.sp)
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionPill(label = "Check Updates", primary = true, accent = Color(0xFF38BDF8)) {
                                    scope.launch(Dispatchers.IO) {
                                        if (linuxRuntime != null) {
                                            otaStatus = linuxRuntime.otaUpdater.checkUpdates()
                                        } else {
                                            controller.updateManager.checkNow(userInitiated = true)
                                            actionFeedback = "Checking GitHub Releases..."
                                        }
                                    }
                                }
                                if (otaStatus.hasAnyUpdate && linuxRuntime != null) {
                                    TvActionPill(label = "Install OTA", primary = false, accent = Color(0xFF34D399)) {
                                        scope.launch(Dispatchers.IO) {
                                            val res = linuxRuntime.otaUpdater.applyUpdates { state.playback != null }
                                            actionFeedback = if (res.exitCode == 0) "OTA installed" else res.stderr
                                        }
                                    }
                                }
                            }
                            TvActionPill(label = "Re-run Smart Setup", primary = false, accent = Color(0xFF94A3B8), onClick = onOpenOobe)
                        }
                        TvSettingsSection.HUB_HA -> {
                            Text("Hub: ${state.preferences.launcherAccountBaseUrl.ifBlank { "Standalone" }}", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                            Text("HA: ${state.preferences.haUrl.ifBlank { "Not configured" }}", color = Color.White.copy(alpha = 0.8f), fontSize = 13.sp)
                            Text("Companion Port: :${state.preferences.companionPort}", color = Color(0xFFA78BFA), fontSize = 13.sp)
                        }
                        TvSettingsSection.PROFILES -> {
                            Text("Preset: ${state.preferences.activePreset}", color = Color.White.copy(alpha = 0.8f))
                        }
                        TvSettingsSection.POWER -> {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                TvActionPill(label = "Sleep", primary = false, accent = Color(0xFF38BDF8)) {
                                    scope.launch(Dispatchers.IO) { linuxRuntime?.systemControl?.executeHelper("power-sleep") }
                                }
                                TvActionPill(label = "Reboot", primary = false, accent = Color(0xFFFBBF24)) {
                                    scope.launch(Dispatchers.IO) { linuxRuntime?.systemControl?.executeHelper("power-reboot") }
                                }
                            }
                            if (macOsBootAvailable) {
                                TvActionPill(label = "Reboot to macOS (OpenCore)", primary = true, accent = Color(0xFF34D399)) {
                                    scope.launch(Dispatchers.IO) { linuxRuntime?.systemControl?.executeHelper("reboot-macos") }
                                }
                            }
                        }
                    }
                    if (actionFeedback.isNotBlank()) {
                        Text(actionFeedback, color = Color(0xFF34D399), fontSize = 12.sp)
                    }
                }
            }
        }
    }
}
