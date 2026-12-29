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
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.tv.LinuxTvHostWiring
import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.desktop.windows.WindowsAutostart
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvshell.DesktopStartupMode
import de.faserf.tvshell.FullscreenMonitorTarget
import kotlinx.coroutines.launch

/**
 * Settings card for Windows/Linux Big Picture (TV) & Cast-Only Ambient Mode,
 * monitor target selection, display wake lock, idle auto-cast, and live Cast receivers.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DesktopBigPictureSettingsCard(
    prefs: DesktopPreferences,
    controller: DesktopAppController,
) {
    val scope = rememberCoroutineScope()
    var feedback by remember { mutableStateOf("") }
    val activeStartup = DesktopStartupMode.fromWire(prefs.startupMode)
    val activeMonitor = FullscreenMonitorTarget.fromWire(prefs.fullscreenMonitorTarget)

    fun syncAutostartIfEnabled(nextPrefs: DesktopPreferences) {
        scope.launch {
            if (LauncherWindowsSupport.isAutostartEnabledAsync()) {
                val args = WindowsAutostart.buildAutostartArgs(
                    startupMode = nextPrefs.startupMode,
                    startFullscreen = nextPrefs.startFullscreen,
                    startMinimized = nextPrefs.startupMode == DesktopStartupMode.DESKTOP.wire && !nextPrefs.startFullscreen,
                )
                LauncherWindowsSupport.setAutostartAsync(enabled = true, launchArgs = args)
            }
        }
    }

    fun applyReceivers(next: DesktopPreferences) {
        LinuxTvHostWiring.externalCastHost?.applyConfig(
            CastReceiverConfig(
                castOnlyMode = next.castOnlyMode,
                spotifyConnectEnabled = next.spotifyConnectEnabled,
                youtubeLoungeEnabled = next.youtubeLoungeEnabled,
                dlnaDmrEnabled = next.dlnaDmrEnabled,
                airplayEnabled = next.airplayEnabled,
                screenMirrorEnabled = next.screenMirrorEnabled,
            ),
        )
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "Big Picture & Cast-Only Mode",
                fontWeight = FontWeight.SemiBold,
                color = DesktopColors.TextPrimary,
            )
            Text(
                "Launch directly into fullscreen TV Big Picture or Chromecast-style Cast-Only ambient mode. Desktop remains the default.",
                color = DesktopColors.TextMuted,
                style = MaterialTheme.typography.bodySmall,
            )

            Text(tr("desk_ui_startup_mode"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (mode in DesktopStartupMode.entries) {
                    ProviderPill(mode.localizedLabel(prefs.language), selected = activeStartup == mode) {
                        val updated = prefs.copy(startupMode = mode.wire)
                        controller.updatePreferences { updated }
                        syncAutostartIfEnabled(updated)
                        feedback = "Startup mode set to ${mode.localizedLabel(prefs.language)}"
                    }
                }
            }

            ToggleRow("Start in Fullscreen", prefs.startFullscreen, tag = "setting/startFullscreen") { v ->
                val updated = prefs.copy(startFullscreen = v)
                controller.updatePreferences { updated }
                syncAutostartIfEnabled(updated)
            }

            ToggleRow("Auto-Fullscreen when entering TV / Cast-Only", prefs.autoFullscreenOnBigPicture, tag = "setting/autoFullscreenOnBigPicture") { v ->
                controller.updatePreferences { it.copy(autoFullscreenOnBigPicture = v) }
            }

            ToggleRow("Keep Display Awake in TV / Cast-Only Mode", prefs.keepDisplayAwakeInTvMode, tag = "setting/keepDisplayAwake") { v ->
                controller.updatePreferences { it.copy(keepDisplayAwakeInTvMode = v) }
            }

            Text(tr("desk_ui_fullscreen_monitor"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (target in FullscreenMonitorTarget.entries) {
                    ProviderPill(target.localizedLabel(prefs.language), selected = activeMonitor == target) {
                        controller.updatePreferences { it.copy(fullscreenMonitorTarget = target.wire) }
                    }
                }
                OutlinedButton(onClick = {
                    val origin = LinuxTvHostWiring.onCaptureMonitorOrigin?.invoke()
                    if (origin != null) {
                        controller.updatePreferences {
                            it.copy(
                                fullscreenMonitorTarget = FullscreenMonitorTarget.REMEMBERED.wire,
                                rememberedMonitorX = origin.first,
                                rememberedMonitorY = origin.second,
                            )
                        }
                        feedback = "Saved current monitor (${origin.first}, ${origin.second})"
                    } else {
                        feedback = "Monitor capture requires Windows host"
                    }
                }) {
                    Text(tr("desk_ui_use_current_monitor"))
                }
            }

            Text(tr("desk_ui_auto_cast_idle"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (mins in listOf(0, 5, 10, 15, 30)) {
                    ProviderPill(if (mins == 0) "Off" else "${mins}m", selected = prefs.idleAutoCastMinutes == mins) {
                        controller.updatePreferences { it.copy(idleAutoCastMinutes = mins) }
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    controller.updatePreferences { it.copy(castOnlyMode = true) }
                    controller.setUiMode(AdaptiveUiMode.TV)
                }) {
                    Text(tr("desk_ui_enter_cast_only"))
                }
                OutlinedButton(onClick = {
                    controller.updatePreferences { it.copy(castOnlyMode = false) }
                    controller.setUiMode(AdaptiveUiMode.TV)
                }) {
                    Text(tr("desk_ui_enter_tv_big_picture"))
                }
            }

            Text(tr("desk_ui_cast_receivers"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
            ToggleRow("Spotify Connect", prefs.spotifyConnectEnabled, tag = "setting/spotifyConnect") { v ->
                val next = prefs.copy(spotifyConnectEnabled = v)
                controller.updatePreferences { next }
                applyReceivers(next)
            }
            ToggleRow("YouTube Lounge (DIAL / MDX)", prefs.youtubeLoungeEnabled, tag = "setting/youtubeLounge") { v ->
                val next = prefs.copy(youtubeLoungeEnabled = v)
                controller.updatePreferences { next }
                applyReceivers(next)
            }
            ToggleRow("DLNA MediaRenderer", prefs.dlnaDmrEnabled, tag = "setting/dlnaDmr") { v ->
                val next = prefs.copy(dlnaDmrEnabled = v)
                controller.updatePreferences { next }
                applyReceivers(next)
            }
            ToggleRow("Screen Mirror (/ws/cast)", prefs.screenMirrorEnabled, tag = "setting/screenMirror") { v ->
                val next = prefs.copy(screenMirrorEnabled = v)
                controller.updatePreferences { next }
                applyReceivers(next)
            }
            ToggleRow("AirPlay (optional)", prefs.airplayEnabled, tag = "setting/airplay") { v ->
                val next = prefs.copy(airplayEnabled = v)
                controller.updatePreferences { next }
                applyReceivers(next)
            }

            DesktopCastConnectSettingsSection(prefs = prefs, controller = controller) { msg -> feedback = msg }

            if (feedback.isNotBlank()) {
                Text(feedback, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
