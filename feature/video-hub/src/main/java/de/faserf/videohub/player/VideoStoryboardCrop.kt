// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.graphics.Bitmap
import android.graphics.Rect
import coil.size.Size
import coil.transform.Transformation

/** Pure JVM-testable rectangle bounds for storyboard sprite tile cropping. */
data class CropBox(val left: Int, val top: Int, val width: Int, val height: Int)

/** Pure crop rectangle calculation with safe bounds clamping for storyboard sprite mosaics. */
object StoryboardCropBounds {
    fun clampBox(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): CropBox {
        if (bitmapWidth <= 0 || bitmapHeight <= 0) return CropBox(0, 0, 1, 1)
        val safeX = x.coerceIn(0, (bitmapWidth - 1).coerceAtLeast(0))
        val safeY = y.coerceIn(0, (bitmapHeight - 1).coerceAtLeast(0))
        val safeW = width.coerceAtLeast(1).coerceAtMost(bitmapWidth - safeX)
        val safeH = height.coerceAtLeast(1).coerceAtMost(bitmapHeight - safeY)
        return CropBox(safeX, safeY, safeW, safeH)
    }

    fun clamp(
        x: Int,
        y: Int,
        width: Int,
        height: Int,
        bitmapWidth: Int,
        bitmapHeight: Int,
    ): Rect {
        val box = clampBox(x, y, width, height, bitmapWidth, bitmapHeight)
        return Rect(box.left, box.top, box.left + box.width, box.top + box.height)
    }
}

/**
 * Coil [Transformation] that crops a single `(x, y, width, height)` thumbnail tile from
 * a YouTube storyboard sprite sheet so scrub previews display one frame instead of the full mosaic.
 */
class StoryboardCropTransformation(
    private val x: Int,
    private val y: Int,
    private val tileWidth: Int,
    private val tileHeight: Int,
) : Transformation {
    override val cacheKey: String = "storyboard_${x}_${y}_${tileWidth}_${tileHeight}"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val rect = StoryboardCropBounds.clamp(x, y, tileWidth, tileHeight, input.width, input.height)
        val out = Bitmap.createBitmap(input, rect.left, rect.top, rect.width(), rect.height())
        if (out !== input && !input.isRecycled) {
            input.recycle()
        }
        return out
    }
}
