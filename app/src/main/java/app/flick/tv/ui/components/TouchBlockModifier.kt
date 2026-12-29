// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.ui.components

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

/**
 * Consumes all pointer events (taps, drags, swipes) at the main pass so overlay cards,
 * bottom sheets, and modals never leak touches to pagers or buttons underneath.
 *
 * Unlike `Modifier.clickable(enabled = false) {}`, this genuinely intercepts touch events.
 */
fun Modifier.blockUnderlyingTouches(): Modifier = this.pointerInput(Unit) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            event.changes.forEach { it.consume() }
        }
    }
}
