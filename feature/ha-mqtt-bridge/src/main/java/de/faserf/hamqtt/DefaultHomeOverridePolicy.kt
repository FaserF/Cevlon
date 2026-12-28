// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

/** Snapshot of the last stock-launcher Home redirect performed by [LauncherAccessibilityService]. */
data class HomeRedirectRecord(
    val packageName: String,
    val className: String,
    val timestampMs: Long,
)

/**
 * Pure JVM circuit-breaker that auto-pauses stock-launcher override when too many
 * redirects occur in a short window (prevents launcher bounce loops).
 */
class HomeOverrideCircuitBreaker(
    private val maxRedirects: Int = DefaultHomeOverridePolicy.CIRCUIT_BREAKER_MAX_REDIRECTS,
    private val windowMs: Long = DefaultHomeOverridePolicy.CIRCUIT_BREAKER_WINDOW_MS,
    private val cooldownMs: Long = DefaultHomeOverridePolicy.CIRCUIT_BREAKER_COOLDOWN_MS,
) {
    private val timestamps = ArrayDeque<Long>()

    /**
     * Records a redirect at [nowMs]. Returns the bypass-until timestamp (> 0) if the
     * circuit-breaker trips and auto-pauses redirects, or `0L` otherwise.
     */
    @Synchronized
    fun recordRedirect(nowMs: Long): Long {
        while (timestamps.isNotEmpty() && nowMs - timestamps.first() > windowMs) {
            timestamps.removeFirst()
        }
        timestamps.addLast(nowMs)
        return if (timestamps.size >= maxRedirects) {
            timestamps.clear()
            nowMs + cooldownMs
        } else {
            0L
        }
    }

    @Synchronized
    fun reset() {
        timestamps.clear()
    }
}

/** Pure policy governing opt-in stock launcher auto-override. */
object DefaultHomeOverridePolicy {
    const val DEBOUNCE_MS = 1_500L
    const val PHONE_DEBOUNCE_MS = 2_000L
    const val POLICY_VERSION = 2
    const val SYSTEM_LAUNCHER_BYPASS_MS = 300_000L
    const val CIRCUIT_BREAKER_MAX_REDIRECTS = 3
    const val CIRCUIT_BREAKER_WINDOW_MS = 15_000L
    const val CIRCUIT_BREAKER_COOLDOWN_MS = 60_000L

    val STOCK_LAUNCHER_PACKAGES = setOf(
        "com.google.android.apps.nexuslauncher",
        "com.google.android.tvlauncher",
        "com.google.android.apps.tv.launcherx",
        "com.google.android.leanbacklauncher",
        "com.android.launcher3",
        "com.sec.android.app.launcher",
        "com.oneplus.launcher",
        "com.miui.home",
        "com.amazon.tv.launcher",
    )

    /** Strict allowlist of real Home Activity class names (never match generic containers/Recents/IME). */
    val HOME_ACTIVITY_CLASSES = setOf(
        "com.google.android.apps.nexuslauncher.NexusLauncherActivity",
        "com.google.android.apps.tv.launcherx.home.HomeActivity",
        "com.google.android.apps.tv.launcherx.home.HomeActivityWrapper",
        "com.google.android.tvlauncher.MainActivity",
        "com.google.android.leanbacklauncher.MainActivity",
        "com.android.launcher3.Launcher",
        "com.amazon.tv.launcher.ui.HomeActivity_vNext",
        "com.amazon.tv.launcher.ui.HomeActivity",
    )

    /** Defensive blocklist ensuring transient/overlay/notification classes never redirect even if resolved. */
    val NON_HOME_CLASS_MARKERS = setOf(
        "recents", "quickstep", "overview", "taskbar", "notification", "shade", "statusbar",
        "popup", "bubble", "split", "drag", "smartspace", "screenshot", "edge", "panel",
        "folder", "dialog", "overlay", "drawer", "assist", "bouncer", "keyguard", "lockscreen",
        "pip", "floating", "toast", "tooltip", "menu", "hint", "allapps", "appinfo", "shortcut",
        "share", "clipboard", "volume", "rotation", "navigation",
    )

    fun defaultEnabledForFormFactor(isTv: Boolean): Boolean = isTv

    fun shouldResetImplicitDefaultOnPhone(isTv: Boolean, storedPolicyVersion: Int): Boolean =
        !isTv && storedPolicyVersion < POLICY_VERSION

    fun isTransientOrNonHomeClass(className: String): Boolean {
        val low = className.trim().lowercase()
        if (low.isEmpty()) return true
        if (low.startsWith("android.widget.") || low.startsWith("android.view.") || low == "android.app.dialog") {
            return true
        }
        return NON_HOME_CLASS_MARKERS.any { marker -> low.contains(marker) }
    }

    fun shouldRedirectToHome(
        foregroundPkg: String,
        selfPkg: String,
        overrideEnabled: Boolean,
        nowMs: Long,
        bypassUntilMs: Long,
        lastRedirectMs: Long,
        foregroundClass: String = "",
        isDefaultHome: Boolean = false,
        knownHomeClasses: Set<String> = emptySet(),
        isScreenInteractive: Boolean = true,
        isKeyguardLocked: Boolean = false,
        isFullScreenWindow: Boolean = true,
        isTv: Boolean = false,
        cooldownMs: Long = if (isTv) DEBOUNCE_MS else PHONE_DEBOUNCE_MS,
    ): Boolean {
        if (!overrideEnabled || isDefaultHome) return false
        if (!isScreenInteractive || isKeyguardLocked || !isFullScreenWindow) return false
        if (foregroundPkg.isBlank() || foregroundPkg == selfPkg) return false
        if (foregroundPkg !in STOCK_LAUNCHER_PACKAGES) return false
        val cls = foregroundClass.trim()
        if (isTransientOrNonHomeClass(cls)) return false
        if (cls !in HOME_ACTIVITY_CLASSES && cls !in knownHomeClasses) return false
        if (nowMs < bypassUntilMs) return false
        if (nowMs - lastRedirectMs < cooldownMs) return false
        return true
    }

    fun formatGuardStatus(
        overrideEnabled: Boolean,
        isDefaultHome: Boolean,
        remainingBypassMs: Long,
        circuitBreakerActive: Boolean,
    ): String {
        if (!overrideEnabled) return "Off"
        if (isDefaultHome) return "Idle (already default Home)"
        if (remainingBypassMs > 0L) {
            val totalSec = ((remainingBypassMs + 999L) / 1_000L).coerceAtLeast(1L)
            val mm = totalSec / 60L
            val ss = totalSec % 60L
            val label = "%d:%02d".format(mm, ss)
            return if (circuitBreakerActive) {
                "Auto-paused (loop guard, $label left)"
            } else {
                "Paused ($label left)"
            }
        }
        return "Active"
    }
}
