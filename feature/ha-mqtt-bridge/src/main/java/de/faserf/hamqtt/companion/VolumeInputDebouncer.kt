// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.companion

import android.view.KeyEvent
import java.util.concurrent.ConcurrentHashMap

/**
 * Prevents ghost double-step volume jumps (+2 / -2) caused by duplicate CEC/IR/BT/MQTT/virtual-remote
 * triggers firing for a single physical press within a short window.
 */
object VolumeInputDebouncer {
    const val DEFAULT_WINDOW_MS = 220L
    private val lastDispatchMs = ConcurrentHashMap<String, Long>()
    private val suppressedHardwareDown = ConcurrentHashMap<Int, Boolean>()

    private fun normalize(keyName: String): String? = when (keyName.trim().uppercase()) {
        "VOLUME_UP", "24" -> "VOLUME_UP"
        "VOLUME_DOWN", "25" -> "VOLUME_DOWN"
        "MUTE", "VOLUME_MUTE", "UNMUTE", "164" -> "MUTE"
        else -> null
    }

    private fun keyCodeToCanonical(keyCode: Int): String? = when (keyCode) {
        KeyEvent.KEYCODE_VOLUME_UP -> "VOLUME_UP"
        KeyEvent.KEYCODE_VOLUME_DOWN -> "VOLUME_DOWN"
        KeyEvent.KEYCODE_VOLUME_MUTE -> "MUTE"
        else -> null
    }

    fun shouldAllow(
        keyName: String,
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): Boolean {
        val norm = normalize(keyName) ?: return true
        val prev = lastDispatchMs[norm]
        if (prev != null && nowMs >= prev && (nowMs - prev) < windowMs) {
            return false
        }
        lastDispatchMs[norm] = nowMs
        return true
    }

    /**
     * Returns `true` when a hardware volume [KeyEvent] should be consumed (suppressed) as a ghost
     * duplicate press. Continuous holds (`repeatCount > 0`) are always allowed through.
     */
    fun shouldConsumeHardwareKey(
        keyCode: Int,
        isDown: Boolean,
        repeatCount: Int,
        nowMs: Long = System.currentTimeMillis(),
        windowMs: Long = DEFAULT_WINDOW_MS,
    ): Boolean {
        val norm = keyCodeToCanonical(keyCode) ?: return false
        if (!isDown) {
            return suppressedHardwareDown.remove(keyCode) == true
        }
        if (repeatCount > 0) {
            lastDispatchMs[norm] = nowMs
            suppressedHardwareDown.remove(keyCode)
            return false
        }
        val allowed = shouldAllow(norm, nowMs, windowMs)
        if (!allowed) {
            suppressedHardwareDown[keyCode] = true
            return true
        }
        suppressedHardwareDown.remove(keyCode)
        return false
    }

    fun resetForTests() {
        lastDispatchMs.clear()
        suppressedHardwareDown.clear()
    }
}
