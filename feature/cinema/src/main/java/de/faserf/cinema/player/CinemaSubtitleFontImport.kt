// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import android.content.ContentResolver
import android.net.Uri
import java.io.ByteArrayOutputStream

/** Reads a SAF subtitle font file with a strict 16 MB upper bound to prevent OOM/ANR. */
internal object CinemaSubtitleFontImport {
    const val MAX_FONT_BYTES = 16 * 1024 * 1024

    fun readBoundedFontBytes(contentResolver: ContentResolver, uri: Uri): ByteArray? {
        return contentResolver.openInputStream(uri)?.use { stream ->
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val n = stream.read(buf)
                if (n <= 0) break
                total += n
                if (total > MAX_FONT_BYTES) error("Font exceeds 16 MB limit")
                out.write(buf, 0, n)
            }
            out.toByteArray()
        }
    }
}
