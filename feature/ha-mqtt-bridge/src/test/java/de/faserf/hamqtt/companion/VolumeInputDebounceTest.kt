package de.faserf.hamqtt.companion

import android.view.KeyEvent
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class VolumeInputDebounceTest {
    @Before
    fun setUp() {
        VolumeInputDebouncer.resetForTests()
    }

    @Test
    fun suppressesDuplicateVolumeStepWithinWindow() {
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_UP", nowMs = 1000L))
        assertFalse(VolumeInputDebouncer.shouldAllow("volume_up", nowMs = 1050L))
        assertFalse(VolumeInputDebouncer.shouldAllow("24", nowMs = 1219L))
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_UP", nowMs = 1220L))
    }

    @Test
    fun tracksVolumeUpAndDownIndependentlyAndAllowsNavKeys() {
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_UP", nowMs = 2000L))
        assertTrue(VolumeInputDebouncer.shouldAllow("VOLUME_DOWN", nowMs = 2020L))
        assertFalse(VolumeInputDebouncer.shouldAllow("25", nowMs = 2100L))
        assertTrue(VolumeInputDebouncer.shouldAllow("DPAD_LEFT", nowMs = 2025L))
        assertTrue(VolumeInputDebouncer.shouldAllow("DPAD_LEFT", nowMs = 2030L))
    }

    @Test
    fun sharesOneDebounceBucketAcrossMuteAliases() {
        assertTrue(VolumeInputDebouncer.shouldAllow("MUTE", nowMs = 3000L))
        assertFalse(VolumeInputDebouncer.shouldAllow("VOLUME_MUTE", nowMs = 3080L))
        assertFalse(VolumeInputDebouncer.shouldAllow("UNMUTE", nowMs = 3150L))
        assertFalse(VolumeInputDebouncer.shouldAllow("164", nowMs = 3219L))
        assertTrue(VolumeInputDebouncer.shouldAllow("UNMUTE", nowMs = 3220L))
    }

    @Test
    fun consumesGhostHardwareVolumeDownAndMatchingUp() {
        // First physical press passes through (both down and up).
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_UP, isDown = true, repeatCount = 0, nowMs = 4000L))
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_UP, isDown = false, repeatCount = 0, nowMs = 4040L))

        // Duplicate ghost press within 220ms is consumed along with its matching ACTION_UP.
        assertTrue(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_UP, isDown = true, repeatCount = 0, nowMs = 4120L))
        assertTrue(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_UP, isDown = false, repeatCount = 0, nowMs = 4150L))

        // Subsequent legitimate press after window expires passes through.
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_UP, isDown = true, repeatCount = 0, nowMs = 4230L))
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_UP, isDown = false, repeatCount = 0, nowMs = 4260L))
    }

    @Test
    fun neverConsumesContinuousHoldOrNonVolumeHardwareKeys() {
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_DOWN, isDown = true, repeatCount = 0, nowMs = 5000L))
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_DOWN, isDown = true, repeatCount = 1, nowMs = 5060L))
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_DOWN, isDown = true, repeatCount = 2, nowMs = 5120L))
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_VOLUME_DOWN, isDown = false, repeatCount = 0, nowMs = 5150L))
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_UP, isDown = true, repeatCount = 0, nowMs = 5160L))
        assertFalse(VolumeInputDebouncer.shouldConsumeHardwareKey(KeyEvent.KEYCODE_DPAD_UP, isDown = true, repeatCount = 0, nowMs = 5170L))
    }
}
