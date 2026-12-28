// SPDX-License-Identifier: MIT
package app.flick.tv.notifications

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationFocusPolicyTest {

    @Test
    fun phoneUsesNativeNotificationsOnlyAndNeverStealsFocus() {
        assertFalse(NotificationController.shouldUseCustomOverlay(isTv = false, nativeDelivered = true, isCriticalEscalation = false))
        assertFalse(NotificationController.shouldUseCustomOverlay(isTv = false, nativeDelivered = true, isCriticalEscalation = true))
        assertFalse(NotificationController.shouldUseCustomOverlay(isTv = false, nativeDelivered = false, isCriticalEscalation = false))
        assertTrue(NotificationController.shouldUseCustomOverlay(isTv = false, nativeDelivered = false, isCriticalEscalation = true))

        assertTrue(
            NotificationController.shouldSuppressFocusSteal(
                isTv = false,
                inputFocused = false,
                isUrgent = true,
                hasCamera = true,
                persistent = true,
                requireAck = true,
            ),
        )
    }

    @Test
    fun tvKeepsInteractiveAutoFocusOnlyWhenNoTextInputAndAlertIsActionable() {
        assertTrue(NotificationController.shouldUseCustomOverlay(isTv = true, nativeDelivered = true, isCriticalEscalation = false))
        assertFalse(
            NotificationController.shouldSuppressFocusSteal(
                isTv = true,
                inputFocused = false,
                isUrgent = true,
                hasCamera = false,
                persistent = false,
                requireAck = false,
            ),
        )
        assertFalse(
            NotificationController.shouldSuppressFocusSteal(
                isTv = true,
                inputFocused = false,
                isUrgent = false,
                hasCamera = true,
                persistent = false,
                requireAck = false,
            ),
        )
        // Active IME / text input always suppresses focus stealing even on urgent TV alerts
        assertTrue(
            NotificationController.shouldSuppressFocusSteal(
                isTv = true,
                inputFocused = true,
                isUrgent = true,
                hasCamera = true,
                persistent = true,
                requireAck = true,
            ),
        )
        // Non-urgent non-camera non-persistent alerts never steal focus on TV either
        assertTrue(
            NotificationController.shouldSuppressFocusSteal(
                isTv = true,
                inputFocused = false,
                isUrgent = false,
                hasCamera = false,
                persistent = false,
                requireAck = false,
            ),
        )
    }
}
