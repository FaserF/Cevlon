// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.wellbeing

import java.util.concurrent.TimeUnit

data class DesktopActivitySample(
    val idleSeconds: Long = 0L,
    val isIdle: Boolean = false,
    val isFullscreenOrGame: Boolean = false,
    val isPresentationOrDnd: Boolean = false,
)

/**
 * OS-native idle & fullscreen/game/presentation detector for Windows and Linux.
 * - Windows: Win32 `GetLastInputInfo` + `SHQueryUserNotificationState` via lightweight PowerShell probe.
 * - Linux: `xprintidle` / `loginctl` idle fallback.
 */
class DesktopOsActivityMonitor(
    private val idleThresholdSeconds: Long = 180L,
) {
    private val osName = System.getProperty("os.name").orEmpty().lowercase()
    private val isWindows = osName.contains("win")
    private val isLinux = osName.contains("linux")

    @Volatile
    private var lastSample = DesktopActivitySample()
    @Volatile
    private var lastSampleMs = 0L

    fun sample(nowMs: Long = System.currentTimeMillis()): DesktopActivitySample {
        if (nowMs - lastSampleMs < 15_000L && lastSampleMs > 0L) return lastSample
        val next = when {
            isWindows -> sampleWindows()
            isLinux -> sampleLinux()
            else -> DesktopActivitySample()
        }
        lastSample = next
        lastSampleMs = nowMs
        return next
    }

    private fun sampleWindows(): DesktopActivitySample {
        val script = """
            Add-Type -TypeDefinition @'
            using System;
            using System.Runtime.InteropServices;
            public static class CevlonActivity {
              [StructLayout(LayoutKind.Sequential)] public struct LASTINPUTINFO { public uint cbSize; public uint dwTime; }
              [DllImport("user32.dll")] static extern bool GetLastInputInfo(ref LASTINPUTINFO plii);
              [DllImport("shell32.dll")] static extern int SHQueryUserNotificationState(out int pquns);
              public static string Read() {
                LASTINPUTINFO lii = new LASTINPUTINFO();
                lii.cbSize = (uint)Marshal.SizeOf(lii);
                uint idleSec = 0;
                if (GetLastInputInfo(ref lii)) {
                  idleSec = ((uint)Environment.TickCount - lii.dwTime) / 1000;
                }
                int q = 0;
                try { SHQueryUserNotificationState(out q); } catch {}
                return idleSec + "|" + q;
              }
            }
            '@ -ErrorAction SilentlyContinue
            [CevlonActivity]::Read()
        """.trimIndent()
        val out = runCmd(listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script))
        return parseWindowsProbe(out, idleThresholdSeconds)
    }

    private fun sampleLinux(): DesktopActivitySample {
        val msOut = runCmd(listOf("xprintidle"))
        val idleMs = msOut?.trim()?.toLongOrNull()
        val idleSec = if (idleMs != null && idleMs >= 0L) idleMs / 1000L else 0L
        return DesktopActivitySample(
            idleSeconds = idleSec,
            isIdle = idleSec >= idleThresholdSeconds,
        )
    }

    private fun runCmd(cmd: List<String>): String? = runCatching {
        val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
        if (!proc.waitFor(3, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            return@runCatching null
        }
        proc.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
    }.getOrNull()

    companion object {
        // SHQueryUserNotificationState values: 2=QUNS_BUSY, 3=RUNNING_D3D_FULL_SCREEN, 4=PRESENTATION_MODE
        internal fun parseWindowsProbe(raw: String?, idleThresholdSeconds: Long): DesktopActivitySample {
            if (raw.isNullOrBlank()) return DesktopActivitySample()
            val line = raw.lineSequence().lastOrNull { it.contains("|") } ?: return DesktopActivitySample()
            val parts = line.trim().split("|")
            val idleSec = parts.getOrNull(0)?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val quns = parts.getOrNull(1)?.toIntOrNull() ?: 0
            return DesktopActivitySample(
                idleSeconds = idleSec,
                isIdle = idleSec >= idleThresholdSeconds,
                isFullscreenOrGame = quns == 2 || quns == 3,
                isPresentationOrDnd = quns == 4,
            )
        }
    }
}
