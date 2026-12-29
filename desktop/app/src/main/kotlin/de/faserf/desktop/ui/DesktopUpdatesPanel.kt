// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.state.DesktopAppController
import de.faserf.pluginhub.PluginHubCallbacks
import de.faserf.pluginhub.UnifiedPluginAndUpdateHub
import kotlinx.coroutines.launch

/**
 * Unified Desktop **Plugins & Updates** Hub delegating Updates (Self-OTA hero +
 * Fleet/Plugins/WinGet/HA/Jellyfin), Installed, and Marketplace tabs to the pure-Compose
 * [UnifiedPluginAndUpdateHub] from `FaserF/repo-template/shared/plugin-hub-ui`.
 */
@Composable
internal fun DesktopUpdatesPanel(
    controller: DesktopAppController,
    showHeader: Boolean = false,
) {
    val appState by controller.state.collectAsState()
    val pluginState by controller.pluginHost.state.collectAsState()
    val upd by controller.updateManager.state.collectAsState()
    val engine = controller.unifiedUpdateEngine
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var showLegacyTools by remember { mutableStateOf(false) }

    val hubState = engine.buildUiState(
        upd = upd,
        prefs = appState.preferences,
        store = pluginState,
    )

    val callbacks = remember(controller, engine, scope, clipboard) {
        PluginHubCallbacks(
            onTabSelected = { tab -> engine.selectTab(tab) },
            onCheckUpdates = { scope.launch { engine.checkAll() } },
            onUpdateItem = { row -> scope.launch { engine.installItem(row) } },
            onUpdateAll = { rows -> scope.launch { rows.forEach { engine.installItem(it) } } },
            onSkipItem = { row -> scope.launch { engine.skipItem(row) } },
            onClearSkipItem = { row -> scope.launch { engine.clearSkipItem(row) } },
            onRefreshItem = { row -> scope.launch { engine.refreshItem(row) } },
            onLoadReleaseNotes = { row -> engine.loadReleaseNotes(row) },
            onOpenSelfOtaSettings = { DesktopSettingsNavigationState.openPillar(DesktopSettingsGroupId.ADVANCED) },
            onInstallSelfOta = { controller.updateManager.downloadAndInstall(installAfterDownload = true) },
            onCancelSelfOta = { controller.updateManager.cancelActiveOperation() },
            onSkipSelfOta = { controller.updateManager.skipAvailableVersion() },
            onSnoozeSelfOta = { controller.updateManager.snoozeFor24Hours() },
            onCopySha256 = { sha -> clipboard.setText(AnnotatedString(sha)) },
            onTogglePlugin = { entry, enabled ->
                controller.pluginHost.setPluginEnabled(entry.slug, enabled, controller::updatePreferences)
            },
            onInstallPlugin = { entry ->
                controller.pluginHost.reinstallPlugin(entry.slug)
            },
            onUninstallPlugin = { entry ->
                if (entry.builtin) controller.pluginHost.softUninstallPlugin(entry.slug)
                else controller.pluginHost.uninstallPlugin(entry.slug)
            },
            onReinstallPlugin = { entry -> controller.pluginHost.reinstallPlugin(entry.slug) },
            onOpenPluginSettings = { entry ->
                val targetGroup = when (entry.settingsSectionId?.lowercase()) {
                    "general" -> DesktopSettingsGroupId.GENERAL
                    "appearance" -> DesktopSettingsGroupId.APPEARANCE
                    "advanced" -> DesktopSettingsGroupId.ADVANCED
                    else -> DesktopSettingsGroupId.CONNECTIONS
                }
                controller.pluginHost.selectPlugin(entry.slug)
                DesktopSettingsNavigationState.openPillar(targetGroup)
            },
            onAddCustomRepo = { rawUrl ->
                scope.launch { controller.pluginHost.fetchRemoteRepo(rawUrl) }
            },
            onOpenAiStudio = {
                controller.pluginHost.selectTab("studio")
                showLegacyTools = true
            },
            onOpenAudioExtensions = {
                controller.pluginHost.selectTab("audio")
                showLegacyTools = true
            },
            onSyncNow = { scope.launch { engine.syncPlugins() } },
            onSearchChanged = { q -> engine.setSearchQuery(q) },
            onCategoryChanged = { c -> engine.setCategory(c) },
            onOpenUrl = { url -> openSettingsUri(url) },
        )
    }

    Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(onClick = { showLegacyTools = true }) {
                Text(tr("desk_ui_legacy_store_tools"))
            }
            OutlinedButton(
                onClick = { scope.launch { engine.checkAll() } },
                modifier = Modifier.testTag("action/update.check"),
            ) {
                Text(tr("desk_ui_check_updates"))
            }
        }
        UnifiedPluginAndUpdateHub(
            state = hubState,
            callbacks = callbacks,
            isTv = false,
            showHeader = showHeader,
            modifier = Modifier.fillMaxWidth().height(640.dp),
        )
    }

    if (showLegacyTools) {
        AlertDialog(
            onDismissRequest = { showLegacyTools = false },
            title = { Text(tr("desk_plugin_store_title")) },
            text = {
                Column(modifier = Modifier.fillMaxWidth()) {
                    PluginStoreView(controller = controller)
                }
            },
            confirmButton = {
                TextButton(onClick = { showLegacyTools = false }) { Text(tr("desk_ui_close")) }
            },
        )
    }
}
