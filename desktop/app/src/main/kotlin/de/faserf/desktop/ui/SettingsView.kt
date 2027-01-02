// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import de.faserf.cinemaproto.settings.ShaderPreset
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.i18n.DesktopI18n
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfHeroBanner
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.shell.faserfPointerHand
import de.faserf.updater.ui.shared.UpdatePillBadge
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopHotkeyConfig
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.updates.AppcastItem
import de.faserf.desktop.updates.WindowsUpdater
import kotlinx.coroutines.launch
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/**
 * Unified Desktop Settings organized by the v12.3 4 groups (+ optional OS Settings):
 * General, Appearance, Connections, Advanced, and Windows Settings (`ms-settings:`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsView(
    state: DesktopUiState,
    controller: DesktopAppController,
    onOpenSetupWizard: () -> Unit = {},
    remoteAgentState: RemoteAgentPanelState = RemoteAgentPanelState(),
    remoteAgentCallbacks: RemoteAgentPanelCallbacks = RemoteAgentPanelCallbacks(),
) {
    val cinema = state.preferences.cinema
    val pairedPeers by controller.cast.pairedPeers.collectAsState()
    val secretsVersion by controller.secretsVersion.collectAsState()
    val i18nBundle = LocalDesktopI18n.current
    val scope = rememberCoroutineScope()
    var localDeviceId by remember {
        mutableStateOf(de.faserf.desktop.state.DesktopHostnameCache.currentOrDefault("windows-desktop"))
    }
    LaunchedEffect(Unit) {
        localDeviceId = de.faserf.desktop.state.DesktopHostnameCache.resolveAsync("windows-desktop")
    }
    val localRemoteProvider = remember(localDeviceId, controller) {
        de.faserf.desktop.state.DesktopRemoteSettingsProvider(
            deviceId = localDeviceId,
            deviceName = localDeviceId,
            preferencesProvider = { controller.state.value.preferences },
            onUpdatePreferences = { block -> controller.updatePreferences(block) },
        )
    }
    val desktopHaWs = controller.haSyncClient
    val remoteSession = remember(localDeviceId, desktopHaWs, scope) {
        de.faserf.remotesettings.RemoteSettingsSessionManager(
            localDeviceId = localDeviceId,
            localDeviceName = localDeviceId,
            localPlatform = de.faserf.remotesettings.RemoteDevicePlatform.WINDOWS_DESKTOP,
            transport = de.faserf.remotesettings.HybridRemoteSettingsTransport(haTransport = desktopHaWs),
            scope = scope,
        )
    }
    val remoteState by remoteSession.state.collectAsState()
    androidx.compose.runtime.DisposableEffect(remoteSession, desktopHaWs, state.preferences.haUrl, secretsVersion) {
        val haTok = controller.getSecret("ha_access_token")
        val haSec = controller.getSecret("ha_device_secret").ifBlank { haTok }
        if (!desktopHaWs.isConnected && state.preferences.haUrl.isNotBlank() && haTok.isNotBlank()) {
            desktopHaWs.connect(state.preferences.haUrl, haTok, localDeviceId, haSec)
        }
        remoteSession.start()
        onDispose {
            remoteSession.stop()
        }
    }
    var activePillar by remember { mutableStateOf(DesktopSettingsGroupId.GENERAL) }
    val pendingNavRequest by DesktopSettingsNavigationState.pending.collectAsState()
    LaunchedEffect(pendingNavRequest?.seq) {
        val req = pendingNavRequest ?: return@LaunchedEffect
        activePillar = req.pillar
        req.hubTab?.let { controller.unifiedUpdateEngine.selectTab(it) }
        DesktopSettingsNavigationState.consume()
    }
    val updState by controller.updateManager.state.collectAsState()
    val pluginStoreState by controller.pluginHost.state.collectAsState()
    val pendingUpdateBadge = remember(updState, state.preferences, pluginStoreState) {
        controller.unifiedUpdateEngine.buildUiState(updState, state.preferences, pluginStoreState).pendingUpdateCount
    }
    var mediaHubUrl by remember(state.preferences.mediaHubBaseUrl) { mutableStateOf(state.preferences.mediaHubBaseUrl) }
    var accountUrl by remember(state.preferences.launcherAccountBaseUrl) { mutableStateOf(state.preferences.launcherAccountBaseUrl) }
    var accountToken by remember { mutableStateOf(controller.getSecret("launcher_bearer_token")) }
    var mqttHost by remember(state.preferences.mqttHost) { mutableStateOf(state.preferences.mqttHost) }
    var mqttPort by remember(state.preferences.mqttPort) { mutableStateOf(state.preferences.mqttPort.toString()) }
    var mqttUser by remember(state.preferences.mqttUsername) { mutableStateOf(state.preferences.mqttUsername) }
    var mqttPass by remember { mutableStateOf(controller.getSecret("mqtt_password")) }
    LaunchedEffect(secretsVersion) {
        if (accountToken.isBlank()) accountToken = controller.getSecret("launcher_bearer_token")
        if (mqttPass.isBlank()) mqttPass = controller.getSecret("mqtt_password")
    }
    var seerrUrl by remember(state.preferences.seerrBaseUrl) { mutableStateOf(state.preferences.seerrBaseUrl) }
    var mpvConf by remember(cinema.mpvCustomConfig) { mutableStateOf(cinema.mpvCustomConfig) }
    var capturingAction by remember { mutableStateOf<String?>(null) }
    var backupStatus by remember { mutableStateOf("") }
    var updateFeedUrl by remember(state.preferences.updateFeedUrl) { mutableStateOf(state.preferences.updateFeedUrl) }
    var updateStatus by remember { mutableStateOf("") }
    var availableUpdate by remember { mutableStateOf<AppcastItem?>(null) }
    var updateProgress by remember { mutableStateOf<Float?>(null) }

    FaserfScrollableColumn(
        modifier = Modifier
            .fillMaxSize()
            .widthIn(max = 1200.dp)
            .testTag("route/settings")
            .onPreviewKeyEvent { event ->
                val target = capturingAction ?: return@onPreviewKeyEvent false
                val combo = formatKeyCombo(event) ?: return@onPreviewKeyEvent false
                if (combo == "ESCAPE") {
                    capturingAction = null
                } else {
                    controller.updatePreferences { it.copy(hotkeys = it.hotkeys.withBinding(target, combo)) }
                    capturingAction = null
                }
                true
            },
        contentPadding = PaddingValues(24.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        FaserfHeroBanner(
            title = tr("desk_settings_title"),
            subtitle = tr("desk_settings_subtitle"),
            badge = "WINDOWS 11 · DCOMP",
            leadingIcon = Icons.Default.Settings,
        )

        if (remoteState.devices.size > 1) {
            de.faserf.desktop.shell.DesktopDeviceSwitcherBar(
                devices = remoteState.devices,
                selectedDeviceId = remoteState.selectedDeviceId,
                syncStatusLabel = remoteState.syncStatusLabel,
                onSelectDevice = { remoteSession.selectDevice(it) },
            )
        }

        if (remoteState.isViewingRemote) {
            val remoteSchema = remoteState.activeRemoteSchema
            if (remoteState.loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(tr("desk_ui_loading_remote_settings"), color = DesktopColors.TextMuted)
            } else if (remoteSchema != null) {
                de.faserf.desktop.shell.DesktopRemoteSettingsRenderer(
                    schema = remoteSchema,
                    onMutate = { req -> remoteSession.requestMutation(req) },
                )
            } else if (!remoteState.lastError.isNullOrBlank()) {
                Text(remoteState.lastError.orEmpty(), color = MaterialTheme.colorScheme.error)
            }
            remoteState.pendingConfirmation?.let { pending ->
                de.faserf.desktop.shell.DesktopRemoteConfirmationDialog(
                    pending = pending,
                    onConfirm = { remoteSession.confirmPendingMutation() },
                    onDismiss = { remoteSession.dismissPendingConfirmation() },
                )
            }
            return@FaserfScrollableColumn
        }

        // 5-pillar Settings: General · Appearance · Connections · Plugins & Updates · Advanced (+ OS Settings shortcut).
        FlowRow(
            modifier = Modifier.fillMaxWidth().testTag("settings/pillars"),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            for (pillar in DesktopSettingsGroupId.renderedOrder) {
                val selected = activePillar == pillar
                val badge = if (pillar == DesktopSettingsGroupId.PLUGINS_UPDATES && pendingUpdateBadge > 0) {
                    pendingUpdateBadge
                } else {
                    0
                }
                val content: @Composable () -> Unit = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(pillar.label)
                        if (badge > 0) {
                            UpdatePillBadge(
                                text = if (badge > 99) "99+" else "$badge",
                                containerColor = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.error,
                                contentColor = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onError,
                                modifier = Modifier.testTag("badge/plugins_updates"),
                            )
                        }
                    }
                }
                if (selected) {
                    Button(
                        modifier = Modifier.testTag("pillar/${pillar.wireId}"),
                        onClick = { activePillar = pillar },
                    ) { content() }
                } else {
                    OutlinedButton(
                        modifier = Modifier.testTag("pillar/${pillar.wireId}"),
                        onClick = { activePillar = pillar },
                    ) { content() }
                }
            }
        }

        when (activePillar) {
            DesktopSettingsGroupId.OS_SETTINGS -> {
                WindowsSettingsDeepLinksCard()
                WindowsPermissionsPanel(preferences = state.preferences, controller = controller)
            }

            DesktopSettingsGroupId.GENERAL -> {
                DesktopWellbeingSettingsPanel(controller = controller)
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(tr("desk_ui_config_preset"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                            OutlinedButton(
                                modifier = Modifier.testTag("action/open_setup_wizard"),
                                onClick = onOpenSetupWizard,
                            ) { Text(tr("desk_ui_open_setup_wizard"), maxLines = 1, softWrap = false) }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((presetId, label) in listOf(
                                "minimal_standalone" to "Minimal Standalone",
                                "default" to "Default",
                                "faserf_default" to "FaserF Default",
                            )) {
                                ProviderPill(label, selected = state.preferences.activePreset.equals(presetId, true)) {
                                    controller.updatePreferences {
                                        it.copy(
                                            activePreset = presetId,
                                            omnideskEnabled = presetId == "faserf_default",
                                        )
                                    }
                                }
                            }
                        }
                        ToggleRow(
                            "Hide unavailable sidebar items",
                            state.preferences.hideUnavailableFeatures,
                            tag = "setting/hideUnavailableFeatures",
                        ) { v -> controller.updatePreferences { it.copy(hideUnavailableFeatures = v) } }
                        ToggleRow(
                            "Enable OmniDesk hardware sidecar",
                            state.preferences.omnideskEnabled,
                            tag = "setting/omnideskEnabled",
                        ) { v -> controller.updatePreferences { it.copy(omnideskEnabled = v) } }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("desk_language_title"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for ((mode, labelKey) in listOf(
                                DesktopI18n.MODE_SYSTEM to "desk_language_system",
                                DesktopI18n.MODE_EN to "desk_language_en",
                                DesktopI18n.MODE_DE to "desk_language_de",
                            )) {
                                ProviderPill(tr(labelKey), selected = DesktopI18n.normalizeMode(state.preferences.language) == mode) {
                                    controller.updatePreferences { it.copy(language = mode) }
                                }
                            }
                        }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(tr("desk_hotkeys_presets"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        val hk = state.preferences.hotkeys
                        val currentBindings = mapOf(
                            "playPause" to hk.playPause, "toggleFullscreen" to hk.toggleFullscreen,
                            "seekBackward" to hk.seekBackward, "seekForward" to hk.seekForward,
                            "volumeUp" to hk.volumeUp, "volumeDown" to hk.volumeDown,
                            "toggleMute" to hk.toggleMute, "back" to hk.back,
                            "openSearch" to hk.openSearch, "openSettings" to hk.openSettings,
                            "toggleTvMode" to hk.toggleTvMode, "toggleCast" to hk.toggleCast,
                        )
                        for ((actionId, label) in DesktopHotkeyConfig.ACTION_IDS) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(label, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                OutlinedButton(onClick = { capturingAction = if (capturingAction == actionId) null else actionId }) {
                                    Text(if (capturingAction == actionId) tr("desk_hotkey_press") else currentBindings[actionId].orEmpty(), maxLines = 1, softWrap = false)
                                }
                            }
                        }
                        OutlinedButton(onClick = { controller.updatePreferences { it.copy(hotkeys = DesktopHotkeyConfig()) } }) { Text(tr("desk_reset_hotkeys")) }
                    }
                }

                DesktopPluginSettingsSection(group = DesktopSettingsGroupId.GENERAL, controller = controller)
            }

            DesktopSettingsGroupId.APPEARANCE -> {
                de.faserf.desktop.style.DesktopWallpaperStylePanel()
                DesktopBigPictureSettingsCard(prefs = state.preferences, controller = controller)

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("desk_display_engine_audio"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        ToggleRow(tr("desk_toggle_tv_mode"), state.preferences.forceTvMode, tag = "setting/forceTvMode") { controller.toggleForceTvMode() }
                        ToggleRow(tr("desk_toggle_afr"), cinema.autoFrameRate, tag = "setting/cinema.autoFrameRate") { v -> controller.updateCinemaSettings { it.copy(autoFrameRate = v) } }
                        ToggleRow(tr("desk_toggle_res"), cinema.matchDisplayResolution, tag = "setting/cinema.matchDisplayResolution") { v -> controller.updateCinemaSettings { it.copy(matchDisplayResolution = v) } }
                        ToggleRow(tr("desk_toggle_dv"), cinema.dolbyVisionEnabled, tag = "setting/cinema.dolbyVisionEnabled") { v -> controller.updateCinemaSettings { it.copy(dolbyVisionEnabled = v) } }
                        ToggleRow(tr("desk_toggle_tonemap"), cinema.hdrToSdrToneMapping, tag = "setting/cinema.hdrToSdrToneMapping") { v -> controller.updateCinemaSettings { it.copy(hdrToSdrToneMapping = v) } }
                        ToggleRow(tr("desk_toggle_passthrough"), cinema.audioPassthroughEnabled, tag = "setting/cinema.audioPassthroughEnabled") { v -> controller.updateCinemaSettings { it.copy(audioPassthroughEnabled = v) } }
                        ToggleRow(tr("desk_toggle_downmix"), cinema.downmixNormalize, tag = "setting/cinema.downmixNormalize") { v -> controller.updateCinemaSettings { it.copy(downmixNormalize = v) } }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (preset in ShaderPreset.entries) {
                                ProviderPill(preset.label, selected = cinema.shaderPreset == preset) {
                                    controller.updateCinemaSettings { it.copy(shaderPreset = preset) }
                                }
                            }
                        }
                    }
                }

                DesktopPluginSettingsSection(group = DesktopSettingsGroupId.APPEARANCE, controller = controller)
            }

            DesktopSettingsGroupId.CONNECTIONS -> {
                RemoteAgentSettingsPanel(
                    state = remoteAgentState,
                    callbacks = remoteAgentCallbacks,
                )

                InAppModulesSummaryCard()

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("desk_media_hub_music"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        OutlinedTextField(value = mediaHubUrl, onValueChange = { mediaHubUrl = it }, label = { Text(tr("desk_media_hub_url")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = seerrUrl, onValueChange = { seerrUrl = it }, label = { Text(tr("desk_seerr_url")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = accountUrl, onValueChange = { accountUrl = it }, label = { Text(tr("desk_account_sync_url")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = accountToken, onValueChange = { accountToken = it }, label = { Text(tr("desk_account_bearer_token")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                        Button(onClick = {
                            controller.updatePreferences {
                                it.copy(
                                    mediaHubBaseUrl = mediaHubUrl.trim(),
                                    seerrBaseUrl = seerrUrl.trim(),
                                    launcherAccountBaseUrl = accountUrl.trim(),
                                )
                            }
                            controller.saveSecret("launcher_bearer_token", accountToken)
                            scope.launch { controller.reconnectRelay() }
                        }) { Text(tr("desk_save_url")) }
                    }
                }

                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("${tr("desk_paired_cast")} (${pairedPeers.size})", fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        if (pairedPeers.isEmpty()) {
                            Text(tr("desk_no_paired"), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        } else {
                            for (peer in pairedPeers) {
                                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(peer.peerName, color = DesktopColors.TextPrimary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    OutlinedButton(onClick = { controller.cast.unpair(peer.peerId) }) { Text(tr("desk_unpair"), maxLines = 1, softWrap = false) }
                                }
                            }
                        }
                    }
                }

                DesktopPluginSettingsSection(group = DesktopSettingsGroupId.CONNECTIONS, controller = controller)
            }

            DesktopSettingsGroupId.PLUGINS_UPDATES -> {
                DesktopUpdatesPanel(controller = controller, showHeader = false)
            }

            DesktopSettingsGroupId.ADVANCED -> {
                GlassCard(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(tr("desk_ui_advanced_conn_player"), fontWeight = FontWeight.SemiBold, color = DesktopColors.TextPrimary)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(value = mqttHost, onValueChange = { mqttHost = it }, label = { Text(tr("desk_mqtt_host")) }, singleLine = true, modifier = Modifier.weight(0.5f))
                            OutlinedTextField(value = mqttPort, onValueChange = { mqttPort = it }, label = { Text(tr("desk_mqtt_port")) }, singleLine = true, modifier = Modifier.weight(0.2f))
                            OutlinedTextField(value = mqttUser, onValueChange = { mqttUser = it }, label = { Text(tr("desk_username")) }, singleLine = true, modifier = Modifier.weight(0.3f))
                        }
                        OutlinedTextField(value = mqttPass, onValueChange = { mqttPass = it }, label = { Text(tr("desk_mqtt_password")) }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
                        OutlinedTextField(value = mpvConf, onValueChange = { mpvConf = it }, label = { Text(tr("desk_custom_mpv_conf")) }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                        Button(onClick = {
                            controller.updatePreferences {
                                it.copy(
                                    mqttHost = mqttHost.trim(),
                                    mqttPort = mqttPort.toIntOrNull()?.coerceIn(1, 65535) ?: 1883,
                                    mqttUsername = mqttUser.trim(),
                                )
                            }
                            controller.saveSecret("mqtt_password", mqttPass)
                            controller.updateCinemaSettings { it.copy(mpvCustomConfig = mpvConf) }
                            scope.launch { controller.reconnectRelay() }
                        }) { Text(tr("desk_save_url")) }
                    }
                }
                DesktopBackupRestoreCard(state = state, controller = controller)
                DesktopPluginSettingsSection(group = DesktopSettingsGroupId.ADVANCED, controller = controller)
                AboutPillarCard()
            }
        }
    }
}

@Composable
internal fun ToggleRow(label: String, checked: Boolean, tag: String? = null, onCheckedChange: (Boolean) -> Unit) {
    val rowMod = if (tag != null) Modifier.fillMaxWidth().testTag(tag) else Modifier.fillMaxWidth()
    Row(modifier = rowMod, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = DesktopColors.TextPrimary)
        Switch(checked = checked, onCheckedChange = onCheckedChange, modifier = Modifier.faserfPointerHand())
    }
}

private fun exportSettingsWithDialog(json: String): String = runCatching {
    val dialog = FileDialog(null as Frame?, "Export Settings JSON", FileDialog.SAVE).apply {
        file = "smarthome-launcher-settings.json"
        isVisible = true
    }
    val dir = dialog.directory ?: return "Export cancelled."
    val name = dialog.file ?: return "Export cancelled."
    val target = File(dir, name)
    target.writeText(json, Charsets.UTF_8)
    "Exported ${target.absolutePath}"
}.getOrElse { err -> "Export failed: ${err.message}" }

private fun importSettingsWithDialog(): DesktopPreferences? = runCatching {
    val dialog = FileDialog(null as Frame?, "Import Settings JSON", FileDialog.LOAD).apply {
        isVisible = true
    }
    val dir = dialog.directory ?: return null
    val name = dialog.file ?: return null
    val text = File(dir, name).readText(Charsets.UTF_8)
    DesktopPreferences.importJson(text)
}.getOrNull()
