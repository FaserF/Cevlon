// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.pluginhub.PluginHubTab

/** Standalone Desktop App Store (WinGet + Fleet Push); plugins & updates live in Settings. */
@Composable
fun DesktopStoreHubView(controller: DesktopAppController) {
    val store by controller.pluginHost.state.collectAsState()
    val pairedPeers by controller.cast.pairedPeers.collectAsState()
    val appStoreWingetEnabled = store.configs["app-store"]?.options?.get("enable_winget_desktop") as? Boolean ?: true

    Column(modifier = Modifier.fillMaxSize().padding(24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionHeader(tr("desk_store_hub_title"), tr("desk_store_hub_subtitle"))
            OutlinedButton(
                modifier = Modifier.testTag("store/manage_plugins_updates"),
                onClick = {
                    DesktopSettingsNavigationState.openPillar(
                        DesktopSettingsGroupId.PLUGINS_UPDATES,
                        hubTab = PluginHubTab.MARKETPLACE,
                    )
                    controller.navigate(DesktopRoute.SETTINGS)
                },
            ) {
                Text(tr("desk_ui_plugins_and_updates"))
            }
        }
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            DesktopAppStorePanel(
                enableWinget = appStoreWingetEnabled,
                pairedDevices = pairedPeers.map { it.peerId to it.peerName },
                onSendRemoteInstall = { target, payload -> controller.relayClient.sendRemoteInstall(target, payload) },
                onPackageInSwitchCraft = if (controller.pluginHost.isPluginActive("switchcraft")) {
                    { wingetId ->
                        controller.switchCraft.wingetList(wingetId)
                        controller.navigate(DesktopRoute.SWITCHCRAFT)
                    }
                } else null,
                onHandoff = {
                    controller.openHandoff(
                        de.faserf.cast.handoff.UniversalHandoffPayload(
                            kind = de.faserf.cast.handoff.HandoffContentKind.VIRTUAL_APP,
                            title = "App Store",
                            virtualAppId = "store",
                            virtualAppRoute = "store",
                        ),
                    )
                },
            )
        }
    }
}
