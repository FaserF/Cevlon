// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import de.faserf.desktop.windows.LauncherWindowsSupport
import org.json.JSONArray
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/**
 * OS- and architecture-aware asset selection and installer invocation helper for
 * [DesktopUpdateManager], supporting Windows `.exe` and Linux `.deb`/`.AppImage`.
 */
object DesktopPlatformUpdateHelper {
    enum class HostOs { WINDOWS, LINUX, OTHER }

    fun detectOs(osName: String = System.getProperty("os.name").orEmpty()): HostOs {
        val lower = osName.lowercase()
        return when {
            lower.contains("win") -> HostOs.WINDOWS
            lower.contains("linux") -> HostOs.LINUX
            else -> HostOs.OTHER
        }
    }

    fun normalizeArch(osArch: String = System.getProperty("os.arch").orEmpty()): String {
        val lower = osArch.lowercase()
        return when {
            lower.contains("aarch64") || lower.contains("arm64") -> "arm64"
            else -> "amd64"
        }
    }

    /** Picks the best matching release asset for the given OS/arch (`.exe` on Win, `.deb` then `.AppImage` on Linux). */
    fun selectAsset(
        assets: JSONArray,
        os: HostOs = detectOs(),
        arch: String = normalizeArch(),
    ): JSONObject? {
        var fallback: JSONObject? = null
        val archTokens = if (arch == "arm64") listOf("arm64", "aarch64") else listOf("amd64", "x64", "x86_64")
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name").lowercase()
            when (os) {
                HostOs.WINDOWS -> {
                    if (name == LauncherWindowsSupport.INSTALLER_NAME.lowercase()) return a
                    if (fallback == null && name.endsWith(".exe") && name.contains("windows")) fallback = a
                }
                HostOs.LINUX -> {
                    val archMatches = archTokens.any { name.contains(it) }
                    if (name.endsWith(".deb") && archMatches) return a
                    if (fallback == null && name.endsWith(".appimage") && archMatches) fallback = a
                }
                HostOs.OTHER -> Unit
            }
        }
        return fallback
    }

    /** Builds the platform-appropriate installer command for `.exe`, `.deb`, or `.AppImage`. */
    fun buildInstallCommand(
        file: Path,
        silent: Boolean,
        hasPasswordlessSudo: () -> Boolean = ::probePasswordlessSudo,
        currentAppImagePath: Path? = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() }?.let(Path::of),
    ): Pair<Path, List<String>> {
        val name = file.fileName.toString().lowercase()
        return when {
            name.endsWith(".deb") -> {
                val cmd = if (hasPasswordlessSudo()) {
                    Path.of("sudo") to listOf("-n", "dpkg", "-i", file.toAbsolutePath().toString())
                } else {
                    Path.of("pkexec") to listOf("dpkg", "-i", file.toAbsolutePath().toString())
                }
                cmd
            }
            name.endsWith(".appimage") -> {
                runCatching { file.toFile().setExecutable(true, false) }
                if (currentAppImagePath != null) {
                    Files.move(file, currentAppImagePath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                    currentAppImagePath to emptyList()
                } else {
                    file to emptyList()
                }
            }
            else -> file to if (silent) DesktopUpdateLogic.SILENT_INSTALLER_ARGS else WindowsUpdater.INSTALLER_ARGUMENTS
        }
    }

    private fun probePasswordlessSudo(): Boolean = runCatching {
        ProcessBuilder("sudo", "-n", "true").start().waitFor() == 0
    }.getOrDefault(false)
}
