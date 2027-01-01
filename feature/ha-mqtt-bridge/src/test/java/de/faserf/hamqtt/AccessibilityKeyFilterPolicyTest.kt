// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.accessibilityservice.AccessibilityServiceInfo
import android.view.KeyEvent
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AccessibilityKeyFilterPolicyTest {

    private fun rule(
        id: String = "r1",
        enabled: Boolean = true,
        keyCode: Int = 0,
        scanCode: Int = 0,
        oemPkg: String = "",
    ) = ButtonRule(
        id = id,
        label = id,
        enabled = enabled,
        trigger = ButtonTrigger(
            keyCode = keyCode,
            scanCode = scanCode,
            oemInterceptPackage = oemPkg,
        ),
        action = ButtonAction(),
    )

    @Test
    fun disablesKeyFilterWhenMapperDisabledAndNotRecording() {
        val cfg = ButtonMapperConfig(
            enabled = false,
            rules = listOf(rule(keyCode = KeyEvent.KEYCODE_PROG_RED)),
        )
        assertFalse(AccessibilityKeyFilterPolicy.shouldFilterHardwareKeys(cfg, isRecording = false))
    }

    @Test
    fun disablesKeyFilterForEmptyOrOemOnlyOrDisabledRules() {
        assertFalse(AccessibilityKeyFilterPolicy.shouldFilterHardwareKeys(ButtonMapperConfig(enabled = true), isRecording = false))
        assertFalse(
            AccessibilityKeyFilterPolicy.shouldFilterHardwareKeys(
                ButtonMapperConfig(enabled = true, rules = listOf(rule(oemPkg = "com.tcl.partnercustomizer"))),
                isRecording = false,
            ),
        )
        assertFalse(
            AccessibilityKeyFilterPolicy.shouldFilterHardwareKeys(
                ButtonMapperConfig(enabled = true, rules = listOf(rule(enabled = false, keyCode = KeyEvent.KEYCODE_PROG_GREEN))),
                isRecording = false,
            ),
        )
    }

    @Test
    fun enablesKeyFilterForEnabledKeyOrScanRuleOrRecording() {
        assertTrue(
            AccessibilityKeyFilterPolicy.shouldFilterHardwareKeys(
                ButtonMapperConfig(enabled = true, rules = listOf(rule(keyCode = KeyEvent.KEYCODE_PROG_BLUE))),
                isRecording = false,
            ),
        )
        assertTrue(
            AccessibilityKeyFilterPolicy.shouldFilterHardwareKeys(
                ButtonMapperConfig(enabled = true, rules = listOf(rule(scanCode = 190))),
                isRecording = false,
            ),
        )
        assertTrue(
            AccessibilityKeyFilterPolicy.shouldFilterHardwareKeys(
                ButtonMapperConfig(enabled = false, rules = emptyList()),
                isRecording = true,
            ),
        )
    }

    @Test
    fun applyKeyFilterFlagTogglesOnlyFilterBit() {
        val base = AccessibilityServiceInfo.DEFAULT or AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
        val enabled = AccessibilityKeyFilterPolicy.applyKeyFilterFlag(base, shouldFilter = true)
        assertEquals(base or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS, enabled)
        assertEquals(enabled, AccessibilityKeyFilterPolicy.applyKeyFilterFlag(enabled, shouldFilter = true))
        val disabled = AccessibilityKeyFilterPolicy.applyKeyFilterFlag(enabled, shouldFilter = false)
        assertEquals(base, disabled)
        assertEquals(base, AccessibilityKeyFilterPolicy.applyKeyFilterFlag(disabled, shouldFilter = false))
    }

    @Test
    fun isLikelyEditableClassMatchesEditableViewsOnly() {
        assertTrue(AccessibilityKeyFilterPolicy.isLikelyEditableClass("android.widget.EditText"))
        assertTrue(AccessibilityKeyFilterPolicy.isLikelyEditableClass("android.widget.SearchView"))
        assertTrue(AccessibilityKeyFilterPolicy.isLikelyEditableClass("android.widget.AutoCompleteTextView"))
        assertTrue(AccessibilityKeyFilterPolicy.isLikelyEditableClass("android.webkit.WebView"))
        assertTrue(AccessibilityKeyFilterPolicy.isLikelyEditableClass("com.google.android.material.textfield.TextInputEditText"))
        assertFalse(AccessibilityKeyFilterPolicy.isLikelyEditableClass("android.widget.FrameLayout"))
        assertFalse(AccessibilityKeyFilterPolicy.isLikelyEditableClass("android.widget.Button"))
        assertFalse(AccessibilityKeyFilterPolicy.isLikelyEditableClass("androidx.recyclerview.widget.RecyclerView"))
        assertFalse(AccessibilityKeyFilterPolicy.isLikelyEditableClass(null))
        assertFalse(AccessibilityKeyFilterPolicy.isLikelyEditableClass(""))
        assertFalse(AccessibilityKeyFilterPolicy.isLikelyEditableClass("   "))
    }

    @Test
    fun isLikelyEditableClassUsesRootLocale() {
        val prev = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertTrue(AccessibilityKeyFilterPolicy.isLikelyEditableClass("com.example.TEXTINPUT"))
        } finally {
            Locale.setDefault(prev)
        }
    }

    @Test
    fun buttonMapperEngineKeepsKeyFilterActiveUntilRecordingUpOrExpiry() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = false)
        val ctx = ButtonEvalContext(foregroundPackage = "de.faserf.launcher", isTv = true, screenOn = true)
        assertFalse(engine.isKeyFilterNeededForRecording(nowMs = 1_000L))
        engine.startRecording { /* callback does not call stopRecording */ }
        assertTrue(engine.isKeyFilterNeededForRecording(nowMs = 1_000L))
        val down = engine.handleKeyEvent(cfg, KeyEvent.KEYCODE_PROG_RED, 190, isDown = true, repeatCount = 0, nowMs = 1_000L, ctx = ctx)
        assertTrue(down.consume)
        assertTrue(engine.isKeyFilterNeededForRecording(nowMs = 1_100L))
        val up = engine.handleKeyEvent(cfg, KeyEvent.KEYCODE_PROG_RED, 190, isDown = false, repeatCount = 0, nowMs = 1_150L, ctx = ctx)
        assertTrue(up.consume)
        assertFalse(engine.isKeyFilterNeededForRecording(nowMs = 1_200L))
        engine.startRecording { }
        engine.handleKeyEvent(cfg, KeyEvent.KEYCODE_PROG_BLUE, 191, isDown = true, repeatCount = 0, nowMs = 2_000L, ctx = ctx)
        assertFalse(engine.isKeyFilterNeededForRecording(nowMs = 3_500L))
    }
}
