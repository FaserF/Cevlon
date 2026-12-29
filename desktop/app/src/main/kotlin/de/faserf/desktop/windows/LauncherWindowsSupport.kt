// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.windows

import de.faserf.desktop.DesktopProjectIdentity
import de.faserf.notify.NotificationEnvelope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.awt.SystemTray

/** Launcher-specific snapshot preserving `telegram_approval_required` JSON field over `desktop-windows-core`. */
data class LauncherPermissionsSnapshot(
    val base: WindowsPermissionsSnapshot,
    val telegramApprovalRequired: Boolean,
) {
    val platform: String get() = base.platform
    val checks: List<WindowsPermissionCheck> get() = base.checks
    val readyCount: Int get() = base.readyCount
    val totalCount: Int get() = base.totalCount

    fun toJson(): JSONObject = base.toJson()
        .put("telegram_approval_required", telegramApprovalRequired)
}

/**
 * App-specific Windows integration constants derived from [DesktopProjectIdentity]
 * and thin delegates onto `de.faserf:desktop-windows-core`.
 */
object LauncherWindowsSupport {
    val APP_NAME: String = DesktopProjectIdentity.exeName
    val APP_LABEL: String = DesktopProjectIdentity.displayName
    val EXE_NAME: String = "${DesktopProjectIdentity.exeName}.exe"
    val INSTALLER_NAME: String = "${DesktopProjectIdentity.exeName}-windows-x64.exe"
    val APP_USER_MODEL_ID: String = "FaserF.${DesktopProjectIdentity.exeName}"
    const val CONTROL_ENV_ENABLE = "SMARTHOME_CONTROL_API"
    val DISPLAY_RECOVERY_KEY: String = "Software\\FaserF\\${DesktopProjectIdentity.exeName}\\DisplayModeOverride"

    val RecoveryBackend: DisplayRecovery.Backend = RegistryRecoveryBackend(DISPLAY_RECOVERY_KEY)

    val FIREWALL_RULES: List<FirewallRuleSpec> = listOf(
        FirewallRuleSpec("$APP_LABEL Companion 8765", "TCP", 8765),
        FirewallRuleSpec("$APP_LABEL PhoneLink 8766", "TCP", 8766),
        FirewallRuleSpec("$APP_LABEL MCP 8000", "TCP", 8000),
        FirewallRuleSpec("$APP_LABEL mDNS 5353", "UDP", 5353),
    )

    val permissions: WindowsPermissionsInspector = WindowsPermissionsInspector(
        appName = APP_NAME,
        exeName = EXE_NAME,
        firewallRules = FIREWALL_RULES,
    )

    suspend fun inspectPermissionsAsync(
        telegramApprovalRequired: Boolean = true,
        omnideskConnected: Boolean = false,
        respectFocusAssist: Boolean = true,
        forceRefreshFirewall: Boolean = false,
    ): LauncherPermissionsSnapshot = withContext(Dispatchers.IO) {
        val vitals = WindowsSystemControl.readVitals()
        val traySupported = runCatching { SystemTray.isSupported() }.getOrDefault(false)
        val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val extra = buildExtraChecks(isWindows, omnideskConnected, vitals.batterySaver, telegramApprovalRequired)
        val base = permissions.inspectAsync(
            respectFocusAssist = respectFocusAssist,
            trayAvailable = traySupported,
            extraChecks = extra,
            forceRefreshFirewall = forceRefreshFirewall,
        )
        LauncherPermissionsSnapshot(base = base, telegramApprovalRequired = telegramApprovalRequired)
    }

    private fun buildExtraChecks(
        isWindows: Boolean,
        omnideskConnected: Boolean,
        batterySaver: Boolean,
        telegramApprovalRequired: Boolean,
    ): List<WindowsPermissionCheck> = listOf(
        WindowsPermissionCheck(
            id = "win_user32_input",
            label = "Win32 SendInput & UIAutomation",
            granted = isWindows,
            detail = if (isWindows) "Ready for media keys & remote input" else "Non-Windows host",
        ),
        WindowsPermissionCheck(
            id = "win_omnidesk_hid",
            label = "OmniDesk HID / LampArray Sidecar",
            granted = omnideskConnected,
            detail = if (omnideskConnected) "Sidecar reachable" else "No local OmniDesk daemon detected",
        ),
        WindowsPermissionCheck(
            id = "win_battery_saver",
            label = "Windows Battery Saver State",
            granted = !batterySaver,
            detail = if (batterySaver) "Battery saver active (throttled)" else "Normal power state",
        ),
        WindowsPermissionCheck(
            id = "telegram_approval_gate",
            label = "Telegram Session Approval Gate",
            granted = telegramApprovalRequired,
            detail = if (telegramApprovalRequired) {
                "Protected — remote input/power requires Telegram approval"
            } else {
                "Pre-approved — remote control allowed for paired devices"
            },
            actionHint = "telegram_gate",
        ),
    )

    fun inspectPermissions(
        telegramApprovalRequired: Boolean = true,
        omnideskConnected: Boolean = false,
        respectFocusAssist: Boolean = true,
    ): LauncherPermissionsSnapshot {
        val vitals = WindowsSystemControl.readVitals()
        val traySupported = runCatching { SystemTray.isSupported() }.getOrDefault(false)
        val isWindows = System.getProperty("os.name").orEmpty().startsWith("Windows", ignoreCase = true)
        val extra = buildExtraChecks(isWindows, omnideskConnected, vitals.batterySaver, telegramApprovalRequired)
        val base = permissions.inspect(
            respectFocusAssist = respectFocusAssist,
            trayAvailable = traySupported,
            extraChecks = extra,
        )
        return LauncherPermissionsSnapshot(base = base, telegramApprovalRequired = telegramApprovalRequired)
    }

    suspend fun isAutostartEnabledAsync(): Boolean = withContext(Dispatchers.IO) { isAutostartEnabled() }
    suspend fun setAutostartAsync(enabled: Boolean, exePath: String? = null, launchArgs: String = "--minimized"): Boolean =
        withContext(Dispatchers.IO) { setAutostart(enabled, exePath, launchArgs) }

    fun isAutostartEnabled(): Boolean = WindowsAutostart.isEnabled() || permissions.isAutostartEnabled()
    fun setAutostart(enabled: Boolean, exePath: String? = null, launchArgs: String = "--minimized"): Boolean =
        if (launchArgs != "--minimized" && WindowsAutostart.isWindows()) {
            WindowsAutostart.setEnabled(enabled, exePath ?: WindowsAutostart.resolveExecutablePath(), launchArgs)
        } else {
            permissions.setAutostart(enabled, exePath)
        }
    fun buildFirewallScript(): String = permissions.buildFirewallScript()
    fun requestElevatedFirewallRules(): Boolean = permissions.requestElevatedFirewallRules()

    fun showNotificationEnvelope(
        envelope: NotificationEnvelope,
        mutedApps: Set<String> = emptySet(),
        respectFocusAssist: Boolean = true,
        fallbackTrayNotify: (String, String) -> Unit = { _, _ -> },
    ): Boolean = WindowsToastBridge.showEnvelope(
        envelope = envelope,
        appUserModelId = APP_USER_MODEL_ID,
        appLabel = APP_LABEL,
        urlScheme = DesktopProjectIdentity.uriScheme,
        mutedApps = mutedApps,
        respectFocusAssist = respectFocusAssist,
        fallbackTrayNotify = fallbackTrayNotify,
    )

    fun pollOsNotifications(deviceId: String = "windows-desktop"): List<NotificationEnvelope> =
        WindowsNotificationListenerBridge.pollNotifications(deviceId = deviceId)

    fun removeOsNotification(notificationId: String): Boolean =
        WindowsNotificationListenerBridge.removeOsNotification(notificationId)
}
