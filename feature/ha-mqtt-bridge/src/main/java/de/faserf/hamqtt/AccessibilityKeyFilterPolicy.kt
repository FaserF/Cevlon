// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.accessibilityservice.AccessibilityServiceInfo
import java.util.Locale

/**
 * Policy helpers controlling when [LauncherAccessibilityService] requests
 * [AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS] and when incoming
 * focus events warrant an off-main-thread Binder focus query.
 */
object AccessibilityKeyFilterPolicy {
    private val EDITABLE_CLASS_TOKENS = arrayOf(
        "edittext",
        "textfield",
        "autocompletetextview",
        "searchview",
        "webview",
        "textinput",
    )

    /**
     * Requests hardware key filtering only when live key recording is active or when
     * Button Mapper is enabled with at least one enabled hardware key/scan-code rule.
     * Pure OEM package-intercept rules do not require filtering every key event.
     */
    fun shouldFilterHardwareKeys(config: ButtonMapperConfig, isRecording: Boolean): Boolean {
        if (isRecording) return true
        if (!config.enabled) return false
        return config.rules.any { rule ->
            rule.enabled && (rule.trigger.keyCode > 0 || rule.trigger.scanCode > 0)
        }
    }

    /** Sets or clears [AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS] without altering other flags. */
    fun applyKeyFilterFlag(flags: Int, shouldFilter: Boolean): Int =
        if (shouldFilter) {
            flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        } else {
            flags and AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS.inv()
        }

    /** Fast-path heuristic to skip Binder IPC on ordinary TV button/card focus changes. */
    fun isLikelyEditableClass(className: CharSequence?): Boolean {
        if (className.isNullOrBlank()) return false
        val normalized = className.toString().lowercase(Locale.ROOT)
        return EDITABLE_CLASS_TOKENS.any { normalized.contains(it) }
    }
}
