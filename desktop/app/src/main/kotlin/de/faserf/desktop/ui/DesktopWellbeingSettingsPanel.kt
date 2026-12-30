// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import de.faserf.desktop.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopAppController
import org.json.JSONObject

/**
 * Centralized Eye Care & Wellbeing settings panel for Desktop (Windows & Linux),
 * synced with Hub Wellbeing v2 REST/SSE and Windows built-in Night Light.
 */
@Composable
fun DesktopWellbeingSettingsPanel(controller: DesktopAppController) {
    val wb = controller.wellbeing
    val snap by wb.remoteSnapshot.collectAsState()
    val eyeCfg by wb.eyeCareConfig.collectAsState()
    val eyeState by wb.eyeCareTargetState.collectAsState()
    val backend by wb.eyeCareBackendStatus.collectAsState()

    val cfg = snap?.optJSONObject("config")
    val preset = cfg?.optString("preset", "off") ?: "off"
    val enabled = cfg?.optBoolean("enabled", eyeCfg.enabled) ?: eyeCfg.enabled
    val totalMin = snap?.optDouble("total_screen_minutes", 0.0)?.toInt() ?: 0
    val cinemaPaused = eyeState.cinemaPaused || (snap?.optBoolean("cinema_paused", false) == true)

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column {
                    Text(tr("desk_ui_eyecare_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                    Text(
                        "${backend.detail} · Today: ${totalMin}m",
                        style = MaterialTheme.typography.bodySmall,
                        color = DesktopColors.TextMuted,
                    )
                }
                if (!enabled) {
                    Button(onClick = { wb.applyPreset("calm_defaults") }) { Text(tr("desk_ui_enable_calm_defaults")) }
                } else {
                    OutlinedButton(onClick = { wb.toggleCinemaPause(!cinemaPaused, 120) }) {
                        Text(if (cinemaPaused) "End Cinema Pause" else "2h Cinema Pause")
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((id, label) in listOf("off" to "Off", "relaxed" to "Relaxed", "balanced" to "Balanced", "strict" to "Strict")) {
                    ProviderPill(label, selected = preset == id) { wb.applyPreset(id) }
                }
            }

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Circadian Blue-Light Filter (${eyeCfg.eveningKelvin}K -> ${eyeCfg.nightKelvin}K)", color = DesktopColors.TextPrimary)
                Switch(
                    checked = eyeCfg.enabled,
                    onCheckedChange = { v -> wb.patchConfig(JSONObject().put("enabled", v || enabled).put("circadian", JSONObject().put("enabled", v))) },
                )
            }

            Column {
                Text("Evening Warmth: ${eyeCfg.eveningKelvin}K", style = MaterialTheme.typography.bodySmall, color = DesktopColors.TextMuted)
                Slider(
                    value = eyeCfg.eveningKelvin.toFloat(),
                    valueRange = 1800f..6500f,
                    onValueChangeFinished = {},
                    onValueChange = { k ->
                        val rounded = (k / 100f).toInt() * 100
                        wb.patchConfig(JSONObject().put("circadian", JSONObject().put("evening_kelvin", rounded)))
                    },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (backend.supportsOsNightLight) {
                    OutlinedButton(onClick = { wb.eyeCareDriver.openWindowsNightLightSettings() }) {
                        Text(tr("desk_ui_os_night_light"))
                    }
                }
                OutlinedButton(onClick = { wb.resetAnalytics() }) {
                    Text(tr("desk_ui_reset_30d_stats"))
                }
            }
        }
    }
}
