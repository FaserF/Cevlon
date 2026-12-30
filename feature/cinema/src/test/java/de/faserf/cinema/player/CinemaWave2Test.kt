// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CinemaWave2Test {

    @Test
    fun touchGesturesDistinguishPinchFromTwoFingerTapAndEdgeDoubleTap() {
        val g = CinemaTouchGestures()
        // Pinch suppresses two-finger play/pause tap
        g.onTwoFingerDown(distancePx = 100f, currentZoomPercent = 100, screenLocked = false)
        val zoomActs = g.onTwoFingerMove(distancePx = 150f, touchGesturesEnabled = true, screenLocked = false)
        assertTrue(zoomActs.any { it is CinemaTouchGestures.Action.Zoom })
        val afterPinchUp = g.onUp(x = 500f, nowMs = 300L, widthPx = 1000f, doubleTapSeekEnabled = true, screenLocked = false)
        assertFalse(afterPinchUp.contains(CinemaTouchGestures.Action.TogglePlayPause))

        // Clean two-finger tap toggles play/pause
        g.onTwoFingerDown(distancePx = 100f, currentZoomPercent = 100, screenLocked = false)
        val tap2 = g.onUp(x = 500f, nowMs = 600L, widthPx = 1000f, doubleTapSeekEnabled = true, screenLocked = false)
        assertEquals(listOf(CinemaTouchGestures.Action.TogglePlayPause), tap2)

        // Edge double-tap seeks forward
        g.onDown(x = 850f, y = 400f, nowMs = 1000L, currentPosMs = 5000L, currentBrightness = 0.5f, currentVolumeFraction = 0.5f, currentZoomPercent = 100, screenLocked = false)
        g.onUp(x = 850f, nowMs = 1050L, widthPx = 1000f, doubleTapSeekEnabled = true, screenLocked = false)
        g.onDown(x = 860f, y = 400f, nowMs = 1180L, currentPosMs = 5000L, currentBrightness = 0.5f, currentVolumeFraction = 0.5f, currentZoomPercent = 100, screenLocked = false)
        val dt = g.onUp(x = 860f, nowMs = 1220L, widthPx = 1000f, doubleTapSeekEnabled = true, screenLocked = false)
        assertEquals(listOf(CinemaTouchGestures.Action.DoubleTapSeek(forward = true)), dt)
    }

    @Test
    fun touchGesturesRequireHoldToUnlockAndRejectMultiTouch() {
        val g = CinemaTouchGestures(holdUnlockMs = 900L)
        g.onDown(500f, 500f, nowMs = 0L, 0L, 0.5f, 0.5f, 100, screenLocked = true)
        assertFalse(g.onLongPressTick(400L, isLive = false, screenLocked = true).contains(CinemaTouchGestures.Action.Unlocked))
        assertTrue(g.onLongPressTick(950L, isLive = false, screenLocked = true).contains(CinemaTouchGestures.Action.Unlocked))

        // Multi-touch cancels unlock
        g.onDown(500f, 500f, nowMs = 1000L, 0L, 0.5f, 0.5f, 100, screenLocked = true)
        g.onTwoFingerDown(120f, 100, screenLocked = true)
        assertFalse(g.onLongPressTick(2500L, isLive = false, screenLocked = true).contains(CinemaTouchGestures.Action.Unlocked))
    }

    @Test
    fun seekBurstAcceleratesAndFlushesOnce() {
        val burst = CinemaSeekBurst(debounceMs = 800L)
        val p1 = burst.step(forward = true, repeatCount = 0, baseStepSeconds = 10, currentPosMs = 10_000L, durationMs = 600_000L, nowMs = 0L)
        assertEquals(20_000L, p1)
        val p2 = burst.step(forward = true, repeatCount = 6, baseStepSeconds = 10, currentPosMs = p1, durationMs = 600_000L, nowMs = 100L)
        assertEquals(50_000L, p2) // 3x acceleration
        assertFalse(burst.shouldFlush(500L))
        assertTrue(burst.shouldFlush(950L))
        assertEquals(50_000L, burst.flush())
        assertNull(burst.flush())
    }

    @Test
    fun scrubberClampsEndMarginThrottlesAndRevertsOnCancel() {
        val sc = CinemaScrubberState(liveSeekThrottleMs = 200L, endMarginMs = 5_000L)
        sc.begin(30_000L)
        val live1 = sc.update(targetMs = 99_000L, durationMs = 100_000L, nowMs = 250L)
        assertEquals(95_000L, live1) // clamped to duration - 5s
        assertNull(sc.update(targetMs = 40_000L, durationMs = 100_000L, nowMs = 300L))
        assertEquals(30_000L, sc.cancel())
    }

    @Test
    fun hdrScrimBoostsAlphaOverSdrAndPipClampsAspect() {
        val sdr = CinemaControlsScrim.alphas(hdr = false)
        val hdr = CinemaControlsScrim.alphas(hdr = true)
        assertTrue(hdr[0] > sdr[0])
        assertEquals(0f, hdr[3], 0.0001f)
        assertEquals(CinemaPictureInPicture.Companion.AspectPair(100, 239), CinemaPictureInPicture.clampAspectPair(100, 500))
        assertEquals(CinemaPictureInPicture.Companion.AspectPair(239, 100), CinemaPictureInPicture.clampAspectPair(500, 100))
        assertEquals(CinemaPictureInPicture.Companion.AspectPair(16, 9), CinemaPictureInPicture.clampAspectPair(0, 0))
    }
}
