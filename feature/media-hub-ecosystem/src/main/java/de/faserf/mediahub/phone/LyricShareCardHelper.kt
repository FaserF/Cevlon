// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import java.io.File

/**
 * Renders an expressive gradient lyric quote card PNG and shares it via Android `ACTION_SEND`.
 * Falls back cleanly to plain text sharing if `FileProvider` is not configured.
 */
object LyricShareCardHelper {
    fun shareQuote(
        context: Context,
        quote: String,
        trackTitle: String,
        artist: String,
        accentHex: Int = 0xFF6366F1.toInt(),
    ) {
        val cleanQuote = quote.trim()
        if (cleanQuote.isEmpty()) return
        val fallbackText = "\"$cleanQuote\"\n— $trackTitle · $artist"
        val pngFile = runCatching { renderCardPng(context, cleanQuote, trackTitle, artist, accentHex) }.getOrNull()
        val uri = pngFile?.let { file ->
            runCatching {
                FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
            }.getOrNull()
        }
        val intent = if (uri != null) {
            Intent(Intent.ACTION_SEND).apply {
                type = "image/png"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TEXT, fallbackText)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, fallbackText)
            }
        }
        runCatching {
            context.startActivity(Intent.createChooser(intent, "Share lyric").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    private fun renderCardPng(
        context: Context,
        quote: String,
        title: String,
        artist: String,
        accentColor: Int,
    ): File {
        val w = 1080
        val h = 1080
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, w.toFloat(), h.toFloat(),
                intArrayOf(accentColor, 0xFF0F172A.toInt(), 0xFF05070D.toInt()),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawRoundRect(RectF(0f, 0f, w.toFloat(), h.toFloat()), 64f, 64f, bg)

        val quotePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 68f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val layout = StaticLayout.Builder.obtain("\"$quote\"", 0, quote.length + 2, quotePaint, w - 160)
            .setAlignment(Layout.Alignment.ALIGN_NORMAL)
            .setLineSpacing(12f, 1.15f)
            .build()
        canvas.save()
        canvas.translate(80f, (h - layout.height) * 0.42f)
        layout.draw(canvas)
        canvas.restore()

        val metaPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(215, 226, 232, 240)
            textSize = 36f
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.NORMAL)
        }
        canvas.drawText(title.take(44), 80f, h - 150f, metaPaint)
        metaPaint.textSize = 28f
        metaPaint.color = Color.argb(175, 148, 163, 184)
        canvas.drawText(artist.take(48), 80f, h - 102f, metaPaint)

        val outFile = File(context.cacheDir, "lyric_share_card.png")
        outFile.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 95, it) }
        bmp.recycle()
        return outFile
    }
}
