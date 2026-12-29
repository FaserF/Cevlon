// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.wellbeing

import de.faserf.notify.eyecare.CircadianEyeCareEngine
import de.faserf.notify.eyecare.CircadianTargetState
import de.faserf.notify.eyecare.EyeCareConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.awt.Desktop
import java.net.URI
import java.time.LocalTime
import java.util.concurrent.TimeUnit

data class DesktopEyeCareBackendStatus(
    val mode: String = "idle",
    val detail: String = "Off (opt-in)",
    val osNightLightActive: Boolean = false,
    val supportsOsNightLight: Boolean = false,
)

/**
 * OS-first Desktop Eye Care driver:
 * - Windows: Built-in Windows Night Light toggle via HKCU CloudStore `bluelightreductionstate`
 *   (NO Win32 gamma ramp) with reversible snapshot/restore & `ms-settings:nightlight` fallback.
 * - Linux: Optional `sct` / `gammastep` when available.
 * - All platforms: Smooth in-app Compose circadian tint state exposed via [targetState].
 */
class DesktopEyeCareDriver {
    private val osName = System.getProperty("os.name").orEmpty().lowercase()
    private val isWindows = osName.contains("win")
    private val isLinux = osName.contains("linux")

    private val _targetState = MutableStateFlow(CircadianTargetState.INACTIVE)
    val targetState: StateFlow<CircadianTargetState> = _targetState.asStateFlow()

    private val _status = MutableStateFlow(
        DesktopEyeCareBackendStatus(supportsOsNightLight = isWindows || isLinux),
    )
    val status: StateFlow<DesktopEyeCareBackendStatus> = _status.asStateFlow()

    private var savedWinCloudBytes: ByteArray? = null
    private var weToggledOsNightLight: Boolean = false

    fun evaluateAndApply(
        config: EyeCareConfig,
        sunsetMinuteOfDay: Int? = null,
        isDarkOutside: Boolean? = null,
        nowMs: Long = System.currentTimeMillis(),
    ): CircadianTargetState {
        val nowTime = LocalTime.now()
        val state = CircadianEyeCareEngine.evaluate(
            config = config,
            hour = nowTime.hour,
            minute = nowTime.minute,
            nowMs = nowMs,
            isDarkOutside = isDarkOutside,
            maxOverlayAlpha = 0.45f,
            sunsetMinuteOfDay = sunsetMinuteOfDay,
        )
        _targetState.value = state
        applyOsBackend(state)
        return state
    }

    private fun applyOsBackend(state: CircadianTargetState) {
        if (!state.active) {
            restoreOsNightLight()
            _status.value = DesktopEyeCareBackendStatus(
                mode = if (state.cinemaPaused) "cinema_pause" else "off",
                detail = if (state.cinemaPaused) "2h Cinema Pause active" else "Off",
                osNightLightActive = false,
                supportsOsNightLight = isWindows || isLinux,
            )
            return
        }
        val osOk = when {
            isWindows -> toggleWindowsNightLight(true)
            isLinux -> applyLinuxColorTemp(state.kelvin)
            else -> false
        }
        _status.value = DesktopEyeCareBackendStatus(
            mode = when {
                isWindows && osOk -> "windows_night_light"
                isLinux && osOk -> "linux_sct"
                else -> "compose_tint"
            },
            detail = when {
                isWindows && osOk -> "Windows Night Light + Compose tint (${state.kelvin}K)"
                isWindows -> "In-app Compose tint (${state.kelvin}K · open Night Light settings for OS-wide)"
                isLinux && osOk -> "Linux color temp (${state.kelvin}K)"
                else -> "In-app Compose tint (${state.kelvin}K)"
            },
            osNightLightActive = osOk,
            supportsOsNightLight = isWindows || isLinux,
        )
    }

    fun restoreOsNightLight() {
        if (!weToggledOsNightLight) return
        if (isWindows) {
            val prev = savedWinCloudBytes
            if (prev != null) writeWindowsNightLightBytes(prev) else toggleWindowsNightLight(false)
            savedWinCloudBytes = null
        } else if (isLinux) {
            runQuiet(listOf("sct", "6500"))
        }
        weToggledOsNightLight = false
    }

    fun openWindowsNightLightSettings() {
        if (!isWindows) return
        runCatching {
            if (Desktop.isDesktopSupported()) Desktop.getDesktop().browse(URI("ms-settings:nightlight"))
        }
    }

    private fun toggleWindowsNightLight(enable: Boolean): Boolean {
        val current = readWindowsNightLightBytes() ?: return false
        if (savedWinCloudBytes == null) savedWinCloudBytes = current.copyOf()
        val updated = encodeWindowsNightLightToggle(current, enable) ?: return false
        val ok = writeWindowsNightLightBytes(updated)
        if (ok && enable) weToggledOsNightLight = true
        return ok
    }

    private fun readWindowsNightLightBytes(): ByteArray? = runCatching {
        val script = """
            \$p = '$WIN_NIGHT_LIGHT_PATH'
            \$d = (Get-ItemProperty -Path \$p -Name Data -ErrorAction Stop).Data
            [Convert]::ToBase64String(\$d)
        """.trimIndent()
        val out = runQuiet(listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script))?.trim()
        if (out.isNullOrBlank()) null else java.util.Base64.getDecoder().decode(out)
    }.getOrNull()

    private fun writeWindowsNightLightBytes(bytes: ByteArray): Boolean = runCatching {
        val b64 = java.util.Base64.getEncoder().encodeToString(bytes)
        val script = """
            \$p = '$WIN_NIGHT_LIGHT_PATH'
            \$b = [Convert]::FromBase64String('$b64')
            Set-ItemProperty -Path \$p -Name Data -Value \$b -Type Binary -ErrorAction Stop
        """.trimIndent()
        runQuiet(listOf("powershell", "-NoProfile", "-NonInteractive", "-Command", script)) != null
    }.getOrDefault(false)

    private fun applyLinuxColorTemp(kelvin: Int): Boolean =
        runQuiet(listOf("sct", kelvin.coerceIn(1800, 6500).toString())) != null

    private fun runQuiet(cmd: List<String>): String? = runCatching {
        val proc = ProcessBuilder(cmd).redirectErrorStream(true).start()
        if (!proc.waitFor(3, TimeUnit.SECONDS)) {
            proc.destroyForcibly()
            return@runCatching null
        }
        if (proc.exitValue() == 0) proc.inputStream.bufferedReader(Charsets.UTF_8).readText() else null
    }.getOrNull()

    companion object {
        private const val WIN_NIGHT_LIGHT_PATH =
            "HKCU:\\Software\\Microsoft\\Windows\\CurrentVersion\\CloudStore\\Store\\DefaultAccount\\Current\\default\$windows.data.bluelightreduction.bluelightreductionstate\\windows.data.bluelightreduction.bluelightreductionstate"

        /**
         * Toggles the Windows 10/11 CloudStore Night Light `Data` binary blob safely.
         * Returns `null` if the header layout is unrecognized so callers fall back cleanly.
         */
        internal fun encodeWindowsNightLightToggle(current: ByteArray, enable: Boolean): ByteArray? {
            if (current.size < 25) return null
            val isOn = current[18] == 0x15.toByte() && current.getOrNull(23) == 0x10.toByte() && current.getOrNull(24) == 0x00.toByte()
            if (isOn == enable) return current.copyOf()
            val out = if (enable && current.size >= 23) {
                ByteArray(current.size + 2).also { dst ->
                    System.arraycopy(current, 0, dst, 0, 23)
                    dst[18] = 0x15
                    dst[23] = 0x10
                    dst[24] = 0x00
                    System.arraycopy(current, 23, dst, 25, current.size - 23)
                }
            } else if (!enable && isOn && current.size >= 25) {
                ByteArray(current.size - 2).also { dst ->
                    System.arraycopy(current, 0, dst, 0, 23)
                    dst[18] = 0x13
                    System.arraycopy(current, 25, dst, 23, current.size - 25)
                }
            } else {
                return null
            }
            for (i in 10 until 15) {
                if (out[i] != 0xFF.toByte()) {
                    out[i] = (out[i].toInt() + 1).toByte()
                    break
                }
            }
            return out
        }
    }
}
