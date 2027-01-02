// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfDesktopSkeleton
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.windows.LauncherPermissionsSnapshot
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.desktop.windows.WindowsToastBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Reusable Windows Permissions, Firewall, Autostart, Focus Assist, and Telegram Session Gate health card.
 * Rendered in both Settings and Automations Tab 4 (matching `hermes-plugins/windows-automation`).
 */
@Composable
fun WindowsPermissionsPanel(
    preferences: DesktopPreferences,
    controller: DesktopAppController,
) {
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableStateOf(0) }
    var feedback by remember { mutableStateOf("") }
    val i18n = LocalDesktopI18n.current
    var snapshot by remember { mutableStateOf<LauncherPermissionsSnapshot?>(null) }
    var autostartChecked by remember { mutableStateOf(false) }
    var loading by remember { mutableStateOf(true) }

    LaunchedEffect(
        refreshTick,
        preferences.telegramApprovalRequired,
        preferences.respectFocusAssist,
    ) {
        loading = true
        val snap = LauncherWindowsSupport.inspectPermissionsAsync(
            telegramApprovalRequired = preferences.telegramApprovalRequired,
            omnideskConnected = controller.omnideskStatus.value.daemonOnline,
            respectFocusAssist = preferences.respectFocusAssist,
            forceRefreshFirewall = refreshTick > 0,
        )
        val autoOn = LauncherWindowsSupport.isAutostartEnabledAsync()
        snapshot = snap
        autostartChecked = autoOn
        loading = false
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        tr("desk_win_perm_title"),
                        fontWeight = FontWeight.SemiBold,
                        color = DesktopColors.TextPrimary,
                    )
                    Text(
                        snapshot?.let { "${it.readyCount}/${it.totalCount} ${tr("desk_win_perm_ready")}" } ?: tr("desk_loading"),
                        color = DesktopColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                OutlinedButton(onClick = { refreshTick++ }) {
                    Text(tr("desk_win_perm_refresh"), maxLines = 1, softWrap = false)
                }
            }

            if (loading && snapshot == null) {
                repeat(4) {
                    FaserfDesktopSkeleton(modifier = Modifier.fillMaxWidth().height(36.dp))
                }
            } else {
                snapshot?.checks?.forEach { check ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(check.label, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodyMedium)
                            Text(check.detail, color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                        Text(
                            text = if (check.granted) "OK" else "!",
                            color = if (check.granted) DesktopColors.Accent else DesktopColors.Warning,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_autostart_toggle"), color = DesktopColors.TextPrimary)
                Switch(
                    checked = autostartChecked,
                    onCheckedChange = { enabled ->
                        scope.launch {
                            val ok = LauncherWindowsSupport.setAutostartAsync(enabled)
                            autostartChecked = enabled && ok
                            feedback = if (ok) i18n.get("desk_win_autostart_saved") else i18n.get("desk_win_action_windows_only")
                            refreshTick++
                        }
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_telegram_gate"), color = DesktopColors.TextPrimary)
                Switch(
                    checked = preferences.telegramApprovalRequired,
                    onCheckedChange = { enabled ->
                        controller.updatePreferences { it.copy(telegramApprovalRequired = enabled) }
                        refreshTick++
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_focus_assist"), color = DesktopColors.TextPrimary)
                Switch(
                    checked = preferences.respectFocusAssist,
                    onCheckedChange = { enabled ->
                        controller.updatePreferences { it.copy(respectFocusAssist = enabled) }
                        refreshTick++
                    },
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("desk_win_auto_mute_call"), color = DesktopColors.TextPrimary, modifier = Modifier.weight(1f))
                Switch(
                    checked = preferences.autoMuteOnCall,
                    onCheckedChange = { enabled ->
                        controller.updatePreferences { it.copy(autoMuteOnCall = enabled) }
                    },
                )
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    scope.launch {
                        val ok = withContext(Dispatchers.IO) { LauncherWindowsSupport.requestElevatedFirewallRules() }
                        feedback = if (ok) i18n.get("desk_win_firewall_requested") else i18n.get("desk_win_action_windows_only")
                    }
                }) {
                    Text(tr("desk_win_firewall_btn"))
                }
                OutlinedButton(onClick = {
                    scope.launch {
                        val shown = withContext(Dispatchers.IO) {
                            WindowsToastBridge.showToast(
                                title = LauncherWindowsSupport.APP_LABEL,
                                body = i18n.get("desk_win_test_toast_body"),
                                appUserModelId = LauncherWindowsSupport.APP_USER_MODEL_ID,
                                appLabel = LauncherWindowsSupport.APP_LABEL,
                                respectFocusAssist = false,
                                fallbackTrayNotify = { t, b -> controller.onTrayNotification?.invoke(t, b) },
                            )
                        }
                        feedback = if (shown) i18n.get("desk_win_test_toast_sent") else i18n.get("desk_win_action_windows_only")
                    }
                }) {
                    Text(tr("desk_win_test_toast_btn"))
                }
            }

            if (feedback.isNotBlank()) {
                Text(feedback, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
            }

            // Centralized Windows 11 Native Capabilities (v11.3.0)
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    "Global Hotkeys & Native Integrations",
                    color = DesktopColors.TextPrimary,
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    "Hermes: Ctrl+Alt+H · Palette: Ctrl+Alt+Space · Play/Pause: Ctrl+Alt+P · Continuity: Ctrl+Alt+V",
                    color = DesktopColors.TextMuted,
                    style = MaterialTheme.typography.bodySmall,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val exe = ProcessHandle.current().info().command().orElse("")
                        val ok = if (exe.isNotBlank()) {
                            de.faserf.desktop.windows.WindowsFileAndProtocolRegistrar.registerDefaultMediaAssociations(
                                appName = LauncherWindowsSupport.APP_LABEL,
                                progIdPrefix = LauncherWindowsSupport.APP_NAME,
                                executablePath = exe,
                            ) > 0
                        } else false
                        feedback = if (ok) "Media file associations registered (.m3u8, .flac, .mp3, .mp4, .mkv)." else "File associations require Windows host."
                    }) {
                        Text(tr("desk_ui_register_media_assoc"))
                    }
                    OutlinedButton(onClick = {
                        val res = de.faserf.desktop.omnidesk.OmniDeskWinRtClient().verifyWindowsHello("Test Windows Hello gate")
                        feedback = "Windows Hello: ${if (res.verified) "Verified" else res.status}"
                    }) {
                        Text(tr("desk_ui_test_win_hello"))
                    }
                }
            }
        }
    }
}
