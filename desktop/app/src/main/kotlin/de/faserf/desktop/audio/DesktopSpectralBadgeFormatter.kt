// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.audio

/**
 * Pure-JVM Desktop mirror of `de.faserf.mediacore.engine.SpectralBadgeFormatter`
 * (since `de.faserf:media-core` is an Android library unavailable on Compose Desktop).
 */
object DesktopSpectralBadgeFormatter {
    fun format(verdictLabel: String, cutoffHz: Int, codecBadge: String): String {
        val cleanCodec = codecBadge.trim()
        val base = when {
            verdictLabel.isNotBlank() -> verdictLabel.trim()
            cleanCodec.contains("FLAC", true) || cleanCodec.contains("ALAC", true) || cleanCodec.contains("WAV", true) ->
                "16-bit Lossless"
            cleanCodec.isNotBlank() -> cleanCodec
            else -> "Signal Ready"
        }
        val parts = linkedSetOf<String>()
        parts.add(base)
        if (cutoffHz > 0) {
            parts.add("${cutoffHz / 1000} kHz")
        } else if (cleanCodec.isNotBlank() && !cleanCodec.equals(base, ignoreCase = true)) {
            parts.add(cleanCodec)
        }
        return parts.joinToString(" · ")
    }
}
