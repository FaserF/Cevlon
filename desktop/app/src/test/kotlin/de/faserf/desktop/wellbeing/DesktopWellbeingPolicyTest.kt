// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.wellbeing

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DesktopWellbeingPolicyTest {
    @Test
    fun nativeToastSuppressesDuplicateOverlayAndFallsBackOnlyWhenCriticalFails() {
        assertFalse(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = true, isCritical = false))
        assertFalse(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = true, isCritical = true))
        assertFalse(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = false, isCritical = false))
        assertTrue(DesktopWellbeingCoordinator.shouldShowDesktopOverlay(nativeDelivered = false, isCritical = true))
    }
}
