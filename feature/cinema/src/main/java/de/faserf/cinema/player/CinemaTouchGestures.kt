// SPDX-License-Identifier: GPL-3.0-only
// Unified touch gesture state machine for Cinema phone/tablet player; see THIRD_PARTY_NOTICES.md.
package de.faserf.cinema.player

import kotlin.math.abs

/**
 * Pure-Kotlin state machine replacing multiple uncoordinated `pointerInput` blocks so
 * pinch-to-zoom, two-finger tap, edge vertical volume/brightness drags, horizontal scrub,
 * double-tap seek, hold-to-boost (2x), and instant single-tap never fight each other.
 */
class CinemaTouchGestures(
    private val touchSlopPx: Float = 18f,
    private val doubleTapWindowMs: Long = 280L,
    private val longPressMs: Long = 450L,
    private val holdUnlockMs: Long = 900L,
) {
    enum class Mode { IDLE, PENDING, HORIZONTAL_SCRUB, VERTICAL_LEFT, VERTICAL_RIGHT, PINCH, TWO_FINGER_TAP, BOOST }

    sealed interface Action {
        data object ToggleOsd : Action
        data object TogglePlayPause : Action
        data class DoubleTapSeek(val forward: Boolean) : Action
        data class ScrubPreview(val positionMs: Long) : Action
        data class ScrubCommit(val positionMs: Long) : Action
        data object ScrubCancel : Action
        data class AdjustBrightness(val level: Float) : Action
        data class AdjustVolume(val fraction: Float) : Action
        data class Zoom(val percent: Int) : Action
        data class BoostSpeed(val active: Boolean) : Action
        data class HoldUnlockProgress(val progress: Float) : Action
        data object Unlocked : Action
        data object ClearBanner : Action
    }

    var mode: Mode = Mode.IDLE
        private set
    private var startX = 0f
    private var startY = 0f
    private var startMs = 0L
    private var lastTapUpMs = -10_000L
    private var lastTapX = 0f
    private var scrubStartMs = 0L
    private var scrubTargetMs = 0L
    private var baselineBrightness = 0.5f
    private var baselineVolume = 0.5f
    private var baselineZoom = 100
    private var lastPinchDist = 0f
    private var twoFingerMoved = false
    private var multiTouchOccurred = false

    fun onDown(
        x: Float,
        y: Float,
        nowMs: Long,
        currentPosMs: Long,
        currentBrightness: Float,
        currentVolumeFraction: Float,
        currentZoomPercent: Int,
        screenLocked: Boolean,
    ): List<Action> {
        startX = x; startY = y; startMs = nowMs
        scrubStartMs = currentPosMs; scrubTargetMs = currentPosMs
        baselineBrightness = currentBrightness
        baselineVolume = currentVolumeFraction
        baselineZoom = currentZoomPercent
        twoFingerMoved = false
        multiTouchOccurred = false
        mode = if (screenLocked) Mode.IDLE else Mode.PENDING
        return emptyList()
    }

    fun onTwoFingerDown(distancePx: Float, currentZoomPercent: Int, screenLocked: Boolean): List<Action> {
        multiTouchOccurred = true
        if (screenLocked) return listOf(Action.HoldUnlockProgress(0f))
        lastPinchDist = distancePx.coerceAtLeast(1f)
        baselineZoom = currentZoomPercent
        twoFingerMoved = false
        mode = Mode.TWO_FINGER_TAP
        return emptyList()
    }

    fun onTwoFingerMove(distancePx: Float, touchGesturesEnabled: Boolean, screenLocked: Boolean): List<Action> {
        if (screenLocked || !touchGesturesEnabled || lastPinchDist <= 0f) return emptyList()
        val ratio = distancePx / lastPinchDist
        if (abs(ratio - 1f) > 0.06f || mode == Mode.PINCH) {
            twoFingerMoved = true
            mode = Mode.PINCH
            val next = CinemaPlayerStateLogic.clampZoomPercent((baselineZoom * ratio).toInt())
            return listOf(Action.Zoom(next))
        }
        return emptyList()
    }

    fun onMove(
        x: Float,
        y: Float,
        widthPx: Float,
        heightPx: Float,
        durationMs: Long,
        isLive: Boolean,
        touchGesturesEnabled: Boolean,
        screenLocked: Boolean,
    ): List<Action> {
        if (screenLocked || !touchGesturesEnabled || multiTouchOccurred) return emptyList()
        val dx = x - startX
        val dy = y - startY
        if (mode == Mode.PENDING) {
            if (abs(dx) < touchSlopPx && abs(dy) < touchSlopPx) return emptyList()
            mode = when {
                abs(dx) > abs(dy) && !isLive && durationMs > 0L -> Mode.HORIZONTAL_SCRUB
                startX < widthPx / 2f -> Mode.VERTICAL_LEFT
                else -> Mode.VERTICAL_RIGHT
            }
        }
        return when (mode) {
            Mode.HORIZONTAL_SCRUB -> {
                scrubTargetMs = (scrubStartMs + (dx * 120f).toLong()).coerceIn(0L, durationMs)
                listOf(Action.ScrubPreview(scrubTargetMs))
            }
            Mode.VERTICAL_LEFT -> {
                val delta = -dy / heightPx.coerceAtLeast(1f)
                listOf(Action.AdjustBrightness((baselineBrightness + delta).coerceIn(0.05f, 1.0f)))
            }
            Mode.VERTICAL_RIGHT -> {
                val delta = (-dy / heightPx.coerceAtLeast(1f)) * 1.25f
                listOf(Action.AdjustVolume((baselineVolume + delta).coerceIn(0f, 1f)))
            }
            else -> emptyList()
        }
    }

    fun onLongPressTick(nowMs: Long, isLive: Boolean, screenLocked: Boolean): List<Action> {
        val elapsed = nowMs - startMs
        if (screenLocked) {
            if (multiTouchOccurred) return listOf(Action.HoldUnlockProgress(0f))
            val prog = (elapsed.toFloat() / holdUnlockMs.toFloat()).coerceIn(0f, 1f)
            return if (prog >= 1f) listOf(Action.HoldUnlockProgress(1f), Action.Unlocked) else listOf(Action.HoldUnlockProgress(prog))
        }
        if (mode == Mode.PENDING && !isLive && !multiTouchOccurred && elapsed >= longPressMs) {
            mode = Mode.BOOST
            return listOf(Action.BoostSpeed(true))
        }
        return emptyList()
    }

    fun onUp(
        x: Float,
        nowMs: Long,
        widthPx: Float,
        doubleTapSeekEnabled: Boolean,
        screenLocked: Boolean,
    ): List<Action> {
        val prev = mode
        mode = Mode.IDLE
        if (screenLocked) return listOf(Action.HoldUnlockProgress(0f))
        return when (prev) {
            Mode.BOOST -> listOf(Action.BoostSpeed(false), Action.ClearBanner)
            Mode.HORIZONTAL_SCRUB -> listOf(Action.ScrubCommit(scrubTargetMs), Action.ClearBanner)
            Mode.VERTICAL_LEFT, Mode.VERTICAL_RIGHT, Mode.PINCH -> listOf(Action.ClearBanner)
            Mode.TWO_FINGER_TAP -> if (!twoFingerMoved) listOf(Action.TogglePlayPause) else listOf(Action.ClearBanner)
            Mode.PENDING -> {
                val inEdgeZone = doubleTapSeekEnabled && (x < widthPx * 0.35f || x > widthPx * 0.65f)
                if (inEdgeZone && nowMs - lastTapUpMs <= doubleTapWindowMs && abs(x - lastTapX) < widthPx * 0.3f) {
                    lastTapUpMs = -10_000L
                    listOf(Action.DoubleTapSeek(forward = x > widthPx / 2f))
                } else {
                    lastTapUpMs = nowMs
                    lastTapX = x
                    listOf(Action.ToggleOsd)
                }
            }
            Mode.IDLE -> emptyList()
        }
    }

    fun onCancel(): List<Action> {
        val prev = mode
        mode = Mode.IDLE
        return when (prev) {
            Mode.HORIZONTAL_SCRUB -> listOf(Action.ScrubCancel, Action.ClearBanner)
            Mode.BOOST -> listOf(Action.BoostSpeed(false), Action.ClearBanner)
            else -> listOf(Action.ClearBanner, Action.HoldUnlockProgress(0f))
        }
    }
}
