// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.wellbeing

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class DesktopWellbeingPolicyTest {
    @Test
    fun nativeToastSuppressesDuplicateOverlayAndFallsBackOnlyWhenCriticalFails() {
        assertFalse(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = true, isCritical = false))
        assertFalse(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = true, isCritical = true))
        assertFalse(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = false, isCritical = false))
        assertTrue(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = false, isCritical = true))
    }

    @Test
    fun windowsActivityProbeParsesIdleAndFullscreenStates() {
        val active = DesktopOsActivityMonitor.parseWindowsProbe("42|5", idleThresholdSeconds = 180)
        assertEquals(42L, active.idleSeconds)
        assertFalse(active.isIdle)
        assertFalse(active.isFullscreenOrGame)

        val game = DesktopOsActivityMonitor.parseWindowsProbe("25|3", idleThresholdSeconds = 180)
        assertTrue(game.isFullscreenOrGame)

        val idle = DesktopOsActivityMonitor.parseWindowsProbe("240|4", idleThresholdSeconds = 180)
        assertTrue(idle.isIdle)
        assertTrue(idle.isPresentationOrDnd)
    }

    @Test
    fun windowsNightLightCloudStoreToggleRoundTrips() {
        val baseOff = ByteArray(41) { 0x00 }.also { it[18] = 0x13 }
        val enabled = DesktopEyeCareDriver.encodeWindowsNightLightToggle(baseOff, enable = true)
        assertNotNull(enabled)
        assertEquals(43, enabled.size)
        assertEquals(0x15.toByte(), enabled[18])
        assertEquals(0x10.toByte(), enabled[23])
        assertEquals(0x00.toByte(), enabled[24])

        val disabled = DesktopEyeCareDriver.encodeWindowsNightLightToggle(enabled, enable = false)
        assertNotNull(disabled)
        assertEquals(41, disabled.size)
        assertEquals(0x13.toByte(), disabled[18])
    }
}
