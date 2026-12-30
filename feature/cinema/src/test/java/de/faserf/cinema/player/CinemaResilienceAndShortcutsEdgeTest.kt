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
        val parsed = CinemaShortcutMap.deserialize("BAD;TOGGLE_STATS=85;TOGGLE_OSD=85;UNKNOWN=12;PLAY_PAUSE=0;SEEK_FORWARD=-5")
        assertEquals(CinemaShortcutAction.TOGGLE_OSD, parsed.actionForKeyCode(CinemaShortcutMap.KEYCODE_MEDIA_PLAY_PAUSE))
        assertNull(parsed.keyCodeFor(CinemaShortcutAction.PLAY_PAUSE))
        assertNull(parsed.keyCodeFor(CinemaShortcutAction.TOGGLE_STATS))
        assertEquals(CinemaShortcutMap.KEYCODE_MEDIA_FAST_FORWARD, parsed.keyCodeFor(CinemaShortcutAction.SEEK_FORWARD))
        assertEquals("Key#999", CinemaShortcutMap.formatKeyLabel(999))
    }

    @Test
    fun spuriousEofAndHttp503WatchdogEnforceRecoveryLimits() {
        var reloadedAt: Long? = null
        val bridge = CinemaPlayerResilienceBridge(onReloadAt = { reloadedAt = it }, onForceError = { _, _ -> })
        bridge.resetForNewItem()
        val first = bridge.classifyError("HTTP 503 Service Unavailable", isDirectPlay = true)
        assertTrue(first.offerTranscodeFallback)
        val second = bridge.classifyError("HTTP 503 Service Unavailable", isDirectPlay = true)
        assertFalse(second.offerTranscodeFallback)

        val st = de.faserf.cinema.engine.mpv.EngineState(positionSeconds = 30.0, durationSeconds = 600.0, eof = true)
        assertTrue(bridge.handlePotentialSpuriousEof(st, isLive = false, isDirectPlay = true, isLocalFile = false))
        assertEquals(30_000L, reloadedAt)
    }
}
