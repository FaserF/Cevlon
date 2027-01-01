// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

internal const val EYECARE_TV_FOREGROUND_DELAY_MS = 400L

internal fun resolveEyeCareForegroundDelayMs(isTv: Boolean, foreground: Boolean): Long =
    if (isTv && foreground) EYECARE_TV_FOREGROUND_DELAY_MS else 0L

internal enum class EyeCareRouteTarget {
    HARDWARE,
    IN_WINDOW,
    SYSTEM_OVERLAY,
    OFF,
}

/**
 * Pure routing policy deciding how EyeCare blue-light filtering is rendered on TV/Phone
 * so the launcher window uses HWC direct scanout (zero extra `WindowManager` overlay)
 * whenever hardware Night Display or `SurfaceFlinger` color matrix is unavailable.
 */
internal object EyeCareTvRoutingPolicy {
    fun resolveRouteTarget(
        isTv: Boolean,
        launcherForeground: Boolean,
        stateActive: Boolean,
        hardwareActiveOrSupported: Boolean,
    ): EyeCareRouteTarget = when {
        !stateActive -> EyeCareRouteTarget.OFF
        hardwareActiveOrSupported -> EyeCareRouteTarget.HARDWARE
        isTv && launcherForeground -> EyeCareRouteTarget.IN_WINDOW
        else -> EyeCareRouteTarget.SYSTEM_OVERLAY
    }

    fun shouldSampleUsageStats(
        isTv: Boolean,
        launcherForeground: Boolean,
        eyeCareEnabled: Boolean,
        breakRemindersEnabled: Boolean,
        enrichmentEnabled: Boolean,
    ): Boolean = breakRemindersEnabled || enrichmentEnabled || (isTv && eyeCareEnabled && !launcherForeground)

    fun buildRouteKey(
        target: EyeCareRouteTarget,
        overlayArgb: Int,
        kelvin: Int,
        extraDimPct: Int,
        grayscale: Boolean,
    ): String = "${target.name}|$overlayArgb|$kelvin|$extraDimPct|$grayscale"
}
