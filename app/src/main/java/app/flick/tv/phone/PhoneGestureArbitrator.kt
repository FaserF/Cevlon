// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import kotlin.math.abs
import kotlin.math.hypot

/** Axis-lock state resolved once per touch sequence so horizontal & vertical gestures never fight. */
enum class GestureAxisLock {
    UNDECIDED,
    HORIZONTAL,
    VERTICAL_UP,
    VERTICAL_DOWN,
}

/** Density-independent gesture tuning parameters for a [PhoneGestureSensitivity] preset. */
data class PhoneGestureSpec(
    val minSlopDp: Float,
    val verticalDomRatio: Float,
    val horizontalLockRatio: Float,
    val swipeDownDistanceDp: Float,
    val swipeDownFlickDpPerSec: Float,
    val swipeDownMinFlickDistanceDp: Float,
    val drawerFlickDpPerSec: Float,
    val twoFingerDownDp: Float,
    val dockQuickSwitchDp: Float,
    val oneHandPullDownDp: Float,
    val iconSwipeUpDp: Float,
)

/**
 * Pure-JVM gesture arbitration engine replacing fragile raw-pixel thresholds across
 * Home, Minus-One, Dock quick-switch, One-Hand pull-down, and Icon/Folder swipe-up.
 */
object PhoneGestureArbitrator {
    private const val SWIPE_DOWN_CANCEL_UP_DP_PER_SEC = -80f

    private val HIGH_SPEC = PhoneGestureSpec(
        minSlopDp = 12f,
        verticalDomRatio = 1.55f,
        horizontalLockRatio = 0.95f,
        swipeDownDistanceDp = 72f,
        swipeDownFlickDpPerSec = 520f,
        swipeDownMinFlickDistanceDp = 36f,
        drawerFlickDpPerSec = 220f,
        twoFingerDownDp = 38f,
        dockQuickSwitchDp = 44f,
        oneHandPullDownDp = 32f,
        iconSwipeUpDp = 36f,
    )

    private val BALANCED_SPEC = PhoneGestureSpec(
        minSlopDp = 16f,
        verticalDomRatio = 1.80f,
        horizontalLockRatio = 0.90f,
        swipeDownDistanceDp = 96f,
        swipeDownFlickDpPerSec = 680f,
        swipeDownMinFlickDistanceDp = 48f,
        drawerFlickDpPerSec = 260f,
        twoFingerDownDp = 48f,
        dockQuickSwitchDp = 52f,
        oneHandPullDownDp = 40f,
        iconSwipeUpDp = 42f,
    )

    private val LOW_SPEC = PhoneGestureSpec(
        minSlopDp = 22f,
        verticalDomRatio = 2.15f,
        horizontalLockRatio = 0.80f,
        swipeDownDistanceDp = 128f,
        swipeDownFlickDpPerSec = 880f,
        swipeDownMinFlickDistanceDp = 64f,
        drawerFlickDpPerSec = 320f,
        twoFingerDownDp = 64f,
        dockQuickSwitchDp = 64f,
        oneHandPullDownDp = 52f,
        iconSwipeUpDp = 52f,
    )

    fun specFor(sensitivity: PhoneGestureSensitivity): PhoneGestureSpec = when (sensitivity) {
        PhoneGestureSensitivity.HIGH -> HIGH_SPEC
        PhoneGestureSensitivity.BALANCED -> BALANCED_SPEC
        PhoneGestureSensitivity.LOW -> LOW_SPEC
    }

    /**
     * Resolves an explicit one-shot axis lock after movement exceeds [slopPx] with zero diagonal dead zone.
     * Clearly vertical swipes (`ay >= ax * 1.15f`) lock vertical; curved horizontal thumb swipes lock [GestureAxisLock.HORIZONTAL].
     */
    fun resolveAxisLock(
        totalDx: Float,
        totalDy: Float,
        slopPx: Float,
        spec: PhoneGestureSpec,
    ): GestureAxisLock {
        val safeSlop = slopPx.coerceAtLeast(1f)
        if (hypot(totalDx, totalDy) < safeSlop) return GestureAxisLock.UNDECIDED
        val ax = abs(totalDx)
        val ay = abs(totalDy)
        return when {
            totalDy < 0f && ay >= ax * 1.15f -> GestureAxisLock.VERTICAL_UP
            totalDy > 0f && ay >= ax * spec.verticalDomRatio -> GestureAxisLock.VERTICAL_DOWN
            else -> GestureAxisLock.HORIZONTAL
        }
    }

    /**
     * Pixel Launcher / Lawnchair-style downward shade trigger:
     * - While dragging (`isReleased = false`), requires full deliberate [PhoneGestureSpec.swipeDownDistanceDp].
     * - On release (`isReleased = true`), also accepts a fast downward flick after [PhoneGestureSpec.swipeDownMinFlickDistanceDp].
     * - Any meaningful upward reversal cancels the gesture.
     */
    fun shouldFireSwipeDown(
        totalDy: Float,
        velocityYPxPerSec: Float,
        spec: PhoneGestureSpec,
        density: Float,
        isReleased: Boolean = true,
    ): Boolean {
        val safeDensity = density.takeIf { it > 0f } ?: 1f
        if (totalDy <= 0f) return false
        if (velocityYPxPerSec < SWIPE_DOWN_CANCEL_UP_DP_PER_SEC * safeDensity) return false
        val minDistPx = spec.swipeDownDistanceDp * safeDensity
        if (totalDy >= minDistPx) return true
        if (!isReleased) return false
        val minFlickDistPx = spec.swipeDownMinFlickDistanceDp * safeDensity
        val minFlickPx = spec.swipeDownFlickDpPerSec * safeDensity
        return totalDy >= minFlickDistPx && velocityYPxPerSec >= minFlickPx
    }

    /** Returns true when a two-finger pull-down exceeds the density-independent threshold. */
    fun shouldFireTwoFingerDown(
        avgDy: Float,
        spec: PhoneGestureSpec,
        density: Float,
    ): Boolean {
        val safeDensity = density.takeIf { it > 0f } ?: 1f
        return avgDy >= spec.twoFingerDownDp * safeDensity
    }

    /** Returns true when dock quick-switch movement is strictly horizontal rather than vertical Recents/reachability. */
    fun shouldLockDockHorizontal(
        totalDx: Float,
        totalDy: Float,
        spec: PhoneGestureSpec,
    ): Boolean = abs(totalDx) >= abs(totalDy) * spec.horizontalLockRatio.coerceAtLeast(0.85f)
}
