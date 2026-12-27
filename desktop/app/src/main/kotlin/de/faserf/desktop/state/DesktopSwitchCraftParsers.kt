// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.windows.DetectionRule
import de.faserf.desktop.windows.SapPackageCommand
import de.faserf.desktop.windows.WindowsRegistry
import de.faserf.desktop.windows.WsbConfig
import de.faserf.desktop.windows.WsbMappedFolder
import de.faserf.switchcraft.RelayDetectionSpec
import de.faserf.switchcraft.SwitchCraftRelayCodec
import org.json.JSONArray
import org.json.JSONObject

/** Pure JSON decoders for incoming SwitchCraft `switchcraft_relay` requests backed by `switchcraft-core`. */
internal object DesktopSwitchCraftParsers {
    fun parseDetectionRule(obj: JSONObject): DetectionRule? {
        val src = obj.optJSONObject("rule") ?: obj
        return when (val spec = SwitchCraftRelayCodec.parseDetection(src)) {
            is RelayDetectionSpec.File -> DetectionRule.FileDetectionRule(
                path = spec.path,
                exactVersion = spec.exactVersion,
                minVersion = spec.minVersion,
            )
            is RelayDetectionSpec.Registry -> {
                val root = when (spec.hive.uppercase()) {
                    "HKCU", "CURRENT_USER" -> WindowsRegistry.Root.CURRENT_USER
                    "HKCR", "CLASSES_ROOT" -> WindowsRegistry.Root.CLASSES_ROOT
                    else -> WindowsRegistry.Root.LOCAL_MACHINE
                }
                DetectionRule.RegistryDetectionRule(
                    root = root,
                    keyPath = spec.keyPath,
                    valueName = spec.valueName,
                    expectedValue = spec.expectedValue,
                    checkExistsOnly = spec.checkExistsOnly,
                )
            }
            is RelayDetectionSpec.Msi -> DetectionRule.MsiProductCodeRule(spec.productCode)
            is RelayDetectionSpec.PowerShell -> DetectionRule.PowerShellDetectionRule(
                script = spec.script,
                timeoutMillis = spec.timeoutMillis,
            )
            null -> null
        }
    }

    fun parseWsbConfig(obj: JSONObject): WsbConfig {
        val folders = buildList {
            val arr = obj.optJSONArray("mapped_folders") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val f = arr.optJSONObject(i) ?: continue
                add(
                    WsbMappedFolder(
                        hostFolder = f.optString("host_folder"),
                        sandboxFolder = f.optString("sandbox_folder").ifBlank { null },
                        readOnly = f.optBoolean("read_only", true),
                    ),
                )
            }
        }
        return WsbConfig(
            mappedFolders = folders,
            networking = obj.optBoolean("networking", false),
            vGpu = obj.optBoolean("vgpu", true),
            memoryInMb = if (obj.has("memory_in_mb") && !obj.isNull("memory_in_mb")) obj.optInt("memory_in_mb") else null,
            logonCommand = obj.optString("logon_command").ifBlank { null },
        )
    }

    fun parseSapCommand(obj: JSONObject): SapPackageCommand? {
        val kind = obj.optString("command").ifBlank { obj.optString("mode") }.trim().lowercase()
        return when (kind) {
            "single_file", "singlefile", "single_file_installer", "singlefileinstaller", "create" -> {
                val pkgs = obj.optJSONArray("packages")?.let { arr ->
                    (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                }.orEmpty()
                SapPackageCommand.SingleFileInstaller(
                    sourceServerDir = obj.optString("source_server_dir"),
                    outputPath = obj.optString("output_path"),
                    packages = pkgs,
                    silent = obj.optBoolean("silent", false),
                )
            }
            "merge", "merge_updates", "mergeupdates" -> SapPackageCommand.MergeUpdates(
                sourceUpdateDir = obj.optString("source_update_dir"),
                targetServerDir = obj.optString("target_server_dir"),
            )
            "list", "list_packages", "listpackages" -> SapPackageCommand.ListPackages(obj.optString("server_dir"))
            else -> null
        }
    }
}
