// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import kotlin.math.cos
import kotlin.math.sin

data class MeshPaletteColors(
    val primary: Color = Color(0xFF1A3A5F),
    val secondary: Color = Color(0xFF0E2238),
    val accent: Color = Color(0xFF2D1E4E),
    val base: Color = Color(0xFF070B14),
) {
    fun lerpTo(target: MeshPaletteColors, fraction: Float): MeshPaletteColors {
        val f = fraction.coerceIn(0f, 1f)
        return MeshPaletteColors(
            primary = lerp(primary, target.primary, f),
            secondary = lerp(secondary, target.secondary, f),
            accent = lerp(accent, target.accent, f),
            base = lerp(base, target.base, f),
        )
    }
}

/**
 * Low-power drift-and-settle radial mesh gradient backdrop:
 * drifts smoothly for 8 seconds on track/palette change, then settles to rest for zero idle GPU burn.
 * Supports smooth crossfade palette interpolation and instant static snap under reduced motion/power saver.
 */
@Composable
fun MeshGradientBackground(
    palette: MeshPaletteColors,
    trackKey: String,
    animateMotion: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val previousPalette = remember { arrayOf(palette) }
    val blendProgress = remember { Animatable(1f) }
    val driftProgress = remember { Animatable(1f) }

    LaunchedEffect(trackKey, palette, animateMotion) {
        if (!animateMotion) {
            previousPalette[0] = palette
            blendProgress.snapTo(1f)
            driftProgress.snapTo(1f)
            return@LaunchedEffect
        }
        blendProgress.snapTo(0f)
        driftProgress.snapTo(0f)
        blendProgress.animateTo(1f, tween(durationMillis = 1_200))
        previousPalette[0] = palette
        driftProgress.animateTo(1f, tween(durationMillis = 8_000))
    }

    val active = previousPalette[0].lerpTo(palette, blendProgress.value)
    val phase = driftProgress.value * Math.PI.toFloat() * 0.5f

    Canvas(modifier = modifier.fillMaxSize()) {
        drawRect(active.base)
        val w = size.width
        val h = size.height
        val blobs = listOf(
            Triple(Offset(w * (0.22f + 0.08f * sin(phase)), h * (0.28f + 0.06f * cos(phase))), w * 0.65f, active.primary.copy(alpha = 0.65f)),
            Triple(Offset(w * (0.78f - 0.07f * cos(phase)), h * (0.35f + 0.08f * sin(phase))), w * 0.62f, active.accent.copy(alpha = 0.52f)),
            Triple(Offset(w * (0.45f + 0.06f * sin(phase * 1.3f)), h * (0.78f - 0.05f * cos(phase))), w * 0.72f, active.secondary.copy(alpha = 0.72f)),
        )
        blobs.forEach { (center, radius, color) ->
            drawCircle(
                brush = Brush.radialGradient(colors = listOf(color, Color.Transparent), center = center, radius = radius.coerceAtLeast(1f)),
                radius = radius.coerceAtLeast(1f),
                center = center,
            )
        }
    }
}
