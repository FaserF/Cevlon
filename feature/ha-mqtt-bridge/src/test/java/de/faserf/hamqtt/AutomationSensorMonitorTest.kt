// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import de.faserf.automation.SensorGestureKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutomationSensorMonitorTest {

    @Test
    fun resolveEffectiveKindsDropsShakeWhenOptInOffScreenOffOrLocked() {
        val kinds = setOf(SensorGestureKind.SHAKE, SensorGestureKind.FACE_DOWN)
        assertEquals(
            setOf(SensorGestureKind.FACE_DOWN),
            SensorGestureEvaluator.resolveEffectiveSensorKinds(
                ruleKinds = kinds,
                shakeOptInEnabled = false,
                isScreenInteractive = true,
                isKeyguardLocked = false,
            ),
        )
        assertEquals(
            setOf(SensorGestureKind.FACE_DOWN),
            SensorGestureEvaluator.resolveEffectiveSensorKinds(
                ruleKinds = kinds,
                shakeOptInEnabled = true,
                isScreenInteractive = false,
                isKeyguardLocked = false,
            ),
        )
        assertEquals(
            setOf(SensorGestureKind.FACE_DOWN),
            SensorGestureEvaluator.resolveEffectiveSensorKinds(
                ruleKinds = kinds,
                shakeOptInEnabled = true,
                isScreenInteractive = true,
                isKeyguardLocked = true,
            ),
        )
        assertEquals(
            kinds,
            SensorGestureEvaluator.resolveEffectiveSensorKinds(
                ruleKinds = kinds,
                shakeOptInEnabled = true,
                isScreenInteractive = true,
                isKeyguardLocked = false,
            ),
        )
        // Shake-only rule registers zero sensors when opt-in is off
        assertTrue(
            SensorGestureEvaluator.resolveEffectiveSensorKinds(
                ruleKinds = setOf(SensorGestureKind.SHAKE),
                shakeOptInEnabled = false,
                isScreenInteractive = true,
                isKeyguardLocked = false,
            ).isEmpty(),
        )
    }

    @Test
    fun shakeRequiresDoublePeakOptInUnlockedScreenOnAndCooldown() {
        val eval = SensorGestureEvaluator()
        val kinds = setOf(SensorGestureKind.SHAKE)

        // Single spike does not fire
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 1_000L, kinds, true, true, false, 12f).isEmpty())
        // Second spike too close (< 120 ms) does not fire
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 1_050L, kinds, true, true, false, 12f).isEmpty())
        // Second spike within 650 ms window and >= 120 ms gap fires once
        val fired = eval.onAccelerometer(25f, 0f, 0f, 1_250L, kinds, true, true, false, 12f)
        assertEquals(1, fired.size)
        assertEquals(SensorGestureKind.SHAKE, fired.first().first)

        // Peaks inside 3 s cooldown suppressed
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 2_000L, kinds, true, true, false, 12f).isEmpty())
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 2_250L, kinds, true, true, false, 12f).isEmpty())

        // Opt-in false or lockscreen blocks shake even after cooldown
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 5_000L, kinds, false, true, false, 12f).isEmpty())
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 5_200L, kinds, false, true, false, 12f).isEmpty())
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 6_000L, kinds, true, true, true, 12f).isEmpty())
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 6_200L, kinds, true, true, true, 12f).isEmpty())
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 7_000L, kinds, true, false, false, 12f).isEmpty())
        assertTrue(eval.onAccelerometer(25f, 0f, 0f, 7_200L, kinds, true, false, false, 12f).isEmpty())

        // Respects rule threshold floor (> 12f)
        assertTrue(eval.onAccelerometer(23f, 0f, 0f, 9_000L, kinds, true, true, false, 18f).isEmpty())
        assertTrue(eval.onAccelerometer(23f, 0f, 0f, 9_200L, kinds, true, true, false, 18f).isEmpty())
    }

    @Test
    fun faceDownProximityAndLightAreEdgeTriggeredWithHysteresis() {
        val eval = SensorGestureEvaluator()
        val fdKinds = setOf(SensorGestureKind.FACE_DOWN)

        // Already face-down at startup does not fire before seeing face-up
        assertTrue(eval.onAccelerometer(0f, 0f, -9.5f, 1_000L, fdKinds, false, true, false, 12f).isEmpty())
        // Face-up arms evaluator
        assertTrue(eval.onAccelerometer(0f, 0f, 9.5f, 1_200L, fdKinds, false, true, false, 12f).isEmpty())
        // Flip face-down fires once
        assertEquals(1, eval.onAccelerometer(0f, 0f, -9.5f, 1_500L, fdKinds, false, true, false, 12f).size)
        // Continuous face-down samples do NOT spam
        assertTrue(eval.onAccelerometer(0f, 0f, -9.6f, 2_000L, fdKinds, false, true, false, 12f).isEmpty())
        assertTrue(eval.onAccelerometer(0f, 0f, -9.6f, 8_000L, fdKinds, false, true, false, 12f).isEmpty())
        // Lift & flip again after cooldown fires once more
        assertTrue(eval.onAccelerometer(0f, 0f, 0f, 8_100L, fdKinds, false, true, false, 12f).isEmpty())
        assertEquals(1, eval.onAccelerometer(0f, 0f, -9.2f, 8_300L, fdKinds, false, true, false, 12f).size)

        // Proximity edge trigger
        assertNull(eval.onProximity(0.5f, 1_000L))
        assertNull(eval.onProximity(5.0f, 1_200L))
        assertNotNull(eval.onProximity(0.2f, 1_400L))
        assertNull(eval.onProximity(0.1f, 2_000L))
        assertNull(eval.onProximity(5.0f, 5_000L))
        assertNotNull(eval.onProximity(0.0f, 5_100L))

        // Light hysteresis: threshold = 20 -> rearm at >= 29 lux (20 * 1.2 + 5)
        assertNull(eval.onLight(10f, 1_000L, 20f))
        assertNull(eval.onLight(50f, 1_500L, 20f))
        assertNotNull(eval.onLight(10f, 2_000L, 20f))
        assertNull(eval.onLight(25f, 15_000L, 20f)) // below rearm threshold 29
        assertNull(eval.onLight(10f, 16_000L, 20f)) // still disarmed
        assertNull(eval.onLight(35f, 17_000L, 20f)) // re-armed
        assertNotNull(eval.onLight(15f, 17_500L, 20f))
    }
}
