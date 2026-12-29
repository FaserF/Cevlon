// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.tv.LinuxTvHostWiring

/**
 * Flexible Settings section for Official YouTube TV Code Remote Pairing (SmartTube-style),
 * per-protocol Native Virtual App routing, Return-to-Ambient timers, and SMTC/MPRIS sync.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopCastConnectSettingsSection(
    prefs: DesktopPreferences,
    controller: DesktopAppController,
    onFeedback: (String) -> Unit,
) {
    var codeTick by remember { mutableStateOf(0) }
    val ytCode = remember(codeTick) { LinuxTvHostWiring.externalCastHost?.youtubePairingCode.orEmpty().ifBlank { "Starting…" } }
    val paired = remember(codeTick) { LinuxTvHostWiring.externalCastHost?.pairedYoutubeClients.orEmpty() }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("desk_ui_yt_tv_pairing"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
        Text(
            "YouTube App → Settings → Watch on TV → Enter TV code: $ytCode",
            color = DesktopColors.TextMuted,
            style = MaterialTheme.typography.bodySmall,
        )
        if (paired.isNotEmpty()) {
            Text("Paired phones: ${paired.joinToString(", ")}", color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val next = LinuxTvHostWiring.externalCastHost?.refreshYoutubePairingCode()
                codeTick++
                onFeedback(if (!next.isNullOrBlank()) "YouTube TV Code: $next" else "Unable to refresh YouTube code")
            }) { Text(tr("desk_ui_refresh_tv_code")) }
            OutlinedButton(onClick = {
                val next = LinuxTvHostWiring.externalCastHost?.resetYoutubePairing()
                codeTick++
                onFeedback(if (!next.isNullOrBlank()) "Unlinked. New code: $next" else "Unlinked all YouTube phones")
            }) { Text(tr("desk_ui_unlink_all")) }
        }
        ToggleRow("Show YouTube TV Code on Ambient", prefs.showYoutubePairingCodeOnAmbient, tag = "setting/showYtCodeAmbient") { v ->
            controller.updatePreferences { it.copy(showYoutubePairingCodeOnAmbient = v) }
        }

        Text(tr("desk_ui_native_virtual_app_routing"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
        TargetSelectorRow("YouTube Target", prefs.youtubeTargetApp, listOf("video_hub", "cinema", "external")) { v ->
            controller.updatePreferences { it.copy(youtubeTargetApp = v) }
        }
        TargetSelectorRow("Spotify Target", prefs.spotifyTargetApp, listOf("music_hub", "external")) { v ->
            controller.updatePreferences { it.copy(spotifyTargetApp = v) }
        }
        TargetSelectorRow("DLNA Target", prefs.dlnaTargetApp, listOf("auto", "cinema", "music_hub", "video_hub")) { v ->
            controller.updatePreferences { it.copy(dlnaTargetApp = v) }
        }

        Text(tr("desk_ui_return_ambient_policy"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (sec in listOf(0, 15, 30, 60)) {
                ProviderPill(if (sec == 0) "Stop: Stay" else "Stop: ${sec}s", selected = prefs.returnToAmbientOnStopSec == sec) {
                    controller.updatePreferences { it.copy(returnToAmbientOnStopSec = sec) }
                }
            }
        }
        ToggleRow("Return to Home in Full TV Mode", prefs.returnInFullTvMode, tag = "setting/returnFullTv") { v ->
            controller.updatePreferences { it.copy(returnInFullTvMode = v) }
        }
        ToggleRow("Auto-Wake & Bring to Front on Cast", prefs.autoWakeOnCast, tag = "setting/autoWakeCast") { v ->
            controller.updatePreferences { it.copy(autoWakeOnCast = v) }
        }
        ToggleRow("OS Media Controls Sync (SMTC / MPRIS)", prefs.osMediaSyncEnabled, tag = "setting/osMediaSync") { v ->
            controller.updatePreferences { it.copy(osMediaSyncEnabled = v) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TargetSelectorRow(
    label: String,
    current: String,
    options: List<String>,
    onSelect: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.labelMedium)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (opt in options) {
                ProviderPill(opt, selected = current == opt) { onSelect(opt) }
            }
        }
    }
}
