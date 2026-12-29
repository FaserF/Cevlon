// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.DesktopCache
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfContextMenuArea
import de.faserf.desktop.shell.FaserfDesktopPalette
import de.faserf.desktop.shell.FaserfDesktopTheme
import de.faserf.desktop.shell.FaserfScrollableColumn
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopSwitchCraftController
import de.faserf.desktop.state.SwitchCraftUiState
import de.faserf.desktop.windows.AuthenticodeSignRequest
import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsRegistry
import de.faserf.desktop.windows.WsbConfig
import de.faserf.desktop.windows.WsbMappedFolder
import de.faserf.tokens.FaserfEcoAccents
import java.awt.Desktop
import java.net.URI
import javax.swing.JFileChooser

/**
 * Compact native Companion & Local Packaging panel for SwitchCraft Desktop.
 * Styled with [FaserfEcoAccents.Switchcraft] coral chrome and links to Cloud Studio (`?subapp=switchcraft`).
 */
@Composable
fun SwitchCraftView(controller: DesktopAppController) {
    val sc = controller.switchCraft
    val ui by sc.state.collectAsState()
    val scope = rememberCoroutineScope()
    var activeTab by remember { mutableStateOf("inspect") }
    val studioUrl = sc.openCloudStudioUrl()

    val tabs = listOf(
        "inspect" to tr("desk_sc_tab_inspect"),
        "detection" to tr("desk_sc_tab_detection"),
        "winget" to tr("desk_sc_tab_winget"),
        "sandbox" to tr("desk_sc_tab_sandbox"),
        "sign" to tr("desk_sc_tab_sign"),
        "sap" to tr("desk_sc_tab_sap"),
    )

    FaserfDesktopTheme(palette = FaserfDesktopPalette.MidnightDark.withEcoAccent(FaserfEcoAccents.Switchcraft)) {
        FaserfScrollableColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp), modifier = Modifier.weight(1f)) {
                    Text(tr("desk_sc_title"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.onBackground)
                    Text(tr("desk_sc_subtitle"), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    val statusText = when {
                        ui.agentRegistered -> "${tr("desk_sc_agent_online")} (${ui.agentTasksHandled})"
                        ui.agentRunning -> tr("desk_sc_agent_connecting")
                        else -> tr("desk_sc_agent_offline")
                    }
                    Surface(
                        color = if (ui.agentRegistered) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                        shape = MaterialTheme.shapes.small,
                    ) {
                        Text(statusText, modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp), style = MaterialTheme.typography.labelSmall)
                    }
                    OutlinedButton(onClick = { if (ui.agentRunning) sc.stopAgentLoop() else sc.startAgentLoop(scope) }) {
                        Text(if (ui.agentRunning) tr("desk_sc_agent_stop") else tr("desk_sc_agent_start"))
                    }
                    Button(
                        enabled = studioUrl != null,
                        onClick = {
                            studioUrl?.let { url ->
                                runCatching { Desktop.getDesktop().browse(URI(url)) }
                            }
                        },
                    ) { Text(tr("desk_sc_open_studio")) }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for ((id, label) in tabs) {
                    ProviderPill(label = label, selected = activeTab == id, onClick = { activeTab = id })
                }
            }

            GlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    when (activeTab) {
                        "inspect" -> ScInspectTab(sc, ui)
                        "detection" -> ScDetectionTab(sc)
                        "winget" -> ScWingetTab(sc)
                        "sandbox" -> ScSandboxTab(sc, ui)
                        "sign" -> ScSignTab(sc)
                        "sap" -> ScSapTab(sc)
                    }
                }
            }

            ui.lastError?.let { err ->
                Text(err, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            if (ui.lastOutput.isNotBlank()) {
                FaserfContextMenuArea(
                    items = { desktopContextMenuItems(copyLabel = "Copy Output", copyText = ui.lastOutput) },
                ) {
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(tr("desk_sc_output"), color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                            Text(
                                ui.lastOutput.take(6000),
                                color = MaterialTheme.colorScheme.onSurface,
                                style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ScInspectTab(sc: DesktopSwitchCraftController, ui: SwitchCraftUiState) {
    var installerPath by remember { mutableStateOf(ui.incomingInstallerPath) }
    LaunchedEffect(ui.incomingInstallerPath) {
        if (ui.incomingInstallerPath.isNotBlank()) installerPath = ui.incomingInstallerPath
    }
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        OutlinedTextField(
            value = installerPath,
            onValueChange = { installerPath = it },
            label = { Text(tr("desk_sc_exe_path")) },
            singleLine = true,
            modifier = Modifier.weight(1f),
        )
        OutlinedButton(onClick = { pickInstallerFile()?.let { installerPath = it; sc.setIncomingInstallerPath(it) } }) {
            Text(tr("desk_sc_browse"))
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(enabled = installerPath.isNotBlank(), onClick = { sc.setIncomingInstallerPath(installerPath) }) {
            Text(tr("desk_sc_inspect_btn"))
        }
        OutlinedButton(enabled = installerPath.isNotBlank(), onClick = { sc.discoverHelpSwitches(installerPath) }) {
            Text(tr("desk_sc_probe_flags"))
        }
        Spacer(modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { sc.factoryResetLocalCache(DesktopCache.dataDirectory().resolve("switchcraft")) }) {
            Text(tr("desk_sc_clear_cache"))
        }
    }
    if (ui.localBinaryHeaderSummary.isNotBlank()) {
        Text(
            ui.localBinaryHeaderSummary,
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = MaterialTheme.colorScheme.onSurface,
        )
    }
}

@Composable
private fun ScDetectionTab(sc: DesktopSwitchCraftController) {
    var ruleType by remember { mutableStateOf("file") }
    var targetPath by remember { mutableStateOf("") }
    var regValueName by remember { mutableStateOf("") }
    var expectedVal by remember { mutableStateOf("") }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf("file" to "File", "registry" to "Registry", "msi" to "MSI GUID", "ps1" to "PowerShell").forEach { (id, lbl) ->
            ProviderPill(label = lbl, selected = ruleType == id, onClick = { ruleType = id })
        }
    }
    OutlinedTextField(
        value = targetPath,
        onValueChange = { targetPath = it },
        label = { Text(if (ruleType == "ps1") tr("desk_sc_ps_script") else tr("desk_sc_target_path")) },
        singleLine = ruleType != "ps1",
        minLines = if (ruleType == "ps1") 3 else 1,
        modifier = Modifier.fillMaxWidth(),
    )
    if (ruleType == "registry") {
        OutlinedTextField(value = regValueName, onValueChange = { regValueName = it }, label = { Text(tr("desk_sc_value_name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    if (ruleType == "file" || ruleType == "registry") {
        OutlinedTextField(value = expectedVal, onValueChange = { expectedVal = it }, label = { Text(tr("desk_sc_expected")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    }
    Button(onClick = {
        val rule = when (ruleType) {
            "registry" -> DetectionRule.RegistryDetectionRule(WindowsRegistry.Root.LOCAL_MACHINE, targetPath, regValueName, expectedVal.ifBlank { null })
            "msi" -> DetectionRule.MsiProductCodeRule(targetPath)
            "ps1" -> DetectionRule.PowerShellDetectionRule(script = targetPath)
            else -> DetectionRule.FileDetectionRule(path = targetPath, minVersion = expectedVal.ifBlank { null })
        }
        sc.evaluateDetectionRule(rule)
    }) { Text(tr("desk_sc_evaluate")) }
}

@Composable
private fun ScWingetTab(sc: DesktopSwitchCraftController) {
    var wingetInput by remember { mutableStateOf("") }
    OutlinedTextField(value = wingetInput, onValueChange = { wingetInput = it }, label = { Text(tr("desk_sc_winget_id")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { sc.wingetInstall(wingetInput) }) { Text(tr("desk_sc_winget_install")) }
        OutlinedButton(onClick = { sc.wingetList(wingetInput.ifBlank { null }) }) { Text(tr("desk_sc_winget_list")) }
        OutlinedButton(onClick = { sc.wingetValidate(wingetInput) }) { Text(tr("desk_sc_winget_validate")) }
    }
}

@Composable
private fun ScSandboxTab(sc: DesktopSwitchCraftController, ui: SwitchCraftUiState) {
    var wsbFolder by remember { mutableStateOf("") }
    var wsbLogon by remember { mutableStateOf("") }
    var wsbNetworking by remember { mutableStateOf(false) }

    OutlinedTextField(value = wsbFolder, onValueChange = { wsbFolder = it }, label = { Text(tr("desk_sc_wsb_host_folder")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = wsbLogon, onValueChange = { wsbLogon = it }, label = { Text(tr("desk_sc_wsb_logon")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(tr("desk_sc_wsb_networking"), color = MaterialTheme.colorScheme.onSurface)
        Switch(checked = wsbNetworking, onCheckedChange = { wsbNetworking = it })
    }
    val buildCfg = {
        WsbConfig(
            mappedFolders = if (wsbFolder.isNotBlank()) listOf(WsbMappedFolder(wsbFolder)) else emptyList(),
            networking = wsbNetworking,
            logonCommand = wsbLogon.ifBlank { null },
        )
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { sc.buildWsbXml(buildCfg()) }) { Text(tr("desk_sc_wsb_preview")) }
        Button(onClick = {
            sc.writeWsbFile(DesktopCache.dataDirectory().resolve("switchcraft").resolve("test.wsb"), buildCfg())
        }) { Text(tr("desk_sc_wsb_write")) }
        OutlinedButton(enabled = ui.lastWsbPath.isNotBlank(), onClick = { sc.launchSandbox(ui.lastWsbPath) }) {
            Text(tr("desk_sc_wsb_launch"))
        }
    }
}

@Composable
private fun ScSignTab(sc: DesktopSwitchCraftController) {
    var exeOrScriptPath by remember { mutableStateOf("") }
    var certThumbprint by remember { mutableStateOf("") }

    OutlinedTextField(value = exeOrScriptPath, onValueChange = { exeOrScriptPath = it }, label = { Text(tr("desk_sc_exe_path")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    OutlinedTextField(value = certThumbprint, onValueChange = { certThumbprint = it }, label = { Text(tr("desk_sc_cert_thumb")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = { sc.signScript(AuthenticodeSignRequest(exeOrScriptPath, certThumbprint = certThumbprint.ifBlank { null })) }) {
            Text(tr("desk_sc_sign_btn"))
        }
        OutlinedButton(onClick = { sc.discoverHelpSwitches(exeOrScriptPath) }) { Text(tr("desk_sc_probe_flags")) }
    }
}

@Composable
private fun ScSapTab(sc: DesktopSwitchCraftController) {
    val sapModes = listOf("SingleFileInstaller", "MergeUpdates", "ListPackages")
    var sapMode by remember { mutableStateOf("SingleFileInstaller") }
    var menuExpanded by remember { mutableStateOf(false) }
    var sapSource by remember { mutableStateOf("") }
    var sapOutput by remember { mutableStateOf("") }
    var sapPackages by remember { mutableStateOf("") }

    Box {
        OutlinedButton(onClick = { menuExpanded = true }) { Text("Mode: $sapMode") }
        DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
            sapModes.forEach { mode -> DropdownMenuItem(text = { Text(mode) }, onClick = { sapMode = mode; menuExpanded = false }) }
        }
    }
    when (sapMode) {
        "MergeUpdates" -> {
            OutlinedTextField(value = sapSource, onValueChange = { sapSource = it }, label = { Text(tr("desk_ui_sc_source_update_dir")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = sapOutput, onValueChange = { sapOutput = it }, label = { Text(tr("desk_ui_sc_target_server_dir")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        "ListPackages" -> OutlinedTextField(value = sapSource, onValueChange = { sapSource = it }, label = { Text(tr("desk_ui_sc_server_dir")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        else -> {
            OutlinedTextField(value = sapSource, onValueChange = { sapSource = it }, label = { Text(tr("desk_sc_sap_source")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = sapOutput, onValueChange = { sapOutput = it }, label = { Text(tr("desk_sc_sap_output")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(value = sapPackages, onValueChange = { sapPackages = it }, label = { Text(tr("desk_sc_sap_packages")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
    }
    val buildCmd: () -> SapPackageCommand = {
        when (sapMode) {
            "MergeUpdates" -> SapPackageCommand.MergeUpdates(sourceUpdateDir = sapSource, targetServerDir = sapOutput)
            "ListPackages" -> SapPackageCommand.ListPackages(serverDir = sapSource)
            else -> SapPackageCommand.SingleFileInstaller(
                sourceServerDir = sapSource,
                outputPath = sapOutput,
                packages = sapPackages.split(",").map { it.trim() }.filter { it.isNotEmpty() },
                silent = true,
            )
        }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(onClick = { runCatching { sc.buildSapArgs(buildCmd()) } }) { Text(tr("desk_sc_sap_preview_args")) }
        Button(onClick = { sc.runNwSapSetupAdmin(buildCmd()) }) { Text(tr("desk_sc_sap_run")) }
    }
}

private fun pickInstallerFile(): String? = runCatching {
    val chooser = JFileChooser()
    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) chooser.selectedFile?.absolutePath else null
}.getOrNull()
