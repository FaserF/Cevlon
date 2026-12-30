// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import kotlin.math.pow

/**
 * Pure HDR-aware 6-stop eased vertical gradient scrim math.
 * HDR/HLG/Dolby Vision highlights sit above SDR white, so alpha uses `1 - (1 - a)^6`
 * peak compensation to keep OSD text readable without muting the video center.
 */
object CinemaControlsScrim {
    private val BASE_ALPHAS = floatArrayOf(0.76f, 0.56f, 0.28f, 0.0f, 0.42f, 0.88f)
    private val TOP_STOPS = floatArrayOf(0.0f, 0.14f, 0.28f, 0.50f, 0.78f, 1.0f)

    fun alphas(hdr: Boolean): FloatArray = FloatArray(BASE_ALPHAS.size) { i ->
        val a = BASE_ALPHAS[i]
        if (hdr && a > 0f) (1f - (1f - a).pow(6f)).coerceIn(0f, 0.94f) else a
    }

    fun stops(hdr: Boolean): List<Pair<Float, Color>> {
        val a = alphas(hdr)
        return TOP_STOPS.indices.map { i -> TOP_STOPS[i] to Color.Black.copy(alpha = a[i]) }
    }

    fun verticalBrush(hdr: Boolean): Brush = Brush.verticalGradient(*stops(hdr).toTypedArray())
}
