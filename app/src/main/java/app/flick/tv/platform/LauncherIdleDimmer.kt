// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.platform

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import de.faserf.common.DirectAmbilightPalette
import de.faserf.common.DirectPaletteBus
import de.faserf.common.DynamicWallpaperSettings
import de.faserf.common.IdleDimPolicy
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

/**
 * Progressive idle dimmer for the TV Launcher surface and Ambient lights.
 * Smoothly ramps down after [startDelaySec] over [rampMinutes] to [IdleDimPolicy.effectiveMinPercent],
 * emitting calm 75s HA light-dimming steps and waking instantly on D-Pad input.
 */
object LauncherIdleDimmer {
    private const val TICK_MS = 10_000L
    private const val LIGHT_EMIT_INTERVAL_MS = 75_000L
    private val WARM_LAUNCHER_RGB = android.graphics.Color.rgb(255, 175, 110)

    private val _currentScrimAlpha = MutableStateFlow(0f)
    val currentScrimAlpha: StateFlow<Float> = _currentScrimAlpha.asStateFlow()

    fun computeFactor(
        idleElapsedMs: Long,
        dw: DynamicWallpaperSettings,
        deepIdleDelaySec: Int,
    ): Float {
        val startMs = maxOf(deepIdleDelaySec.coerceAtLeast(15) * 1_000L, dw.screensaverAutoDimStartMinutes.coerceAtLeast(1) * 60_000L)
        val rampMs = dw.screensaverAutoDimRampMinutes.coerceAtLeast(1) * 60_000L
        return IdleDimPolicy.computeDimFactor(
            idleElapsedMs = idleElapsedMs,
            startMs = startMs,
            rampMs = rampMs,
            configuredMinPercent = dw.screensaverAutoDimMinPercent,
            enabled = dw.screensaverAutoDimEnabled,
        )
    }

    fun scrimAlphaFor(dimFactor: Float, minPercent: Int): Float =
        IdleDimPolicy.scrimAlphaFor(dimFactor, minPercent)

    @Composable
    fun Host(
        isDeepIdle: Boolean,
        dw: DynamicWallpaperSettings,
        deepIdleDelaySec: Int,
    ) {
        var dimFactor by remember { mutableFloatStateOf(1.0f) }
        LaunchedEffect(isDeepIdle, dw.screensaverAutoDimEnabled, dw.screensaverAutoDimStartMinutes, dw.screensaverAutoDimRampMinutes, dw.screensaverAutoDimMinPercent, deepIdleDelaySec) {
            if (!isDeepIdle) {
                dimFactor = 1.0f
                _currentScrimAlpha.value = 0f
                DirectPaletteBus.updateBrightnessScale("launcher", 1.0f, transitionSeconds = 2.0)
                DirectPaletteBus.clear("launcher")
                return@LaunchedEffect
            }
            var elapsedMs = deepIdleDelaySec.coerceAtLeast(15) * 1_000L
            var lastEmitMs = 0L
            var lastScale = -1f
            if (DirectPaletteBus.state.value == null) {
                DirectPaletteBus.publish(DirectAmbilightPalette("launcher", WARM_LAUNCHER_RGB, brightnessScale = 1.0f, transitionSeconds = 4.0))
            }
            while (true) {
                val factor = computeFactor(elapsedMs, dw, deepIdleDelaySec)
                dimFactor = factor
                val nowMs = System.currentTimeMillis()
                if (lastScale < 0f || ((nowMs - lastEmitMs) >= LIGHT_EMIT_INTERVAL_MS && abs(factor - lastScale) >= 0.04f)) {
                    lastEmitMs = nowMs
                    lastScale = factor
                    DirectPaletteBus.updateBrightnessScale("launcher", factor, transitionSeconds = 8.0)
                }
                delay(TICK_MS)
                elapsedMs += TICK_MS
            }
        }
        val alpha = scrimAlphaFor(dimFactor, dw.screensaverAutoDimMinPercent)
        LaunchedEffect(alpha) {
            _currentScrimAlpha.value = alpha
        }
        if (alpha > 0.01f) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = alpha)))
        }
    }
}
