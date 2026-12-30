// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.state

/** Pure-JVM multi-line lyric quote picker (max 4 lines) & Radio favorites reorder helpers. */
object LyricQuoteAndRadioOrder {
    const val MAX_QUOTE_LINES = 4

    fun selectQuoteRange(lines: List<String>, startIdx: Int, endIdx: Int): List<String> {
        if (lines.isEmpty()) return emptyList()
        val s = startIdx.coerceIn(0, lines.lastIndex)
        val e = endIdx.coerceIn(s, (s + MAX_QUOTE_LINES - 1).coerceAtMost(lines.lastIndex))
        return lines.subList(s, e + 1).map { it.trim() }.filter { it.isNotEmpty() }
    }

    fun formatShareQuote(selectedLines: List<String>, title: String, artist: String): String {
        val body = selectedLines.take(MAX_QUOTE_LINES).joinToString("\n")
        val attribution = listOf(title.trim(), artist.trim()).filter { it.isNotEmpty() }.joinToString(" — ")
        return if (attribution.isEmpty()) body else "\"$body\"\n\n— $attribution"
    }

    fun <T> moveFavorite(favorites: List<T>, fromIndex: Int, toIndex: Int): List<T> {
        if (fromIndex !in favorites.indices || toIndex !in favorites.indices || fromIndex == toIndex) return favorites
        return favorites.toMutableList().apply {
            val item = removeAt(fromIndex)
            add(toIndex, item)
        }
    }
}
