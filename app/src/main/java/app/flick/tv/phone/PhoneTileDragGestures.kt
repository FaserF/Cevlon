// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import kotlin.math.abs

internal const val DRAG_TO_HOME_UP_PX = 72f
internal const val DRAG_TO_HOME_HORIZONTAL_PX = 85f

internal fun isOffsetOnOccupiedCell(
    offset: Offset,
    cellWPx: Float,
    cellHPx: Float,
    columns: Int,
    rows: Int,
    pageItems: List<PhoneGridItem>,
): Boolean {
    if (cellWPx <= 0f || cellHPx <= 0f || columns <= 0 || rows <= 0) return false
    val cx = (offset.x / cellWPx).toInt().coerceIn(0, columns - 1)
    val cy = (offset.y / cellHPx).toInt().coerceIn(0, rows - 1)
    return pageItems.any { item ->
        cx in item.cellX until (item.cellX + item.spanX) &&
            cy in item.cellY until (item.cellY + item.spanY)
    }
}

internal class DrawerDragToHomeTracker(
    private val onTriggered: () -> Unit,
) {
    private var accumX = 0f
    private var accumY = 0f
    private var triggered = false

    fun start() {
        accumX = 0f
        accumY = 0f
        triggered = false
    }

    fun move(delta: Offset) {
        if (triggered) return
        accumX += delta.x
        accumY += delta.y
        if (accumY < -DRAG_TO_HOME_UP_PX || abs(accumX) > DRAG_TO_HOME_HORIZONTAL_PX) {
            triggered = true
            onTriggered()
        }
    }

    fun end() {
        accumX = 0f
        accumY = 0f
        triggered = false
    }
}

/**
 * Single unified gesture handler eliminating contention between `detectTapGestures`
 * and `detectDragGesturesAfterLongPress`:
 * - Short tap fires [onTap]
 * - Moving past touch slop before long-press timeout yields without consuming (pager/scroll/swipe-up)
 * - Holding past long-press timeout fires [onLongPress]
 * - Continuing to move after long-press fires [onDragStart] / [onDragMove] / [onDragEnd]
 * - Lifting without moving keeps the long-press popup open
 */
@Composable
fun Modifier.phoneTilePointerGestures(
    key1: Any?,
    key2: Any?,
    enabled: Boolean = true,
    onPressedChange: (Boolean) -> Unit,
    onTap: () -> Unit,
    onLongPress: (() -> Unit)? = null,
    onDragStart: ((Offset) -> Unit)? = null,
    onDragMove: ((Offset) -> Unit)? = null,
    onDragEnd: (() -> Unit)? = null,
): Modifier {
    val curOnPressed by rememberUpdatedState(onPressedChange)
    val curOnTap by rememberUpdatedState(onTap)
    val curOnLongPress by rememberUpdatedState(onLongPress)
    val curOnDragStart by rememberUpdatedState(onDragStart)
    val curOnDragMove by rememberUpdatedState(onDragMove)
    val curOnDragEnd by rememberUpdatedState(onDragEnd)

    val hasLongPress = onLongPress != null
    val hasDrag = onDragStart != null && onDragMove != null && onDragEnd != null

    return this.pointerInput(key1, key2, enabled, hasLongPress, hasDrag) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val pointerId = down.id
            val downPos = down.position
            val touchSlop = viewConfiguration.touchSlop
            val longPressTimeout = viewConfiguration.longPressTimeoutMillis
            curOnPressed(true)

            var dragStarted = false
            var dragEnded = false
            var lastPos = downPos

            try {
                var releasedEarly = false
                var movedBeforeLongPress = false

                val timedOut = withTimeoutOrNull(longPressTimeout) {
                    while (true) {
                        val event = awaitPointerEvent()
                        val ch = event.changes.firstOrNull { it.id == pointerId }
                        if (ch == null) {
                            releasedEarly = true
                            break
                        }
                        lastPos = ch.position
                        if (!ch.pressed) {
                            releasedEarly = true
                            if (!ch.isConsumed && (ch.position - downPos).getDistance() <= touchSlop) {
                                curOnTap()
                            }
                            break
                        }
                        if (ch.isConsumed || (ch.position - downPos).getDistance() > touchSlop) {
                            movedBeforeLongPress = true
                            break
                        }
                    }
                    false
                } ?: true

                if (releasedEarly || movedBeforeLongPress || !timedOut) {
                    return@awaitEachGesture
                }

                // Long-press fired.
                if (hasLongPress) {
                    curOnLongPress?.invoke()
                }
                if (!hasDrag) {
                    // Drain remaining pointer events so child/release doesn't trigger stray tap.
                    while (true) {
                        val event = awaitPointerEvent()
                        val ch = event.changes.firstOrNull { it.id == pointerId } ?: break
                        if (!ch.pressed) {
                            ch.consume()
                            break
                        }
                    }
                    return@awaitEachGesture
                }

                val dragAnchor = lastPos
                val dragSlop = touchSlop * 0.75f
                while (true) {
                    val event = awaitPointerEvent()
                    val ch = event.changes.firstOrNull { it.id == pointerId }
                    if (ch == null || !ch.pressed) {
                        ch?.consume()
                        if (dragStarted) {
                            dragEnded = true
                            curOnDragEnd?.invoke()
                        }
                        break
                    }
                    if (!dragStarted) {
                        if ((ch.position - dragAnchor).getDistance() > dragSlop) {
                            dragStarted = true
                            ch.consume()
                            curOnDragStart?.invoke(dragAnchor)
                            curOnDragMove?.invoke(ch.position - dragAnchor)
                        }
                    } else {
                        val delta = ch.positionChange()
                        ch.consume()
                        curOnDragMove?.invoke(delta)
                    }
                }
            } finally {
                if (dragStarted && !dragEnded) {
                    curOnDragEnd?.invoke()
                }
                curOnPressed(false)
            }
        }
    }
}

/**
 * Observes pointer events on [PointerEventPass.Initial] so wrapping third-party clickable
 * cards (e.g. `UniversalTopHitCard`, `UniversalSearchResultRow`) gains reliable long-press
 * without breaking normal tap or scroll handling.
 */
@Composable
fun Modifier.longPressOverlayTrigger(
    key: Any?,
    enabled: Boolean,
    onLongPress: () -> Unit,
): Modifier {
    val curOnLongPress by rememberUpdatedState(onLongPress)
    return this.pointerInput(key, enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val pointerId = down.id
            val downPos = down.position
            val touchSlop = viewConfiguration.touchSlop
            val timeout = viewConfiguration.longPressTimeoutMillis

            val timedOut = withTimeoutOrNull(timeout) {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.changes.count { it.pressed } > 1) return@withTimeoutOrNull false
                    val ch = event.changes.firstOrNull { it.id == pointerId } ?: return@withTimeoutOrNull false
                    if (!ch.pressed) return@withTimeoutOrNull false
                    if ((ch.position - downPos).getDistance() > touchSlop) return@withTimeoutOrNull false
                }
                false
            } ?: true

            if (!timedOut) return@awaitEachGesture

            curOnLongPress()
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val ch = event.changes.firstOrNull { it.id == pointerId } ?: break
                ch.consume()
                if (!ch.pressed) break
            }
        }
    }
}
