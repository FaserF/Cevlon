// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PhoneDrawerHomeGestureGuardTest {
    private fun TestScope.createMotion() = PhoneDrawerMotion(
        scope = this,
        screenHeightPx = { 1000f },
    )

    @Test
    fun homeGesturesAllowedOnlyWhenDrawerIsIdleAndClosed() = runTest(StandardTestDispatcher()) {
        val motion = createMotion()
        assertTrue(motion.isClosedForHomeGestures())

        motion.snapDrag(-5f) // fraction = 0.005f, but isDragging = true
        assertFalse(motion.isClosedForHomeGestures())

        motion.snapDrag(-145f) // fraction = 0.15f
        assertFalse(motion.isClosedForHomeGestures())

        motion.progress.snapTo(0.5f)
        motion.resetIfPartial() // resets to 0f and clears isDragging
        testScheduler.advanceUntilIdle()
        assertTrue(motion.isClosedForHomeGestures())
    }

    @Test
    fun homeGesturesBlockedWhileDrawerIsPartiallyOrFullyOpen() = runTest(StandardTestDispatcher()) {
        val motion = createMotion()
        for (frac in listOf(0.03f, 0.15f, 0.5f, 0.95f, 1.0f)) {
            motion.progress.snapTo(frac)
            assertFalse("Expected home gestures blocked at fraction=$frac", motion.isClosedForHomeGestures())
        }
        motion.progress.snapTo(0.02f)
        assertTrue(motion.isClosedForHomeGestures())
    }

    @Test
    fun homeSwipeAbortsWhenFolderOrTileDragBecomesActive() {
        assertTrue(shouldAbortHomeSwipeForActiveDrag(canStartGesture = false, draggingDrawer = false))
        assertFalse(shouldAbortHomeSwipeForActiveDrag(canStartGesture = true, draggingDrawer = false))
        assertFalse(shouldAbortHomeSwipeForActiveDrag(canStartGesture = false, draggingDrawer = true))
    }
}
