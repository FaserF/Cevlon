// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.linux

import de.faserf.desktop.DesktopLog
import de.faserf.tvshell.TvRemoteAction
import java.io.Closeable
import java.nio.file.Path

/**
 * Coordinates all centralized `desktop-linux-core` services for Linux TV OS mode:
 * BlueZ/nmcli/PipeWire/wlr-randr, evdev gamepads, HDMI-CEC, hybrid Chromium kiosk,
 * APT/Flatpak app catalog, and unified OTA updater.
 */
class LinuxTvRuntime(
    @Volatile var onRemoteAction: (TvRemoteAction) -> Unit,
    kioskBrowser: Path? = null,
    idleSleepMinutes: Int = 5,
    allowSystemSuspend: Boolean = System.getenv("CEVLON_IMAGE_MODE") == "1",
    private val isPlaybackActive: () -> Boolean = { false },
) : Closeable {
    val systemControl = LinuxSystemControl()
    val appCatalog = LinuxAppCatalog(systemControl = systemControl)
    val otaUpdater = LinuxOtaUpdater(systemControl = systemControl)
    val webKiosk = LinuxWebKioskLauncher(preferredBinary = kioskBrowser?.toString())
    private val cecBridge: LinuxCecBridge
    val powerManager: LinuxPowerManager

    init {
        lateinit var cecRef: LinuxCecBridge
        val pm = LinuxPowerManager(
            idleSleepMinutes = idleSleepMinutes,
            allowSystemSuspend = allowSystemSuspend,
            isPlaybackActive = isPlaybackActive,
            onClaimActiveSource = { cecRef.claimActiveSource() },
        )
        cecRef = LinuxCecBridge(
            onAction = { act ->
                pm.recordActivity("cec-key")
                onRemoteAction(act)
            },
            onTvWake = { pm.wake("cec-active-source") },
            onTvStandby = { pm.onTvStandby() },
        )
        cecBridge = cecRef
        powerManager = pm
    }
    private val gamepads = LinuxGamepadInput(onAction = { act ->
        powerManager.recordActivity("gamepad")
        onRemoteAction(act)
    })

    fun start() {
        if (!LinuxPlatform.isLinux()) return
        gamepads.start()
        val cecStarted = cecBridge.start()
        val profile = LinuxPlatform.detectProfile()
        DesktopLog.i("LinuxTvRuntime") {
            "Started Linux TV runtime (profile=${profile.wire}, opengl=${LinuxPlatform.shouldUseOpenGlFallback(profile)}, cec=${cecBridge.detectBackend()} (started=$cecStarted), widevine=${webKiosk.hasWidevineCdm()})"
        }
    }

    fun cecStatusSummary(): String = when (val b = cecBridge.detectBackend()) {
        "none" -> "Software bridge (HA / :8765)"
        "usb-cec" -> "USB-CEC active"
        else -> "Native $b"
    }

    fun wake(reason: String = "companion") = powerManager.wake(reason)

    fun launchWebApp(url: String, tvKiosk: Boolean = true): Result<Unit> =
        webKiosk.launch(url, kiosk = tvKiosk)

    fun openWebApp(appId: String) {
        val url = when (appId) {
            "linux-ha-admin" -> "http://homeassistant.local:8123"
            else -> "https://duckduckgo.com"
        }
        launchWebApp(url, tvKiosk = true)
    }

    fun closeWebAppIfRunning(): Boolean {
        if (!webKiosk.isRunning()) return false
        webKiosk.closeActive()
        return true
    }

    override fun close() {
        runCatching { powerManager.close() }
        runCatching { webKiosk.closeActive() }
        runCatching { cecBridge.close() }
        runCatching { gamepads.close() }
    }
}
