// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class DpadInputDebouncerTest {
    @Before
    fun setUp() {
        DpadInputDebouncer.resetForTests()
    }

    @Test
    fun suppressesGhostDuplicateTapWithin220msAndMatchingUp() {
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 0, eventTimeMs = 1000L, nowMs = 5000L))
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = false, repeatCount = 0, eventTimeMs = 1030L, nowMs = 5030L))

        assertTrue(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 0, eventTimeMs = 1120L, nowMs = 5120L))
        assertTrue(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = false, repeatCount = 0, eventTimeMs = 1150L, nowMs = 5150L))

        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 0, eventTimeMs = 1225L, nowMs = 5225L))
    }

    @Test
    fun suppressesBurstDeliveredAfterUiStallUsingHardwareEventTime() {
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_UP, isDown = true, repeatCount = 0, eventTimeMs = 1000L, nowMs = 5000L))
        // Wall clock jumped +600ms due to GC stall, but hardware eventTime was only +45ms later -> suppress!
        assertTrue(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_UP, isDown = true, repeatCount = 0, eventTimeMs = 1045L, nowMs = 5600L))
        assertTrue(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_UP, isDown = false, repeatCount = 0, eventTimeMs = 1070L, nowMs = 5620L))
    }

    @Test
    fun throttlesHeldDirectionalRepeatsTo200ms() {
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 0, eventTimeMs = 2000L, nowMs = 6000L))
        assertTrue(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 1, eventTimeMs = 2050L, nowMs = 6050L))
        assertTrue(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 2, eventTimeMs = 2199L, nowMs = 6199L))
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 3, eventTimeMs = 2200L, nowMs = 6200L))
    }

    @Test
    fun tracksDirectionsIndependentlyAndDebouncesCenterAliases() {
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_DOWN, isDown = true, repeatCount = 0, eventTimeMs = 3000L, nowMs = 7000L))
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_RIGHT, isDown = true, repeatCount = 0, eventTimeMs = 3020L, nowMs = 7020L))
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_CENTER, isDown = true, repeatCount = 0, eventTimeMs = 3040L, nowMs = 7040L))
        assertTrue(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_ENTER, isDown = true, repeatCount = 0, eventTimeMs = 3150L, nowMs = 7150L))
        assertFalse(DpadInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_BACK, isDown = true, repeatCount = 0, eventTimeMs = 3050L, nowMs = 7050L))
    }
}
