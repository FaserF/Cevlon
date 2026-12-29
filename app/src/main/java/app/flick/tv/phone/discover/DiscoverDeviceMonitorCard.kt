// SPDX-License-Identifier: MIT
package app.flick.tv.phone.discover

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.FlashlightOff
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.ScreenRotation
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.flick.tv.phone.PhoneQuickToggleController
import app.flick.tv.phone.PhoneQuickToggleId
import app.flick.tv.phone.smartspace.DeviceSystemSignals
import app.flick.tv.phone.smartspace.SmartSpaceCopy

private data class QuickToggleChipSpec(
    val id: PhoneQuickToggleId,
    val label: String,
    val icon: ImageVector,
    val active: Boolean,
)

/**
 * Compact Device, Battery, Bluetooth & Interactive Quick-Toggles card inside Discover+.
 * - Tap = real toggle (or Android inline panel where Q+ restricts direct toggle).
 * - Press & Hold = opens the matching Android System Settings screen directly.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun DiscoverDeviceMonitorCard(
    signals: DeviceSystemSignals,
    german: Boolean,
    onToggleFlashlight: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val haptics = LocalHapticFeedback.current
    val cs = MaterialTheme.colorScheme
    var toggleState by remember(ctx) { mutableStateOf(PhoneQuickToggleController.readLiveState(ctx, signals.flashlightOn)) }

    LaunchedEffect(signals.flashlightOn, signals.dndActive) {
        toggleState = PhoneQuickToggleController.readLiveState(ctx, signals.flashlightOn)
    }

    val chips = listOf(
        QuickToggleChipSpec(PhoneQuickToggleId.WIFI, "Wi-Fi", Icons.Rounded.Wifi, toggleState.wifiEnabled),
        QuickToggleChipSpec(PhoneQuickToggleId.BLUETOOTH, "Bluetooth", Icons.Rounded.Bluetooth, toggleState.bluetoothEnabled),
        QuickToggleChipSpec(
            PhoneQuickToggleId.TORCH,
            if (german) "Lampe" else "Torch",
            if (toggleState.flashlightOn) Icons.Rounded.FlashlightOn else Icons.Rounded.FlashlightOff,
            toggleState.flashlightOn,
        ),
        QuickToggleChipSpec(PhoneQuickToggleId.DND, if (german) "Nicht stören" else "DND", Icons.Rounded.DoNotDisturbOn, toggleState.dndActive),
        QuickToggleChipSpec(PhoneQuickToggleId.AUTO_ROTATE, if (german) "Drehen" else "Rotate", Icons.Rounded.ScreenRotation, toggleState.autoRotateEnabled),
        QuickToggleChipSpec(PhoneQuickToggleId.PRIVATE_DNS, "DNS", Icons.Rounded.Dns, toggleState.privateDnsActive),
        QuickToggleChipSpec(PhoneQuickToggleId.SYSTEM, if (german) "System" else "System", Icons.Rounded.Settings, false),
    )

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cs.surfaceContainerHigh.copy(alpha = 0.9f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.25f)),
        modifier = modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHighest, modifier = Modifier.weight(1f)) {
                    Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.BatteryChargingFull, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                        Column {
                            Text(
                                text = if (signals.batteryPct >= 0) "${signals.batteryPct}%${if (signals.isCharging) " ⚡" else ""}" else "—",
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Bold,
                            )
                            val sub = buildList {
                                if (signals.batteryTempC > 0f) add("${"%.1f".format(signals.batteryTempC)}°C")
                                if (signals.chargeRemainingMin > 0) add("~${signals.chargeRemainingMin}m")
                            }.joinToString(" · ")
                            if (sub.isNotBlank()) Text(sub, style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                        }
                    }
                }
                if (signals.storageFreeGb >= 0) {
                    Surface(shape = RoundedCornerShape(14.dp), color = cs.surfaceContainerHighest, modifier = Modifier.weight(1f)) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Icon(Icons.Rounded.Storage, null, tint = cs.primary, modifier = Modifier.size(18.dp))
                            Column {
                                Text("${signals.storageFreeGb} GB", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                Text(if (german) "Freier Speicher" else "Free storage", style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (signals.bluetoothDevices.isNotEmpty()) {
                Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    signals.bluetoothDevices.forEach { bt ->
                        Surface(shape = RoundedCornerShape(999.dp), color = cs.primaryContainer.copy(alpha = 0.65f)) {
                            Row(modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                                Icon(Icons.Rounded.Bluetooth, null, tint = cs.onPrimaryContainer, modifier = Modifier.size(14.dp))
                                Text(SmartSpaceCopy.btConnected(bt.name, bt.batteryPct), style = MaterialTheme.typography.labelSmall, color = cs.onPrimaryContainer, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }

            Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                chips.forEach { chip ->
                    val shape = RoundedCornerShape(12.dp)
                    val bg = if (chip.active) cs.primaryContainer else cs.surfaceContainerHighest
                    val fg = if (chip.active) cs.onPrimaryContainer else cs.onSurfaceVariant
                    val border = if (chip.active) cs.primary.copy(alpha = 0.4f) else cs.outlineVariant.copy(alpha = 0.3f)
                    Surface(
                        shape = shape,
                        color = bg,
                        border = BorderStroke(1.dp, border),
                        modifier = Modifier
                            .clip(shape)
                            .combinedClickable(
                                onClick = {
                                    if (chip.id == PhoneQuickToggleId.TORCH) {
                                        onToggleFlashlight()
                                        toggleState = PhoneQuickToggleController.readLiveState(ctx, !toggleState.flashlightOn)
                                    } else {
                                        val res = PhoneQuickToggleController.toggle(ctx, chip.id, toggleState, german)
                                        toggleState = res.state
                                        PhoneQuickToggleController.showToastIfNotBlank(ctx, res.message)
                                    }
                                },
                                onLongClick = {
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    PhoneQuickToggleController.openAndroidSettings(ctx, chip.id)
                                },
                            ),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Icon(chip.icon, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                            Text(chip.label, style = MaterialTheme.typography.labelMedium, color = fg, maxLines = 1)
                        }
                    }
                }
            }
            Text(
                text = if (german) "Tippen = Umschalten · Gedrückt halten = Android-Einstellungen" else "Tap = toggle · Hold = Android Settings",
                style = MaterialTheme.typography.labelSmall,
                color = cs.onSurfaceVariant.copy(alpha = 0.78f),
            )
        }
    }
}
