// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.wallpaper

import androidx.compose.ui.graphics.ImageBitmap

/**
 * Holds a single pre-baked active Home backdrop bitmap (~1 MB at 960x540 RGB_565 on 2 GB TV)
 * so warm-resume and recomposition render Frame 1 synchronously without dark flash or re-decode.
 */
internal object ActiveHomeBackdropHolder {
    private val lock = Any()
    private var cachedKey: String? = null
    private var cachedBitmap: ImageBitmap? = null

    fun keyFor(model: Any?, width: Int, height: Int, bakeKey: Int): String =
        "${model ?: ""}|${width}x${height}|$bakeKey"

    fun peek(key: String?): ImageBitmap? {
        if (key.isNullOrBlank()) return null
        synchronized(lock) {
            return if (cachedKey == key) cachedBitmap else null
        }
    }

    fun store(key: String, bitmap: ImageBitmap) {
        if (key.isBlank()) return
        synchronized(lock) {
            cachedKey = key
            cachedBitmap = bitmap
        }
    }

    fun clear() {
        synchronized(lock) {
            cachedKey = null
            cachedBitmap = null
        }
    }
}
