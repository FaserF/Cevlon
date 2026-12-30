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

    @Test
    fun watchTogetherApplyToHandlesNanTempoAndSpeedOverflow() {
        val speeds = mutableListOf<Double>()
        val seeks = mutableListOf<Long>()
        val resets = mutableListOf<Long>()

        WatchTogetherSyncDecision(SyncCorrectionKind.NONE, 10_000L, Float.NaN).applyTo(
            localPositionMs = 10_000L, isPaused = false, baseSpeed = 1.25,
            seekToMs = { seeks += it }, setTempSpeed = { speeds += it }, scheduleSpeedReset = { resets += it },
        )
        assertEquals(listOf(1.25), speeds)
        assertTrue(seeks.isEmpty())

        WatchTogetherSyncDecision(SyncCorrectionKind.HARD_SEEK, 42_000L, Float.NaN).applyTo(
            localPositionMs = 10_000L, isPaused = false, baseSpeed = 1.5,
            seekToMs = { seeks += it }, setTempSpeed = { speeds += it }, scheduleSpeedReset = { resets += it },
        )
        assertEquals(1.5, speeds.last(), 1e-9)
        assertEquals(42_000L, seeks.last())

        WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, 10_500L, Float.NaN).applyTo(
            localPositionMs = 10_000L, isPaused = true, baseSpeed = 1.1,
            seekToMs = { seeks += it }, setTempSpeed = { speeds += it }, scheduleSpeedReset = { resets += it },
        )
        assertEquals(1.1, speeds.last(), 1e-9)
        assertEquals(10_500L, seeks.last())

        speeds.clear(); seeks.clear(); resets.clear()
        WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, 10_500L, Float.NaN).applyTo(
            localPositionMs = 10_000L, isPaused = false, baseSpeed = 1.1,
            seekToMs = { seeks += it }, setTempSpeed = { speeds += it }, scheduleSpeedReset = { resets += it },
        )
        assertEquals(listOf(1.1), speeds)
        assertTrue(seeks.isEmpty())
        assertTrue(resets.isEmpty())

        val negRatio = WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, 10_500L, -0.9f)
        assertNull(negRatio.catchupDurationMs(10_000L, baseSpeed = 1.0))
        assertNull(negRatio.catchupDurationMs(10_000L, baseSpeed = Double.MAX_VALUE * 0.6))

        speeds.clear(); seeks.clear(); resets.clear()
        WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, 10_500L, 0.4f).applyTo(
            localPositionMs = 10_000L, isPaused = false, baseSpeed = Double.MIN_VALUE,
            seekToMs = { seeks += it }, setTempSpeed = { speeds += it }, scheduleSpeedReset = { resets += it },
        )
        assertEquals(listOf(Double.MIN_VALUE), speeds)
        assertTrue(resets.isEmpty())

        val overflow = WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, 10_500L, 1.05f)
        assertNull(overflow.catchupDurationMs(10_000L, baseSpeed = Double.MAX_VALUE))
        overflow.applyTo(
            localPositionMs = 10_000L, isPaused = false, baseSpeed = Double.MAX_VALUE,
            seekToMs = { seeks += it }, setTempSpeed = { speeds += it }, scheduleSpeedReset = { resets += it },
        )
        assertEquals(Double.MAX_VALUE, speeds.last(), 0.0)
        assertTrue(resets.isEmpty())

        speeds.clear(); seeks.clear(); resets.clear()
        WatchTogetherSyncDecision(SyncCorrectionKind.TEMPO_CATCHUP, 10_500L, 1.0005f).applyTo(
            localPositionMs = 10_000L, isPaused = false, baseSpeed = 1.0,
            seekToMs = { seeks += it }, setTempSpeed = { speeds += it }, scheduleSpeedReset = { resets += it },
        )
        assertEquals(listOf(1.0), speeds)
        assertTrue(seeks.isEmpty())
        assertTrue(resets.isEmpty())
    }
}
