// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import app.flick.tv.home.LauncherTab

/**
 * Resolves TV in-shell Launcher tabs for overlay requests so Music & Media stay fused
 * under the persistent `GoogleTvTopTabs` top bar on Android TV (Phone remains standalone).
 */
internal fun resolveTvFusedLauncherTab(target: EcosystemOverlay): LauncherTab? = when (target) {
    EcosystemOverlay.Music -> LauncherTab.Music
    is EcosystemOverlay.Media -> when (target.initialTab?.lowercase()) {
        "movies", "for_you", null, "" -> LauncherTab.Movies
        "series", "shows" -> LauncherTab.Series
        "collections" -> LauncherTab.Collections
        "seerr" -> LauncherTab.Seerr
        "live_offline", "live", "live_tv" -> LauncherTab.LiveTv
        "music" -> LauncherTab.Music
        else -> null
    }
    else -> null
}

internal fun resolveTvFusedSurfaceTab(surfaceId: String, sectionId: String?): LauncherTab? {
    val norm = surfaceId.trim().lowercase()
    val sec = sectionId?.trim()?.lowercase().orEmpty()
    return when {
        norm == "music" -> LauncherTab.Music
        norm == "movies" -> LauncherTab.Movies
        norm == "series" || norm == "shows" -> LauncherTab.Series
        norm == "collections" -> LauncherTab.Collections
        norm == "seerr" -> LauncherTab.Seerr
        norm == "live_tv" || norm == "live" -> LauncherTab.LiveTv
        norm == "media" || norm == "cinema" -> when (sec) {
            "series", "shows" -> LauncherTab.Series
            "collections" -> LauncherTab.Collections
            "seerr" -> LauncherTab.Seerr
            "live", "live_tv", "live_offline" -> LauncherTab.LiveTv
            "music" -> LauncherTab.Music
            else -> LauncherTab.Movies
        }
        norm == "home_assistant" || norm == "home" -> LauncherTab.HomeAssistant
        else -> null
    }
}

internal fun tryRedirectTvFusedOverlay(
    target: EcosystemOverlay,
    isTv: Boolean,
    standalone: Boolean,
    pushToBackStack: Boolean,
    clearOverlay: () -> Unit,
    requestTab: (LauncherTab) -> Unit,
    reportContext: (String) -> Unit,
): Boolean {
    if (!isTv || standalone || pushToBackStack) return false
    val fused = resolveTvFusedLauncherTab(target) ?: return false
    clearOverlay()
    requestTab(fused)
    app.flick.tv.control.ControlTelemetryTracker.record("tv_fused_tab", fused.name)
    reportContext(fused.name)
    return true
}
