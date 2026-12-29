// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopProjectIdentity
import java.io.File

/**
 * Manages Windows machine-wide background service & elevated logon autostart
 * (`<ExeName>Service` + `<ExeName>Autostart` scheduled task) and cleans up legacy
 * per-user `HKCU\Run` entries (`SmartHomeLauncher`, `HermesSuperApp`).
 */
object WindowsAutostart {
    const val RUN_KEY = """Software\Microsoft\Windows\CurrentVersion\Run"""
    val VALUE_NAME: String = DesktopProjectIdentity.exeName
    val SERVICE_NAME: String = "${DesktopProjectIdentity.exeName}Service"
    val TASK_NAME: String = "${DesktopProjectIdentity.exeName}Autostart"
    const val LEGACY_VALUE_NAME = "HermesSuperApp"
    const val LEGACY_SHL_VALUE_NAME = "SmartHomeLauncher"

    fun isWindows(): Boolean = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)

    fun isServiceInstalled(): Boolean {
        if (!isWindows()) return false
        return runCatching {
            val proc = ProcessBuilder("sc.exe", "query", SERVICE_NAME)
                .redirectErrorStream(true)
                .start()
            proc.waitFor() == 0
        }.getOrDefault(false)
    }

    fun isScheduledTaskInstalled(): Boolean {
        if (!isWindows()) return false
        return runCatching {
            val proc = ProcessBuilder("schtasks.exe", "/Query", "/TN", TASK_NAME)
                .redirectErrorStream(true)
                .start()
            proc.waitFor() == 0
        }.getOrDefault(false)
    }

    fun isEnabled(): Boolean {
        if (!isWindows()) return false
        if (isServiceInstalled() || isScheduledTaskInstalled()) return true
        return runCatching {
            WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME) != null ||
                WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, LEGACY_SHL_VALUE_NAME) != null
        }.getOrDefault(false)
    }

    fun currentCommand(): String? {
        if (!isWindows()) return null
        return runCatching {
            WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME)
                ?: WindowsRegistry.string(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, LEGACY_SHL_VALUE_NAME)
        }.getOrNull()
    }

    fun buildAutostartArgs(
        startupMode: String = "desktop",
        startFullscreen: Boolean = false,
        startMinimized: Boolean = true,
    ): String = when (startupMode.trim().lowercase()) {
        "cast_only", "cast-only", "castonly" -> "--cast-only --fullscreen"
        "tv", "big_picture", "tv_big_picture" -> if (startFullscreen) "--tv-os --fullscreen" else "--tv-os"
        else -> when {
            startFullscreen -> "--fullscreen"
            startMinimized -> "--minimized"
            else -> ""
        }
    }

    fun setEnabled(
        enabled: Boolean,
        exePath: String = resolveExecutablePath(),
        launchArgs: String = "--minimized",
    ): Boolean {
        if (!isWindows()) return false
        return runCatching {
            if (enabled) {
                val dataDir = """C:\ProgramData\FaserF\${DesktopProjectIdentity.exeName}"""
                val argsSuffix = launchArgs.trim().takeIf { it.isNotEmpty() }?.let { " $it" }.orEmpty()
                val taskCmd = "\"$exePath\"$argsSuffix --data-dir \"$dataDir\""
                val taskCreated = runCatching {
                    val proc = ProcessBuilder(
                        "schtasks.exe",
                        "/Create",
                        "/F",
                        "/TN",
                        TASK_NAME,
                        "/SC",
                        "ONLOGON",
                        "/RL",
                        "HIGHEST",
                        "/TR",
                        taskCmd,
                    ).redirectErrorStream(true).start()
                    proc.waitFor() == 0
                }.getOrDefault(false)
                val ok = if (taskCreated) {
                    true
                } else {
                    WindowsRegistry.setString(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME, "\"$exePath\"$argsSuffix")
                }
                if (ok) removeLegacyAutostart()
                ok
            } else {
                runCatching {
                    ProcessBuilder("schtasks.exe", "/Delete", "/F", "/TN", TASK_NAME)
                        .redirectErrorStream(true)
                        .start()
                        .waitFor()
                }
                WindowsRegistry.delete(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, VALUE_NAME)
                removeLegacyAutostart()
                true
            }
        }.getOrDefault(false)
    }

    fun removeLegacyAutostart(): Boolean {
        if (!isWindows()) return false
        return runCatching {
            val a = WindowsRegistry.delete(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, LEGACY_VALUE_NAME)
            val b = WindowsRegistry.delete(WindowsRegistry.Root.CURRENT_USER, RUN_KEY, LEGACY_SHL_VALUE_NAME)
            a || b
        }.getOrDefault(false)
    }

    fun removeLegacyHermesAutostart(): Boolean = removeLegacyAutostart()

    fun resolveExecutablePath(): String {
        val exeFile = "${DesktopProjectIdentity.exeName}.exe"
        val currentCmd = ProcessHandle.current().info().command().orElse("")
        if (currentCmd.endsWith(exeFile, ignoreCase = true) && File(currentCmd).isFile) {
            return currentCmd
        }
        val programFiles = System.getenv("ProgramFiles").orEmpty().ifBlank { """C:\Program Files""" }
        val machineCandidate = File(programFiles, "${DesktopProjectIdentity.exeName}\\$exeFile")
        if (machineCandidate.isFile) return machineCandidate.absolutePath
        val localApp = System.getenv("LOCALAPPDATA").orEmpty()
        if (localApp.isNotBlank()) {
            val candidate = File(localApp, "Programs\\${DesktopProjectIdentity.exeName}\\$exeFile")
            if (candidate.isFile) return candidate.absolutePath
        }
        return if (currentCmd.isNotBlank()) currentCmd else exeFile
    }
}
