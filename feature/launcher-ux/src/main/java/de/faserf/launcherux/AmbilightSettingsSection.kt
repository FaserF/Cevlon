package de.faserf.launcherux

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.TuningConfigStore

/**
 * Compact settings section for opt-in screen-to-HA Ambilight sync, live status,
 * segment placement calibration, and snapshot restoration.
 */
@Composable
fun AmbilightSettingsItems(
    tuningStore: TuningConfigStore?,
    statusSummary: String,
    onCalibrate: () -> Unit,
    onRestoreLights: () -> Unit,
    onNotice: (String) -> Unit,
) {
    if (tuningStore == null) return
    val tuning by tuningStore.state.collectAsState()
    val hasSegments = tuning.segmentEntityList().isNotEmpty()
    val profileOrder = listOf("calm", "cinema", "dynamic")
    val profileLabel = when (tuning.ambilightProfile.lowercase()) {
        "cinema" -> "Cinema (4s glide, balanced)"
        "dynamic" -> "Dynamic (1.5s, vivid)"
        else -> "Calm (5s glide, cozy)"
    }
    val warmthSteps = listOf(0.0f, 0.25f, 0.40f)
    val warmthLabel = when {
        tuning.ambilightWarmthBias >= 0.35f -> "Cozy (40% warm balance)"
        tuning.ambilightWarmthBias >= 0.15f -> "Warm (25% balanced)"
        else -> "Neutral (0% raw RGB)"
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        AmbilightRow(
            title = "Active controller",
            detail = statusSummary.ifBlank { "Idle / HA Controlled" },
            icon = Icons.Default.Palette,
        ) {
            onNotice("Controller: ${statusSummary.ifBlank { "HA Context Engine" }}")
        }
        AmbilightRow(
            title = "Ambilight & light sync (opt-in)",
            detail = if (tuning.ambilightEnabled) "ON · Pauses Adaptive Lighting & DreamView" else "OFF · Sync screen colors to active HA lights",
            icon = Icons.Default.Lightbulb,
        ) {
            val next = !tuning.ambilightEnabled
            tuningStore.update { it.copy(ambilightEnabled = next) }
            onNotice("Ambilight: ${if (next) "ON" else "OFF"}")
        }
        AmbilightRow(
            title = "Ambilight profile",
            detail = profileLabel,
            icon = Icons.Default.Speed,
        ) {
            val idx = profileOrder.indexOf(tuning.ambilightProfile.lowercase())
            val next = profileOrder[(idx + 1).mod(profileOrder.size)]
            tuningStore.update { it.copy(ambilightProfile = next) }
            onNotice("Ambilight profile: ${next.replaceFirstChar { c -> c.uppercase() }}")
        }
        AmbilightRow(
            title = "LED warm white-balance",
            detail = warmthLabel,
            icon = Icons.Default.WbSunny,
        ) {
            val idx = warmthSteps.indexOfFirst { kotlin.math.abs(it - tuning.ambilightWarmthBias) < 0.08f }
            val next = warmthSteps[(idx + 1).mod(warmthSteps.size)]
            tuningStore.update { it.copy(ambilightWarmthBias = next) }
            onNotice("Warmth balance: ${(next * 100).toInt()}%")
        }
        AmbilightRow(
            title = "Minimum brightness",
            detail = "${tuning.ambilightMinBrightness}% floor across BLE strip & HA lamps",
            icon = Icons.Default.WbSunny,
        ) {
            val steps = listOf(10, 20, 30, 40, 50, 60)
            val idx = steps.indexOfFirst { it >= tuning.ambilightMinBrightness }.takeIf { it >= 0 } ?: 0
            val next = steps[(idx + 1).mod(steps.size)]
            tuningStore.update { it.copy(ambilightMinBrightness = next) }
            onNotice("Ambilight minimum brightness: $next%")
        }
        AmbilightRow(
            title = "Direct BLE strip (H6199)",
            detail = if (tuning.ambilightBleEnabled) "ON · 15-zone local Bluetooth LE (${tuning.ambilightBleMac.ifBlank { "auto-scan" }})" else "OFF · Use Home Assistant only",
            icon = Icons.Default.Tune,
        ) {
            val next = !tuning.ambilightBleEnabled
            tuningStore.update { it.copy(ambilightBleEnabled = next) }
            onNotice("BLE Ambilight: ${if (next) "ON" else "OFF"}")
        }
        AmbilightRow(
            title = "Strip coverage (15 zones)",
            detail = if (tuning.ambilightBleSides == "3_sided") "3-sided · Left, Top, Right (4 / 7 / 4)" else "4-sided · Left, Top, Right, Bottom (3 / 5 / 3 / 4)",
            icon = Icons.Default.Tune,
        ) {
            val next = if (tuning.ambilightBleSides == "3_sided") "4_sided" else "3_sided"
            tuningStore.update { it.copy(ambilightBleSides = next) }
            onNotice("Strip coverage: ${if (next == "3_sided") "3-sided" else "4-sided"}")
        }
        AmbilightRow(
            title = "Smooth gradient & per-zone brightness",
            detail = "Gradient: ${if (tuning.ambilightBleGradient) "ON" else "OFF"} · Brightness: ${if (tuning.ambilightBlePerZoneBrightness) "ON" else "OFF"}",
            icon = Icons.Default.Palette,
        ) {
            val (nextGrad, nextBri) = when {
                tuning.ambilightBleGradient && tuning.ambilightBlePerZoneBrightness -> true to false
                tuning.ambilightBleGradient && !tuning.ambilightBlePerZoneBrightness -> false to true
                !tuning.ambilightBleGradient && tuning.ambilightBlePerZoneBrightness -> false to false
                else -> true to true
            }
            tuningStore.update { it.copy(ambilightBleGradient = nextGrad, ambilightBlePerZoneBrightness = nextBri) }
            onNotice("Gradient=${if (nextGrad) "ON" else "OFF"}, Per-zone brightness=${if (nextBri) "ON" else "OFF"}")
        }
        if (hasSegments) {
            AmbilightRow(
                title = "Calibrate segments",
                detail = "Cycle each segment red for 3 s to check placement",
                icon = Icons.Default.Tune,
            ) {
                onCalibrate()
                onNotice("Ambilight calibration started")
            }
        }
        AmbilightRow(
            title = "Restore lights",
            detail = "Stop sync and restore previous colors/effects",
            icon = Icons.Default.Restore,
        ) {
            onRestoreLights()
            onNotice("Restoring saved light states")
        }
    }
}

@Composable
private fun AmbilightRow(title: String, detail: String, icon: ImageVector, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(14.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.27f),
            contentColor = MaterialTheme.colorScheme.onSurface,
            focusedContainerColor = MaterialTheme.colorScheme.primary,
            focusedContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.015f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(icon, null, modifier = Modifier.size(20.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                Text(detail, fontSize = 12.sp, color = androidx.compose.material3.LocalContentColor.current.copy(alpha = 0.78f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Icon(Icons.Default.ChevronRight, null, modifier = Modifier.size(18.dp))
        }
    }
}
