// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class ButtonMapperEngineTest {
    private val tvCtx = ButtonEvalContext(foregroundPackage = "de.fabiseitz.launcher", isTv = true)

    @Test
    fun disabledByDefaultDoesNotMatch() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = false, rules = ButtonMapperPresets.tclSmartTvProRules())
        assertNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 1_000L, tvCtx))
    }

    @Test
    fun tclOemInterceptAndBypassWork() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = true, rules = ButtonMapperPresets.tclSmartTvProRules())

        val guardMatch = engine.onWindowPackageChanged(cfg, "com.tcl.guard", 1_000L, tvCtx)
        assertNotNull(guardMatch)
        assertEquals(listOf("virtual:cinema"), guardMatch?.action?.launchTargets)

        // Debounced within 900ms
        assertNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 1_500L, tvCtx))

        // Explicit bypass allows package through
        engine.allowPackageTemporarily("com.tcl.guard", nowMs = 3_000L, durationMs = 5_000L)
        assertNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 4_000L, tvCtx))
        assertNotNull(engine.onWindowPackageChanged(cfg, "com.tcl.guard", 9_000L, tvCtx))
    }

    @Test
    fun fallbackChainResolvesMorpheThenOfficialThenCinema() {
        val chain = listOf("package:com.netflix.ninja.clone", "package:com.netflix.ninja", "virtual:cinema")
        assertEquals(
            "package:com.netflix.ninja.clone",
            ButtonMapperEngine.resolveLaunchTarget(chain) { it == "com.netflix.ninja.clone" },
        )
        assertEquals(
            "package:com.netflix.ninja",
            ButtonMapperEngine.resolveLaunchTarget(chain) { it == "com.netflix.ninja" },
        )
        assertEquals(
            "virtual:cinema",
            ButtonMapperEngine.resolveLaunchTarget(chain) { false },
        )
    }

    @Test
    fun singleDoubleAndLongPressDetection() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(
            enabled = true,
            rules = listOf(
                ButtonRule(
                    id = "s",
                    label = "Single",
                    trigger = ButtonTrigger(keyCode = 172, pressType = ButtonPressType.SINGLE),
                    action = ButtonAction(systemAction = "home"),
                ),
                ButtonRule(
                    id = "d",
                    label = "Double",
                    trigger = ButtonTrigger(keyCode = 172, pressType = ButtonPressType.DOUBLE, doublePressWindowMs = 350L),
                    action = ButtonAction(systemAction = "recents"),
                ),
                ButtonRule(
                    id = "l",
                    label = "Long",
                    trigger = ButtonTrigger(keyCode = 172, pressType = ButtonPressType.LONG, longPressDelayMs = 500L),
                    action = ButtonAction(systemAction = "notifications"),
                ),
            ),
        )

        // Long press
        assertNull(engine.onKeyEvent(cfg, 172, 0, isDown = true, repeatCount = 0, nowMs = 100L, ctx = tvCtx))
        assertEquals("l", engine.onKeyEvent(cfg, 172, 0, isDown = false, repeatCount = 0, nowMs = 700L, ctx = tvCtx)?.id)

        // Single then double within 350ms
        assertNull(engine.onKeyEvent(cfg, 172, 0, isDown = true, repeatCount = 0, nowMs = 1_000L, ctx = tvCtx))
        assertEquals("s", engine.onKeyEvent(cfg, 172, 0, isDown = false, repeatCount = 0, nowMs = 1_100L, ctx = tvCtx)?.id)
        assertNull(engine.onKeyEvent(cfg, 172, 0, isDown = true, repeatCount = 0, nowMs = 1_200L, ctx = tvCtx))
        assertEquals("d", engine.onKeyEvent(cfg, 172, 0, isDown = false, repeatCount = 0, nowMs = 1_300L, ctx = tvCtx)?.id)
    }

    @Test
    fun constraintExcludesLiveTvForMx3Burst() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = true, rules = ButtonMapperPresets.mx3AirMouseRules())
        val inLiveTv = ButtonEvalContext(foregroundPackage = "com.tcl.tv", isTv = true)

        assertNull(engine.onKeyEvent(cfg, 92, 104, isDown = true, repeatCount = 0, nowMs = 100L, ctx = inLiveTv))
        assertNull(engine.onKeyEvent(cfg, 92, 104, isDown = false, repeatCount = 0, nowMs = 150L, ctx = inLiveTv))

        assertNull(engine.onKeyEvent(cfg, 92, 104, isDown = true, repeatCount = 0, nowMs = 500L, ctx = tvCtx))
        val matched = engine.onKeyEvent(cfg, 92, 104, isDown = false, repeatCount = 0, nowMs = 550L, ctx = tvCtx)
        assertEquals("mx3_ch_up_burst", matched?.id)
        assertEquals(5, matched?.action?.burstCount)
    }

    @Test
    fun handleKeyEventConsumesActionDownAndRecording() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(
            enabled = true,
            rules = listOf(
                ButtonRule(
                    id = "mapped",
                    label = "Mapped",
                    trigger = ButtonTrigger(keyCode = 183, pressType = ButtonPressType.SINGLE),
                    action = ButtonAction(launchTargets = listOf("virtual:cinema")),
                ),
            ),
        )
        val down = engine.handleKeyEvent(cfg, 183, 0, isDown = true, repeatCount = 0, nowMs = 100L, ctx = tvCtx)
        assertEquals(true, down.consume)
        assertNull(down.matchedRule)

        val up = engine.handleKeyEvent(cfg, 183, 0, isDown = false, repeatCount = 0, nowMs = 180L, ctx = tvCtx)
        assertEquals(true, up.consume)
        assertEquals("mapped", up.matchedRule?.id)

        var captured: CapturedKeyEvent? = null
        engine.startRecording { captured = it }
        val recDown = engine.handleKeyEvent(cfg, 250, 77, isDown = true, repeatCount = 0, nowMs = 500L, ctx = tvCtx)
        assertEquals(true, recDown.consume)
        assertEquals(250, captured?.keyCode)
        val recUp = engine.handleKeyEvent(cfg, 250, 77, isDown = false, repeatCount = 0, nowMs = 560L, ctx = tvCtx)
        assertEquals(true, recUp.consume)
        assertNull(recUp.matchedRule)
    }

    @Test
    fun tclCommaSeparatedPackagesAndNoSelfLoop() {
        val engine = ButtonMapperEngine()
        val rules = ButtonMapperPresets.tclSmartTvProRules()
        val cfg = ButtonMapperConfig(enabled = true, rules = rules)
        assertNotNull(engine.onWindowPackageChanged(cfg, "com.tcl.tvweishi", 2_000L, tvCtx))
        val netflix = rules.first { it.id == "tcl_netflix" }
        assertEquals(false, netflix.action.launchTargets.contains("package:com.netflix.ninja"))
    }

    @Test
    fun tclPrimeRuleMapsToPrimeModWithoutSelfLoop() {
        val engine = ButtonMapperEngine()
        val rules = ButtonMapperPresets.tclSmartTvProRules()
        val cfg = ButtonMapperConfig(enabled = true, rules = rules)
        val matched = engine.onWindowPackageChanged(cfg, "com.amazon.amazonvideo.livingroom", 3_000L, tvCtx)
        assertNotNull(matched)
        assertEquals("tcl_prime", matched?.id)
        assertEquals(listOf("package:com.amazon.amazonvideo.livingroom.mod"), matched?.action?.launchTargets)
        assertEquals(false, matched?.action?.launchTargets?.contains("package:com.amazon.amazonvideo.livingroom"))
    }

    @Test
    fun mergePresetRulesPreservesOtherPresetsAndCustomRules() {
        val customRule = ButtonRule(
            id = "custom_183_0",
            label = "Custom -> Cinema",
            trigger = ButtonTrigger(keyCode = 183),
            action = ButtonAction(launchTargets = listOf("virtual:cinema")),
        )
        val existing = ButtonMapperPresets.mx3AirMouseRules() + customRule
        val merged = ButtonMapperStore.mergePresetRules(existing, ButtonMapperPresets.tclSmartTvProRules())
        assertEquals(true, merged.any { it.id == "mx3_ch_up_burst" })
        assertEquals(true, merged.any { it.id == "custom_183_0" })
        assertEquals(true, merged.any { it.id == "tcl_prime" })
        assertEquals(true, merged.any { it.id == "tcl_netflix" })

        val updatedNetflix = ButtonMapperPresets.tclSmartTvProRules().map {
            if (it.id == "tcl_netflix") it.copy(label = "Updated Netflix") else it
        }
        val mergedAgain = ButtonMapperStore.mergePresetRules(merged, updatedNetflix)
        assertEquals(merged.size, mergedAgain.size)
        assertEquals("Updated Netflix", mergedAgain.first { it.id == "tcl_netflix" }.label)
    }

    @Test
    fun engineRecordsLastSeenKeyEventAndInterceptSummary() {
        val engine = ButtonMapperEngine()
        val cfg = ButtonMapperConfig(enabled = true, rules = ButtonMapperPresets.tclSmartTvProRules())
        assertNull(engine.lastSeenKeyEvent)
        assertEquals("", engine.lastInterceptSummary)

        engine.handleKeyEvent(cfg, keyCode = 183, scanCode = 42, isDown = true, repeatCount = 0, nowMs = 100L, ctx = tvCtx, deviceName = "TCL_RC902V_U1")
        assertEquals(183, engine.lastSeenKeyEvent?.keyCode)
        assertEquals(42, engine.lastSeenKeyEvent?.scanCode)
        assertEquals("TCL_RC902V_U1", engine.lastSeenKeyEvent?.deviceName)

        engine.onWindowPackageChanged(cfg, "com.amazon.amazonvideo.livingroom", 1_000L, tvCtx)
        assertEquals(true, engine.lastInterceptSummary.contains("com.amazon.amazonvideo.livingroom"))
    }
}
