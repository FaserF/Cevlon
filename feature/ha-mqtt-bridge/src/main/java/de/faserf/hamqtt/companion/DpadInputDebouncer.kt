// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import android.view.KeyEvent
import java.util.concurrent.ConcurrentHashMap

/**
 * Prevents intermittent ghost double-clicks and 2-row jumps on TV D-pad navigation caused by
 * duplicate BT/IR/CEC triggers or burst delivery after UI/GC stalls.
 *
 * Uses BOTH hardware `eventTime` and wall-clock `nowMs` deltas:
 * - Initial taps (`repeatCount == 0`) enforce [tapWindowMs] (default `220L`, matching [VolumeInputDebouncer]).
 * - Held repeats (`repeatCount > 0`) enforce [repeatIntervalMs] (default `200L`) for directional keys
 *   and are suppressed for center/enter activation keys (long-press uses coroutine timers on KeyDown).
 * - Matching `ACTION_UP` events for any suppressed `ACTION_DOWN` are also consumed.
 */
object DpadInputDebouncer {
    const val DEFAULT_TAP_WINDOW_MS = 220L
    const val DEFAULT_REPEAT_INTERVAL_MS = 200L

    private data class KeyStamp(val eventTimeMs: Long, val wallMs: Long)

    private val lastAccepted = ConcurrentHashMap<String, KeyStamp>()
    private val suppressedHardwareDown = ConcurrentHashMap<Int, Boolean>()

    private fun keyCodeToCanonical(keyCode: Int): String? = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> "DPAD_UP"
        KeyEvent.KEYCODE_DPAD_DOWN -> "DPAD_DOWN"
        KeyEvent.KEYCODE_DPAD_LEFT -> "DPAD_LEFT"
        KeyEvent.KEYCODE_DPAD_RIGHT -> "DPAD_RIGHT"
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_ENTER,
        KeyEvent.KEYCODE_NUMPAD_ENTER,
        -> "DPAD_CENTER"
        else -> null
    }

    private fun isDirectional(canonical: String): Boolean = canonical != "DPAD_CENTER"

    fun shouldConsumeHardwareKey(
        keyCode: Int,
        isDown: Boolean,
        repeatCount: Int,
        eventTimeMs: Long = 0L,
        nowMs: Long = System.currentTimeMillis(),
        tapWindowMs: Long = DEFAULT_TAP_WINDOW_MS,
        repeatIntervalMs: Long = DEFAULT_REPEAT_INTERVAL_MS,
    ): Boolean {
        val canonical = keyCodeToCanonical(keyCode) ?: return false
        if (!isDown) {
            return suppressedHardwareDown.remove(keyCode) == true
        }
        val prev = lastAccepted[canonical]
        val isHeldRepeat = repeatCount > 0
        if (isHeldRepeat && !isDirectional(canonical)) {
            return false
        }
        val requiredGap = if (isHeldRepeat) repeatIntervalMs else tapWindowMs
        val tooSoonByWall = prev != null && nowMs >= prev.wallMs && (nowMs - prev.wallMs) < requiredGap
        val tooSoonByHw = prev != null && eventTimeMs > 0L && prev.eventTimeMs > 0L &&
            eventTimeMs >= prev.eventTimeMs && (eventTimeMs - prev.eventTimeMs) < requiredGap
        if (tooSoonByWall || tooSoonByHw) {
            if (!isHeldRepeat) suppressedHardwareDown[keyCode] = true
            return true
        }
        lastAccepted[canonical] = KeyStamp(eventTimeMs = eventTimeMs, wallMs = nowMs)
        suppressedHardwareDown.remove(keyCode)
        return false
    }

    fun resetForTests() {
        lastAccepted.clear()
        suppressedHardwareDown.clear()
    }
}
