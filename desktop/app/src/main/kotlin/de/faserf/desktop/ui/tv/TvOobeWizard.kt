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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.desktop.linux.LinuxBluetoothDevice
import de.faserf.desktop.linux.LinuxTvRuntime
import de.faserf.desktop.state.DesktopAppController
import de.faserf.tvshell.TvOobeReadiness
import de.faserf.tvshell.TvOobeState
import de.faserf.tvshell.TvOobeStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Google-TV-style Smart First-Run Setup (OOBE) driven by centralized [TvOobeState].
 * Zero-input capable: activates BlueZ pairing beacon immediately while simultaneously exposing
 * Companion `:8765` Phone Remote and Home Assistant auto-discovery fallback.
 */
@Composable
fun TvOobeWizard(
    controller: DesktopAppController,
    linuxRuntime: LinuxTvRuntime?,
    language: String,
    accentColor: Color,
    onFinished: () -> Unit,
) {
    val state by controller.state.collectAsState()
    var oobe by remember { mutableStateOf(TvOobeState(selectedLanguage = language)) }
    var btDevices by remember { mutableStateOf<List<LinuxBluetoothDevice>>(emptyList()) }
    val de = oobe.selectedLanguage == "de"

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val beaconOk = linuxRuntime?.systemControl?.startBluetoothPairingBeacon(180) ?: false
            val devs = linuxRuntime?.systemControl?.listBluetoothDevices().orEmpty()
            val ethOk = linuxRuntime?.systemControl?.isEthernetConnected() ?: false
            val hdmiOk = linuxRuntime?.systemControl?.listDisplays()?.any { it.isHdmi && it.enabled } ?: true
            btDevices = devs
            oobe = oobe.withReadiness(
                TvOobeReadiness(
                    bluetoothPairedCount = devs.count { it.paired },
                    bluetoothBeaconActive = beaconOk,
                    companionServerPort = state.preferences.companionPort,
                    homeAssistantConnected = state.preferences.haUrl.isNotBlank(),
                    hubConnected = state.preferences.launcherAccountBaseUrl.isNotBlank(),
                    ethernetConnected = ethOk,
                    hdmiConnected = hdmiOk,
                ),
            )
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xF5060A12)),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            modifier = Modifier
                .width(860.dp)
                .clip(RoundedCornerShape(28.dp))
                .background(Color(0xFF0E1525))
                .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(28.dp))
                .padding(40.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Cevlon TV OS", color = accentColor, fontSize = 14.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                Spacer(Modifier.weight(1f))
                TvOobeStep.entries.filter { it != TvOobeStep.DONE }.forEach { step ->
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(if (step.index <= oobe.currentStep.index) accentColor else Color.White.copy(alpha = 0.18f)),
                    )
                }
            }

            Text(
                text = oobe.currentStep.localizedTitle(oobe.selectedLanguage),
                color = Color.White,
                fontSize = 30.sp,
                fontWeight = FontWeight.SemiBold,
            )

            when (oobe.currentStep) {
                TvOobeStep.PAIRING_REMOTE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(18.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Default.Bluetooth, contentDescription = null, tint = accentColor, modifier = Modifier.size(30.dp))
                            Text(if (de) "Bluetooth-Pairing aktiv" else "Bluetooth Pairing Active", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (btDevices.isEmpty()) {
                                    if (de) "Versetze Tastatur oder Controller in den Pairing-Modus." else "Put your keyboard or controller into pairing mode."
                                } else {
                                    btDevices.take(4).joinToString("\n") { "• ${it.name} (${if (it.connected) "connected" else "found"})" }
                                },
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 14.sp,
                            )
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(18.dp))
                                .background(Color.White.copy(alpha = 0.06f))
                                .padding(20.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(Icons.Default.Hub, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(30.dp))
                            Text(if (de) "Fallback ohne Bluetooth" else "No-Bluetooth Fallback Ready", color = Color.White, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (de) "Smartphone-Remote: LAN Port :${state.preferences.companionPort}\nHome Assistant MQTT / WebSocket aktiv."
                                else "Phone Remote: LAN Port :${state.preferences.companionPort}\nHome Assistant MQTT / WebSocket active.",
                                color = Color.White.copy(alpha = 0.72f),
                                fontSize = 14.sp,
                            )
                        }
                    }
                }
                TvOobeStep.LANGUAGE -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        TvActionPill(label = "English", primary = oobe.selectedLanguage == "en", accent = accentColor) {
                            oobe = oobe.copy(selectedLanguage = "en")
                            controller.updatePreferences { it.copy(language = "en") }
                        }
                        TvActionPill(label = "Deutsch", primary = oobe.selectedLanguage == "de", accent = accentColor) {
                            oobe = oobe.copy(selectedLanguage = "de")
                            controller.updatePreferences { it.copy(language = "de") }
                        }
                    }
                }
                TvOobeStep.NETWORK -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.Wifi, contentDescription = null, tint = accentColor)
                        Text(
                            if (oobe.readiness.isOnline) "Connected" else "Connect Wi-Fi in Settings or plug in Ethernet.",
                            color = Color.White.copy(alpha = 0.8f),
                        )
                    }
                }
                TvOobeStep.HUB_AND_HA -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = Color(0xFF34D399))
                        Text(
                            "Hub: ${state.preferences.launcherAccountBaseUrl.ifBlank { "Standalone" }}  ·  HA: ${state.preferences.haUrl.ifBlank { "Ready via discovery" }}",
                            color = Color.White.copy(alpha = 0.82f),
                        )
                    }
                }
                TvOobeStep.DISPLAY_AUDIO -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.Tv, contentDescription = null, tint = accentColor)
                        Text(
                            if (de) "HDMI-Ausgang & PipeWire-Audio sind bereit." else "HDMI output & PipeWire audio are ready.",
                            color = Color.White.copy(alpha = 0.82f),
                        )
                    }
                }
                TvOobeStep.DONE -> {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = Color(0xFF34D399), modifier = Modifier.size(32.dp))
                        Text(if (de) "Alles bereit!" else "You're all set!", color = Color.White, fontSize = 20.sp)
                    }
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                if (oobe.currentStep.index > 0) {
                    TvActionPill(label = if (de) "Zurück" else "Back", primary = false, accent = accentColor) {
                        oobe = oobe.previous()
                    }
                }
                Spacer(Modifier.weight(1f))
                TvActionPill(label = if (de) "Überspringen" else "Skip Setup", primary = false, accent = accentColor) {
                    onFinished()
                }
                TvActionPill(
                    label = if (oobe.currentStep == TvOobeStep.DISPLAY_AUDIO || oobe.currentStep == TvOobeStep.DONE) {
                        if (de) "Fertig" else "Finish"
                    } else {
                        if (de) "Weiter" else "Continue"
                    },
                    primary = true,
                    accent = accentColor,
                ) {
                    val next = oobe.next()
                    if (next.completed) onFinished() else oobe = next
                }
            }
        }
    }
}
