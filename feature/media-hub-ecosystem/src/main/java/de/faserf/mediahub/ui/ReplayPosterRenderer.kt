// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.ui

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.graphics.Typeface
import java.io.ByteArrayOutputStream

data class ReplayPosterData(
    val title: String = "Your Replay",
    val periodLabel: String = "2026",
    val totalMinutes: Long = 0L,
    val totalPlays: Int = 0,
    val topTracks: List<String> = emptyList(),
    val topArtists: List<String> = emptyList(),
)

/**
 * Off-screen `1080x1920` 9:16 PNG Replay Poster renderer for social/story sharing.
 */
object ReplayPosterRenderer {
    const val WIDTH = 1080
    const val HEIGHT = 1920

    fun renderPngBytes(data: ReplayPosterData): ByteArray {
        val bmp = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(),
                intArrayOf(Color.parseColor("#0B1220"), Color.parseColor("#1D2A4A"), Color.parseColor("#090E1A")),
                null,
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRect(0f, 0f, WIDTH.toFloat(), HEIGHT.toFloat(), bgPaint)

        val heading = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 96f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val sub = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#7DD3FC")
            textSize = 44f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val body = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#E2E8F0")
            textSize = 38f
        }
        val muted = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#94A3B8")
            textSize = 32f
        }

        var y = 180f
        canvas.drawText(data.periodLabel, 84f, y, sub)
        y += 110f
        canvas.drawText(data.title, 84f, y, heading)
        y += 100f
        canvas.drawText("${data.totalMinutes} min · ${data.totalPlays} plays", 84f, y, body)
        y += 120f

        canvas.drawText("TOP TRACKS", 84f, y, sub)
        y += 64f
        data.topTracks.take(5).forEachIndexed { idx, name ->
            canvas.drawText("${idx + 1}. ${name.take(36)}", 84f, y, body)
            y += 62f
        }
        y += 70f
        canvas.drawText("TOP ARTISTS", 84f, y, sub)
        y += 64f
        data.topArtists.take(5).forEachIndexed { idx, name ->
            canvas.drawText("${idx + 1}. ${name.take(36)}", 84f, y, body)
            y += 62f
        }
        canvas.drawText("Cevlon Music Hub", 84f, HEIGHT - 96f, muted)

        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 92, out)
        bmp.recycle()
        return out.toByteArray()
    }
}
