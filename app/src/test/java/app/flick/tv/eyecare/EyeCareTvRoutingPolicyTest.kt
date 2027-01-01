// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EyeCareTvRoutingPolicyTest {
    @Test
    fun routesTvForegroundToInWindowWhenNoHardwareMatrix() {
        assertEquals(
            EyeCareRouteTarget.IN_WINDOW,
            EyeCareTvRoutingPolicy.resolveRouteTarget(
                isTv = true,
                launcherForeground = true,
                stateActive = true,
                hardwareActiveOrSupported = false,
            ),
        )
    }

    @Test
    fun routesTvBackgroundToSystemOverlayWhenNoHardwareMatrix() {
        assertEquals(
            EyeCareRouteTarget.SYSTEM_OVERLAY,
            EyeCareTvRoutingPolicy.resolveRouteTarget(
                isTv = true,
                launcherForeground = false,
                stateActive = true,
                hardwareActiveOrSupported = false,
            ),
        )
    }

    @Test
    fun hardwareModeTakesPrecedenceAndInactiveReturnsOff() {
        assertEquals(
            EyeCareRouteTarget.HARDWARE,
            EyeCareTvRoutingPolicy.resolveRouteTarget(
                isTv = true,
                launcherForeground = true,
                stateActive = true,
                hardwareActiveOrSupported = true,
            ),
        )
        assertEquals(
            EyeCareRouteTarget.OFF,
            EyeCareTvRoutingPolicy.resolveRouteTarget(
                isTv = true,
                launcherForeground = false,
                stateActive = false,
                hardwareActiveOrSupported = true,
            ),
        )
    }

    @Test
    fun skipsUsageStatsSamplingOnTvLauncherForegroundWithoutRemindersOrEnrichment() {
        assertFalse(
            EyeCareTvRoutingPolicy.shouldSampleUsageStats(
                isTv = true,
                launcherForeground = true,
                eyeCareEnabled = true,
                breakRemindersEnabled = false,
                enrichmentEnabled = false,
            ),
        )
        assertTrue(
            EyeCareTvRoutingPolicy.shouldSampleUsageStats(
                isTv = true,
                launcherForeground = false,
                eyeCareEnabled = true,
                breakRemindersEnabled = false,
                enrichmentEnabled = false,
            ),
        )
        assertTrue(
            EyeCareTvRoutingPolicy.shouldSampleUsageStats(
                isTv = true,
                launcherForeground = true,
                eyeCareEnabled = true,
                breakRemindersEnabled = true,
                enrichmentEnabled = false,
            ),
        )
    }

    @Test
    fun routeKeyChangesWhenTargetOrTintChanges() {
        val a = EyeCareTvRoutingPolicy.buildRouteKey(EyeCareRouteTarget.IN_WINDOW, 0x33FFAA00, 3000, 12, false)
        val b = EyeCareTvRoutingPolicy.buildRouteKey(EyeCareRouteTarget.IN_WINDOW, 0x33FFAA00, 3000, 12, false)
        val c = EyeCareTvRoutingPolicy.buildRouteKey(EyeCareRouteTarget.SYSTEM_OVERLAY, 0, 3000, 12, false)
        assertEquals(a, b)
        assertNotEquals(a, c)
    }

    @Test
    fun privilegedShellVerifiesSurfaceFlingerParcelSuccessAndRejectsErrors() {
        val sfCmd = "service call SurfaceFlinger 1015 i32 1 f 1.0000"
        assertTrue(EyeCarePrivilegedShell.isCommandOutputSuccess(sfCmd, 0, "Result: Parcel(00000000    '....')"))
        assertFalse(EyeCarePrivilegedShell.isCommandOutputSuccess(sfCmd, 1, "Result: Parcel(00000000    '....')"))
        assertFalse(EyeCarePrivilegedShell.isCommandOutputSuccess(sfCmd, 0, "Result: Parcel(fffffffc ffffffff '....')"))
        assertFalse(EyeCarePrivilegedShell.isCommandOutputSuccess(sfCmd, 0, "Error: SecurityException permission denied"))
        assertTrue(EyeCarePrivilegedShell.isCommandOutputSuccess("echo ok", 0, "ok"))
        assertFalse(EyeCarePrivilegedShell.isCommandOutputSuccess("echo ok", 2, ""))
    }
}
