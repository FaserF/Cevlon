// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundSocketGateTest {
    @Test
    fun disconnectsAfterGracePeriodAndReconnectsOnForeground() = runTest {
        var fg = 0
        var bg = 0
        val gate = ForegroundSocketGate(
            scope = backgroundScope,
            backgroundGraceMs = 15_000L,
            onEnterForeground = { fg++ },
            onEnterBackground = { bg++ },
        )

        gate.dispatchActivityStarted()
        gate.dispatchActivityStopped()
        advanceTimeBy(14_999L)
        runCurrent()
        assertEquals(0, bg)

        advanceTimeBy(2L)
        runCurrent()
        assertEquals(1, bg)

        gate.dispatchActivityStarted()
        runCurrent()
        assertEquals(1, fg)
    }

    @Test
    fun quickReturnCancelsPendingBackgroundDisconnect() = runTest {
        var fg = 0
        var bg = 0
        val gate = ForegroundSocketGate(
            scope = backgroundScope,
            backgroundGraceMs = 15_000L,
            onEnterForeground = { fg++ },
            onEnterBackground = { bg++ },
        )

        gate.dispatchActivityStarted()
        gate.dispatchActivityStopped()
        advanceTimeBy(5_000L)
        gate.dispatchActivityStarted()
        advanceTimeBy(20_000L)
        runCurrent()

        assertEquals(0, bg)
        assertEquals(0, fg)
    }

    @Test
    fun untrackedMainActivityStopDoesNotDisconnectActiveChildActivity() = runTest {
        var bg = 0
        val gate = ForegroundSocketGate(
            scope = backgroundScope,
            backgroundGraceMs = 15_000L,
            onEnterForeground = {},
            onEnterBackground = { bg++ },
        )

        gate.dispatchActivityStarted(2)
        gate.dispatchActivityStopped(1)
        advanceTimeBy(20_000L)
        runCurrent()

        assertEquals(0, bg)
    }
}
