// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneGestureArbitratorTest {

    private val balanced = PhoneGestureArbitrator.specFor(PhoneGestureSensitivity.BALANCED)
    private val high = PhoneGestureArbitrator.specFor(PhoneGestureSensitivity.HIGH)
    private val low = PhoneGestureArbitrator.specFor(PhoneGestureSensitivity.LOW)

    @Test
    fun jitterBelowSlopStaysUndecided() {
        assertEquals(
            GestureAxisLock.UNDECIDED,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = 8f, totalDy = 12f, slopPx = 44f, spec = balanced),
        )
    }

    @Test
    fun curvedHorizontalThumbSwipeLocksHorizontalAndNeverVertical() {
        // ~35° diagonal swipe (dx=100, dy=70) must lock HORIZONTAL for HorizontalPager
        assertEquals(
            GestureAxisLock.HORIZONTAL,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = 100f, totalDy = 70f, slopPx = 40f, spec = balanced),
        )
        assertEquals(
            GestureAxisLock.HORIZONTAL,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = -100f, totalDy = -75f, slopPx = 40f, spec = balanced),
        )
        // ~48° diagonal (dx=70, dy=77) has zero dead zone and locks cleanly HORIZONTAL
        assertEquals(
            GestureAxisLock.HORIZONTAL,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = 70f, totalDy = 77f, slopPx = 40f, spec = balanced),
        )
        // Steeper upward thumb swipe (dx=50, dy=-80) locks reliably VERTICAL_UP
        assertEquals(
            GestureAxisLock.VERTICAL_UP,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = 50f, totalDy = -80f, slopPx = 40f, spec = balanced),
        )
    }

    @Test
    fun crispVerticalSwipesLockToCorrectDirection() {
        assertEquals(
            GestureAxisLock.VERTICAL_UP,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = 12f, totalDy = -90f, slopPx = 40f, spec = balanced),
        )
        assertEquals(
            GestureAxisLock.VERTICAL_DOWN,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = -15f, totalDy = 90f, slopPx = 40f, spec = balanced),
        )
        // One-handed diagonal downward thumb swipe (dx=50, dy=75 -> 1.50 >= 1.30) locks VERTICAL_DOWN
        assertEquals(
            GestureAxisLock.VERTICAL_DOWN,
            PhoneGestureArbitrator.resolveAxisLock(totalDx = 50f, totalDy = 75f, slopPx = 40f, spec = balanced),
        )
    }

    @Test
    fun swipeDownRespectsDensityDistanceFlickAndUpwardReversal() {
        val density = 2.75f
        // Below BALANCED distance (76dp = 209px) and slow -> false
        assertFalse(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 150f, velocityYPxPerSec = 100f, spec = balanced, density = density))
        // Meets BALANCED deliberate pull distance (215px >= 209px) even mid-drag -> true
        assertTrue(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 215f, velocityYPxPerSec = 50f, spec = balanced, density = density, isReleased = false))
        // Velocity spike mid-drag before full distance must NOT trigger shade prematurely
        assertFalse(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 40f * density, velocityYPxPerSec = 580f * density, spec = balanced, density = density, isReleased = false))
        // Fast flick on release WITH sufficient travel (>= 36dp and >= 520dp/s) -> true
        assertTrue(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 40f * density, velocityYPxPerSec = 580f * density, spec = balanced, density = density, isReleased = true))
        // Fast flick with tiny micro-movement (< 36dp) -> false
        assertFalse(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 20f * density, velocityYPxPerSec = 900f * density, spec = balanced, density = density, isReleased = true))
        // Reversing upward cancels even after crossing distance
        assertFalse(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 320f, velocityYPxPerSec = -300f, spec = balanced, density = density))
        // HIGH is more sensitive than LOW at the same dp distance (70dp: HIGH=64dp true, LOW=104dp false)
        assertTrue(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 70f * density, velocityYPxPerSec = 0f, spec = high, density = density))
        assertFalse(PhoneGestureArbitrator.shouldFireSwipeDown(totalDy = 70f * density, velocityYPxPerSec = 0f, spec = low, density = density))
    }

    @Test
    fun twoFingerAndDockHorizontalRulesScaleProperly() {
        assertFalse(PhoneGestureArbitrator.shouldFireTwoFingerDown(avgDy = 30f * 3f, spec = balanced, density = 3f))
        assertTrue(PhoneGestureArbitrator.shouldFireTwoFingerDown(avgDy = 52f * 3f, spec = balanced, density = 3f))
        assertTrue(PhoneGestureArbitrator.shouldLockDockHorizontal(totalDx = 80f, totalDy = 40f, spec = balanced))
        assertFalse(PhoneGestureArbitrator.shouldLockDockHorizontal(totalDx = 30f, totalDy = 90f, spec = balanced))
    }
}
