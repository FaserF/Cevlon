// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import android.content.Context
import android.provider.Settings
import de.faserf.automation.ActionStepResult
import de.faserf.automation.AutomationRule
import de.faserf.automation.SmartAutomationPresetsPower
import de.faserf.automation.TriggerSpec
import de.faserf.common.EcosystemConfigStore
import de.faserf.notify.eyecare.ManualOverrideGuard

/**
 * Enforces an Auto-Rotate allowlist (default: official & Morphe Google Photos) while:
 * - filtering transient system overlays so Quick Settings / keyboard never flip rotation off,
 * - writing directly via `Settings.System` when `WRITE_SETTINGS` is granted (Shizuku/ADB fallback),
 * - yielding to manual Quick Settings toggles on the current allowlist boundary via [ManualOverrideGuard].
 */
object AutoRotatePolicyHelper {
    const val CHANNEL = "auto_rotate"
    const val BOUNDARY_ALLOWLIST = "auto_rotate:allowlist"
    const val BOUNDARY_DEFAULT = "auto_rotate:default"

    val DEFAULT_PHOTOS_PACKAGES: List<String> = listOf(
        "com.google.android.apps.photos",
        "app.morphe.android.apps.photos",
    )
    val DEFAULT_AUTO_ROTATE_PACKAGES: List<String> = DEFAULT_PHOTOS_PACKAGES

    val TRANSIENT_OVERLAY_PACKAGES: Set<String> = setOf(
        "com.android.systemui",
        "android",
        "com.google.android.permissioncontroller",
        "com.google.android.inputmethod.latin",
    )

    fun isTransientOverlayPackage(pkg: String): Boolean =
        pkg.trim().lowercase() in TRANSIENT_OVERLAY_PACKAGES

    fun resolveAllowlistPackages(rule: AutomationRule?): Set<String> {
        val configured = rule?.triggers
            ?.filterIsInstance<TriggerSpec.ForegroundApp>()
            ?.flatMap { it.packages }
            ?.map { it.trim().lowercase() }
            ?.filter { it.isNotEmpty() }
            .orEmpty()
        return if (configured.isNotEmpty()) configured.toSet()
        else DEFAULT_PHOTOS_PACKAGES.map { it.lowercase() }.toSet()
    }

    fun isAllowlisted(pkg: String, allowlist: Set<String>): Boolean =
        pkg.trim().lowercase() in allowlist

    fun boundaryKeyFor(foregroundPackage: String, allowlist: Set<String>): String =
        if (isAllowlisted(foregroundPackage, allowlist)) BOUNDARY_ALLOWLIST else BOUNDARY_DEFAULT

    /**
     * Upgrades persisted legacy single-package `com.google.android.apps.photos` rules
     * to include `app.morphe.android.apps.photos` while preserving `enabled` and metadata.
     */
    fun upgradeLegacyPhotosRuleIfNeeded(rules: List<AutomationRule>): List<AutomationRule>? {
        var changed = false
        val upgraded = rules.map { rule ->
            if (rule.id != SmartAutomationPresetsPower.PRESET_AUTO_ROTATE_ALLOWLIST) {
                rule
            } else {
                val fgTriggers = rule.triggers.filterIsInstance<TriggerSpec.ForegroundApp>()
                val isLegacySingle = fgTriggers.size == 1 &&
                    fgTriggers.first().packages == listOf("com.google.android.apps.photos")
                if (!isLegacySingle) {
                    rule
                } else {
                    changed = true
                    rule.copy(
                        triggers = listOf(TriggerSpec.ForegroundApp(DEFAULT_PHOTOS_PACKAGES)),
                    )
                }
            }
        }
        return if (changed) upgraded else null
    }

    fun parseEnabled(raw: String): Boolean =
        raw.equals("on", true) || raw == "1" || raw.equals("true", true)

    suspend fun applyAutoRotate(
        ctx: Context,
        enable: Boolean,
        boundaryKey: String,
        guard: ManualOverrideGuard,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
        nowMs: Long = System.currentTimeMillis(),
    ): ActionStepResult {
        val onVal = if (enable) 1 else 0
        val cur = runCatching {
            Settings.System.getInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION).toString()
        }.getOrNull()
        if (guard.shouldYieldToManual(CHANNEL, cur, boundaryKey, nowMs)) {
            return ActionStepResult(CHANNEL, true, "yielded_manual_override")
        }
        if (cur == onVal.toString()) {
            guard.recordAutomationWrite(CHANNEL, onVal.toString(), boundaryKey)
            return ActionStepResult(CHANNEL, true, "$onVal")
        }
        if (Settings.System.canWrite(ctx)) {
            val wrote = runCatching {
                Settings.System.putInt(ctx.contentResolver, Settings.System.ACCELEROMETER_ROTATION, onVal)
            }.getOrDefault(false)
            if (wrote) {
                guard.recordAutomationWrite(CHANNEL, onVal.toString(), boundaryKey)
                return ActionStepResult(CHANNEL, true, "$onVal")
            }
        }
        val current = cfg?.current
        val res = PrivilegeCommandExecutor.execute(
            context = ctx,
            command = "settings put system accelerometer_rotation $onVal",
            preferredMode = PrivilegeMode.AUTO,
            adbClient = adb,
            adbHost = current?.localAdbHost?.ifBlank { "127.0.0.1" } ?: "127.0.0.1",
            adbPort = current?.localAdbPort?.takeIf { it > 0 } ?: 5555,
        )
        if (res.succeeded) {
            guard.recordAutomationWrite(CHANNEL, onVal.toString(), boundaryKey)
        }
        return ActionStepResult(CHANNEL, res.succeeded, if (res.succeeded) "$onVal" else res.output)
    }

    suspend fun enforceBaselineIfNeeded(
        ctx: Context,
        foregroundPackage: String,
        rule: AutomationRule?,
        guard: ManualOverrideGuard,
        cfg: EcosystemConfigStore?,
        adb: LoopbackAdbClient?,
    ) {
        if (rule == null || !rule.enabled) return
        if (isTransientOverlayPackage(foregroundPackage)) return
        val allowlist = resolveAllowlistPackages(rule)
        if (isAllowlisted(foregroundPackage, allowlist)) return
        applyAutoRotate(
            ctx = ctx,
            enable = false,
            boundaryKey = BOUNDARY_DEFAULT,
            guard = guard,
            cfg = cfg,
            adb = adb,
        )
    }
}
