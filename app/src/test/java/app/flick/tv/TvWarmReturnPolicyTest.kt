// SPDX-License-Identifier: MIT
package app.flick.tv

import android.content.ComponentCallbacks2
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvWarmReturnPolicyTest {
    @Test
    fun tvInteractiveStopUses20sGraceWindow() {
        assertEquals(20_000L, TvWarmReturnPolicy.teardownDelayMs(isTv = true, isInteractive = true))
        assertEquals(0L, TvWarmReturnPolicy.teardownDelayMs(isTv = true, isInteractive = false))
        assertEquals(0L, TvWarmReturnPolicy.teardownDelayMs(isTv = false, isInteractive = true))
    }

    @Test
    fun identifiesWarmReturnWithinGraceWindow() {
        assertFalse(TvWarmReturnPolicy.isWarmReturn(stoppedAtMs = 0L, nowMs = 5_000L))
        assertTrue(TvWarmReturnPolicy.isWarmReturn(stoppedAtMs = 1_000L, nowMs = 12_000L))
        assertTrue(TvWarmReturnPolicy.isWarmReturn(stoppedAtMs = 1_000L, nowMs = 20_999L))
        assertFalse(TvWarmReturnPolicy.isWarmReturn(stoppedAtMs = 1_000L, nowMs = 21_000L))
    }

    @Test
    fun tvKeepsActiveHomeBackdropAcrossTrimMemory() {
        assertFalse(TvWarmReturnPolicy.shouldClearActiveBackdropOnTrim(isTv = true, level = TRIM_MEMORY_COMPLETE_LEVEL, trimCompleteLevel = TRIM_MEMORY_COMPLETE_LEVEL))
        assertTrue(TvWarmReturnPolicy.shouldClearActiveBackdropOnTrim(isTv = false, level = TRIM_MEMORY_COMPLETE_LEVEL, trimCompleteLevel = TRIM_MEMORY_COMPLETE_LEVEL))
        assertFalse(TvWarmReturnPolicy.shouldClearActiveBackdropOnTrim(isTv = false, level = ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN, trimCompleteLevel = TRIM_MEMORY_COMPLETE_LEVEL))
    }

    private companion object {
        const val TRIM_MEMORY_COMPLETE_LEVEL = 80
    }
}
