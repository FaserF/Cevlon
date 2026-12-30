// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui.components

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Blocks empty-space taps and drag gestures from leaking to scrims, pagers, or buttons
 * underneath overlay cards and bottom sheets, without cancelling child `clickable` /
 * scrollable handlers on [PointerEventPass.Main] during sub-slop touch jitter.
 *
 * Unlike `Modifier.clickable(enabled = false) {}`, this genuinely intercepts unhandled
 * taps and post-slop drags while letting child controls win first.
 */
fun Modifier.blockUnderlyingTouches(): Modifier = this.pointerInput(Unit) {
    val touchSlop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Main)
        val startPos = down.position
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            for (change in event.changes) {
                if (change.isConsumed) continue
                if (change.changedToUpIgnoreConsumed()) {
                    change.consume()
                } else if ((change.position - startPos).getDistance() > touchSlop) {
                    change.consume()
                }
            }
            if (event.changes.none { it.pressed }) break
        }
    }
}
