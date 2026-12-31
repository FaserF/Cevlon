// SPDX-License-Identifier: MIT
package app.flick.tv

/**
 * Pure policy controlling the Android TV background teardown grace window so quick
 * app switches (e.g. SmartTube / Settings -> Home) never tear down and rebuild
 * Home Assistant, bridge, or discovery sockets unnecessarily.
 */
object TvWarmReturnPolicy {
    const val TV_BACKGROUND_GRACE_MS = 20_000L

    fun teardownDelayMs(isTv: Boolean, isInteractive: Boolean): Long =
        if (isTv && isInteractive) TV_BACKGROUND_GRACE_MS else 0L

    fun isWarmReturn(stoppedAtMs: Long, nowMs: Long, graceMs: Long = TV_BACKGROUND_GRACE_MS): Boolean =
        stoppedAtMs > 0L && nowMs >= stoppedAtMs && (nowMs - stoppedAtMs) < graceMs

    fun shouldClearActiveBackdropOnTrim(isTv: Boolean, level: Int, trimCompleteLevel: Int): Boolean =
        !isTv && level >= trimCompleteLevel
}
