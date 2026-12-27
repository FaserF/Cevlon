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
    private val onRemoteAction: (TvRemoteAction) -> Unit,
    kioskBrowser: Path? = null,
) : Closeable {
    val systemControl = LinuxSystemControl()
    val appCatalog = LinuxAppCatalog(systemControl = systemControl)
    val otaUpdater = LinuxOtaUpdater(systemControl = systemControl)
    val webKiosk = LinuxWebKioskLauncher(preferredBinary = kioskBrowser?.toString())
    private val gamepads = LinuxGamepadInput(onAction = onRemoteAction)
    private val cecBridge = LinuxCecBridge(onAction = onRemoteAction)

    fun start() {
        if (!LinuxPlatform.isLinux()) return
        gamepads.start()
        val cecStarted = cecBridge.start()
        val profile = LinuxPlatform.detectProfile()
        DesktopLog.i("LinuxTvRuntime") {
            "Started Linux TV runtime (profile=${profile.wire}, opengl=${LinuxPlatform.shouldUseOpenGlFallback(profile)}, cec=$cecStarted, widevine=${webKiosk.hasWidevineCdm()})"
        }
    }

    fun launchWebApp(url: String, tvKiosk: Boolean = true): Result<Unit> =
        webKiosk.launch(url, kiosk = tvKiosk)

    fun closeWebAppIfRunning(): Boolean {
        if (!webKiosk.isRunning()) return false
        webKiosk.closeActive()
        return true
    }

    override fun close() {
        runCatching { webKiosk.closeActive() }
        runCatching { cecBridge.close() }
        runCatching { gamepads.close() }
    }
}
