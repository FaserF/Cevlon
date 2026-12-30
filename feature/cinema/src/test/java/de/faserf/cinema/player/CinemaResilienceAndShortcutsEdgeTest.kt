// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaResilienceAndShortcutsEdgeTest {
    @Test
    fun seekBurstAcceleratesClampsAndFlushes() {
        val burst = CinemaSeekBurst(debounceMs = 800L)
        assertNull(burst.flush())
        assertFalse(burst.shouldFlush(1_000L))

        val p1 = burst.step(forward = true, repeatCount = 0, baseStepSeconds = 10, currentPosMs = 5_000L, durationMs = 120_000L, nowMs = 100L)
        assertEquals(15_000L, p1)
        val p2 = burst.step(forward = true, repeatCount = 2, baseStepSeconds = 10, currentPosMs = 5_000L, durationMs = 120_000L, nowMs = 200L)
        assertEquals(35_000L, p2)
        val p3 = burst.step(forward = true, repeatCount = 12, baseStepSeconds = 10, currentPosMs = 5_000L, durationMs = 120_000L, nowMs = 300L)
        assertEquals(95_000L, p3)
        val clamped = burst.step(forward = true, repeatCount = 12, baseStepSeconds = 10, currentPosMs = 5_000L, durationMs = 120_000L, nowMs = 400L)
        assertEquals(120_000L, clamped)

        assertFalse(burst.shouldFlush(1_000L))
        assertTrue(burst.shouldFlush(1_200L))
        assertEquals(120_000L, burst.flush())
        assertNull(burst.flush())

        burst.step(forward = false, repeatCount = 0, baseStepSeconds = 10, currentPosMs = 2_000L, durationMs = 100_000L, nowMs = 2_000L)
        burst.cancel()
        assertFalse(burst.active)
        assertNull(burst.flush())
    }

    @Test
    fun scrubberThrottlesClampsNearEndAndRevertsOnCancel() {
        val sc = CinemaScrubberState(liveSeekThrottleMs = 200L, endMarginMs = 5_000L)
        sc.begin(12_000L)
        assertEquals(12_000L, sc.originMs)
        assertEquals(95_000L, sc.update(99_000L, durationMs = 100_000L, nowMs = 500L))
        assertNull(sc.update(50_000L, durationMs = 100_000L, nowMs = 600L))
        assertEquals(50_000L, sc.update(50_000L, durationMs = 100_000L, nowMs = 700L))
        assertEquals(50_000L, sc.commit())
        assertFalse(sc.dragging)

        sc.begin(20_000L)
        sc.update(40_000L, durationMs = 100_000L, nowMs = 1_000L)
        assertEquals(20_000L, sc.cancel())
        assertFalse(sc.dragging)
    }

    @Test
    fun shortcutMapIgnoresMalformedTokensAndDeduplicates() {
        val parsed = CinemaShortcutMap.deserialize("BAD;TOGGLE_STATS=85;UNKNOWN=12;PLAY_PAUSE=0;TOGGLE_OSD=-5")
        assertEquals(CinemaShortcutAction.TOGGLE_STATS, parsed.actionForKeyCode(CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE))
        assertNull(parsed.keyCodeFor(CinemaShortcutAction.PLAY_PAUSE))
        assertEquals(CinemaShortcutMap.KEYCODE_MENU, parsed.keyCodeFor(CinemaShortcutAction.TOGGLE_OSD))
        assertEquals("Key#999", CinemaShortcutMap.formatKeyLabel(999))
    }

    @Test
    fun spuriousEofAndHttp503WatchdogEnforceRecoveryLimits() {
        val bridge = CinemaPlayerResilienceBridge(onReloadAt = {}, onForceError = { _, _ -> })
        bridge.resetForNewItem()
        val first = bridge.classifyError("HTTP 503 Service Unavailable", isDirectPlay = true)
        assertTrue(first.offerTranscodeFallback)
        val second = bridge.classifyError("HTTP 503 Service Unavailable", isDirectPlay = true)
        assertFalse(second.offerTranscodeFallback)
    }
}
