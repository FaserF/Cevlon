// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import app.flick.tv.AliasIconManager
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FlickApplication
import de.faserf.common.DeviceModeHelper
import de.faserf.hamqtt.AutomationSensorMonitor
import de.faserf.hamqtt.DefaultHomeOverridePolicy
import de.faserf.hamqtt.LauncherAccessibilityService
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/**
 * Default Launcher, Update Protection, redirect diagnostics, and opt-in Shake sensor controls.
 * Clearly separates safe Android ROLE_HOME behavior on phones from TV update-guard protection.
 */
internal fun buildDefaultLauncherGuardGroup(
    context: Context,
    visibleOn: Set<SettingsFormFactor> = SettingsEntry.ALL_FORM_FACTORS,
    onLocalPrefMutated: () -> Unit = {},
): SettingsCardGroup {
    val isTv = DeviceModeHelper.isTvHardware(context)
    val isDefault = AliasIconManager.isDefaultHomeLauncher(context)
    val a11yActive = LauncherAccessibilityService.instance != null
    val overrideEnabled = LauncherAccessibilityService.isOverrideStockLauncherEnabled(context)
    val remainingBypass = LauncherAccessibilityService.remainingBypassMs()
    val breakerActive = LauncherAccessibilityService.isCircuitBreakerActive()
    val statusText = DefaultHomeOverridePolicy.formatGuardStatus(
        overrideEnabled = overrideEnabled,
        isDefaultHome = isDefault,
        remainingBypassMs = remainingBypass,
        circuitBreakerActive = breakerActive,
    )
    val redirectSummary = LauncherAccessibilityService.lastRedirectSummary(context)
    val shakeOptIn = AutomationSensorMonitor.isShakeOptInEnabled(context)
    val shakeRuleCount = AutomationSensorMonitor.countEnabledRules(shakeOnly = true)
    val sensorRuleCount = AutomationSensorMonitor.countEnabledRules(shakeOnly = false)
    val sensorSummary = if (sensorRuleCount == 0) {
        "No sensor routines enabled — open Routine Studio to inspect"
    } else {
        "$sensorRuleCount sensor rule(s) active ($shakeRuleCount shake) · ${AutomationSensorMonitor.lastTriggeredSummary()}"
    }

    val perfMode = app.flick.tv.platform.PerformanceModeStore.load(context)
    val lowEndActive = app.flick.tv.platform.PerformanceModeStore.isLowEndEffective(context)
    return SettingsCardGroup(
        id = "default_launcher_guard",
        title = "Default Launcher & Update Protection",
        entries = listOf(
            SettingsEntry.SingleChoice(
                id = "hardware_performance_mode",
                title = "Hardware Performance Mode",
                summary = if (lowEndActive) {
                    "Active: Low-End mode (no blur, reduced motion, no previews, lean RAM cache)"
                } else {
                    "Standard visuals active (${perfMode.label})"
                },
                iconKey = "speed",
                iconTint = if (lowEndActive) SettingsTone.TEAL else SettingsTone.PRIMARY,
                selectedId = perfMode.wireValue,
                visibleOn = visibleOn,
                keywords = listOf("performance", "low", "ram", "lite", "old", "slow", "fast", "animation"),
                options = app.flick.tv.platform.PerformanceMode.entries.map { m ->
                    de.faserf.settingsui.SettingsChoiceOption(
                        id = m.wireValue,
                        label = m.label,
                        subtitle = when (m) {
                            app.flick.tv.platform.PerformanceMode.AUTO -> "Auto-enable on <= 2.5 GB RAM or 32-bit TVs"
                            app.flick.tv.platform.PerformanceMode.PERFORMANCE -> "Force fastest UI & lowest memory usage"
                            app.flick.tv.platform.PerformanceMode.STANDARD -> "Full animations, glass & previews"
                        },
                    )
                },
                onSelect = { id ->
                    app.flick.tv.platform.PerformanceModeStore.setMode(
                        context,
                        app.flick.tv.platform.PerformanceMode.fromWire(id),
                    )
                    onLocalPrefMutated()
                },
            ),
            SettingsEntry.Action(
                id = "set_default_home_launcher",
                title = "Set as Default Home Launcher",
                summary = if (isDefault) {
                    "Active — Cevlon handles the Home button via Android's Home Role"
                } else {
                    "Tap to make Cevlon your default Home app"
                },
                iconKey = "home",
                iconTint = if (isDefault) SettingsTone.SUCCESS else SettingsTone.AMBER,
                visibleOn = visibleOn,
                keywords = listOf("default", "home", "launcher", "role", "projectivy", "lawnchair"),
                onClick = {
                    val intent = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        context.getSystemService(android.app.role.RoleManager::class.java)
                            ?.createRequestRoleIntent(android.app.role.RoleManager.ROLE_HOME)
                    } else {
                        null
                    } ?: Intent(Settings.ACTION_HOME_SETTINGS)
                    runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure {
                            runCatching {
                                context.startActivity(
                                    Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                                )
                            }
                        }
                },
            ),
            SettingsEntry.Toggle(
                id = "override_stock_launcher",
                title = "Auto-Override Stock Launcher",
                summary = if (isTv) {
                    "Status: $statusText · Redirects OEM TV launcher back to Cevlon after firmware updates"
                } else {
                    "Optional fallback (recommended OFF on phones) · Status: $statusText"
                },
                checked = overrideEnabled,
                visibleOn = visibleOn,
                onCheckedChange = { v ->
                    LauncherAccessibilityService.setOverrideStockLauncherEnabled(context, v)
                    onLocalPrefMutated()
                },
            ),
            SettingsEntry.Action(
                id = "override_guard_pause",
                title = if (remainingBypass > 0L) "Resume Launcher Guard Now" else "Pause Launcher Guard (5 min)",
                summary = if (remainingBypass > 0L) {
                    "$statusText · Tap to resume immediately"
                } else {
                    "Temporarily pause stock-launcher redirects for 5 minutes while using system settings"
                },
                iconKey = "timer",
                iconTint = if (breakerActive) SettingsTone.AMBER else SettingsTone.TEAL,
                visibleOn = visibleOn,
                keywords = listOf("pause", "bypass", "guard", "loop", "stock", "launcher"),
                onClick = {
                    if (LauncherAccessibilityService.remainingBypassMs() > 0L) {
                        LauncherAccessibilityService.clearBypass()
                    } else {
                        LauncherAccessibilityService.grantTemporaryBypass(
                            DefaultHomeOverridePolicy.SYSTEM_LAUNCHER_BYPASS_MS,
                        )
                    }
                    onLocalPrefMutated()
                },
            ),
            SettingsEntry.Action(
                id = "override_redirect_diagnostics",
                title = "Redirect Diagnostics",
                summary = redirectSummary,
                iconKey = "info",
                iconTint = if (breakerActive) SettingsTone.AMBER else SettingsTone.PRIMARY,
                visibleOn = visibleOn,
                keywords = listOf("diagnostics", "redirect", "jump", "random", "history", "accessibility"),
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            ),
            SettingsEntry.Action(
                id = "default_home_accessibility_guard",
                title = if (a11yActive) "Update Guard Service: Active" else "Enable Update Guard Service",
                summary = if (a11yActive) {
                    if (isTv) {
                        "Accessibility Service keeps Cevlon as Home even after TV updates"
                    } else {
                        "Connected · Automatically idle while Cevlon is your default Home app"
                    }
                } else {
                    "Tap to open Accessibility Settings"
                },
                iconKey = "security",
                iconTint = if (a11yActive) SettingsTone.SUCCESS else SettingsTone.AMBER,
                visibleOn = visibleOn,
                keywords = listOf("accessibility", "override", "guard", "update", "home"),
                onClick = {
                    runCatching {
                        context.startActivity(
                            Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                        )
                    }
                },
            ),
            SettingsEntry.Toggle(
                id = "shake_triggers_opt_in",
                title = "Shake Gesture Triggers (Opt-in)",
                summary = if (shakeOptIn) {
                    "Enabled · Active only when unlocked with screen on (batched low-power accelerometer)"
                } else {
                    "Off by default to save battery and prevent accidental triggers · Never runs on lockscreen"
                },
                checked = shakeOptIn,
                visibleOn = visibleOn,
                onCheckedChange = { v ->
                    AutomationSensorMonitor.setShakeOptInEnabled(context, v)
                    onLocalPrefMutated()
                },
            ),
            SettingsEntry.Action(
                id = "open_sensor_routine_studio",
                title = "Sensor & Shake Routines",
                summary = sensorSummary,
                iconKey = "auto_awesome",
                iconTint = SettingsTone.PRIMARY,
                visibleOn = visibleOn,
                keywords = listOf("shake", "schütteln", "sensor", "face down", "proximity", "routine", "automation"),
                onClick = {
                    (context.applicationContext as? FlickApplication)
                        ?.ecosystem?.openOverlay(EcosystemOverlay.RoutineStudio, pushToBackStack = true)
                },
            ),
        ),
    )
}
