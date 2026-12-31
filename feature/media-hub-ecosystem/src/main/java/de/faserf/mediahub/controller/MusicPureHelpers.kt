// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import java.util.Locale

/** Clean-room HTML tag stripping and single-pass entity decoding for bios and descriptions. */
object HtmlText {
    private val TAG_RE = Regex("<[^>]+>")
    private val ENTITY_RE = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);")
    private val WS_RE = Regex("[ \\t\\x0B\\f\\r]+")
    private val MULTI_NL_RE = Regex("\\n{3,}")

    private val NAMED_ENTITIES: Map<String, String> = mapOf(
        "amp" to "&",
        "lt" to "<",
        "gt" to ">",
        "quot" to "\"",
        "apos" to "'",
        "nbsp" to " ",
        "mdash" to "\u2014",
        "ndash" to "\u2013",
        "hellip" to "\u2026",
        "lsquo" to "\u2018",
        "rsquo" to "\u2019",
        "ldquo" to "\u201C",
        "rdquo" to "\u201D",
        "copy" to "\u00A9",
        "reg" to "\u00AE",
        "trade" to "\u2122",
        "eacute" to "\u00E9",
        "egrave" to "\u00E8",
        "ecirc" to "\u00EA",
        "aacute" to "\u00E1",
        "agrave" to "\u00E0",
        "acirc" to "\u00E2",
        "auml" to "\u00E4",
        "ouml" to "\u00F6",
        "uuml" to "\u00FC",
        "szlig" to "\u00DF",
        "ntilde" to "\u00F1",
        "ccedil" to "\u00E7",
        "oslash" to "\u00F8",
        "aring" to "\u00E5",
    )

    fun decodeHtmlEntities(text: String): String {
        if (!text.contains('&')) return text
        return ENTITY_RE.replace(text) { match ->
            val token = match.groupValues[1]
            when {
                token.startsWith("#x", ignoreCase = true) -> {
                    val code = token.substring(2).toIntOrNull(16)
                    if (code != null && Character.isValidCodePoint(code)) {
                        String(Character.toChars(code))
                    } else {
                        match.value
                    }
                }
                token.startsWith("#") -> {
                    val code = token.substring(1).toIntOrNull(10)
                    if (code != null && Character.isValidCodePoint(code)) {
                        String(Character.toChars(code))
                    } else {
                        match.value
                    }
                }
                else -> NAMED_ENTITIES[token] ?: NAMED_ENTITIES[token.lowercase(Locale.ROOT)] ?: match.value
            }
        }
    }

    fun stripHtml(html: String): String {
        if (html.isBlank()) return ""
        val withBreaks = html
            .replace(Regex("(?i)<br\\s*/?>"), "\n")
            .replace(Regex("(?i)</p\\s*>"), "\n\n")
            .replace(Regex("(?i)<li[^>]*>"), "\u2022 ")
            .replace(Regex("(?i)</li\\s*>"), "\n")
        val noTags = TAG_RE.replace(withBreaks, "")
        val decoded = decodeHtmlEntities(noTags)
        return decoded
            .lines()
            .joinToString("\n") { WS_RE.replace(it, " ").trim() }
            .replace(MULTI_NL_RE, "\n\n")
            .trim()
    }
}

/** Track-transition classifier and runaway-skip guard (3 short unrequested skips in 30s). */
object TrackChanges {
    enum class Cause { COMMAND, AD, ENDED, OWN }

    fun classify(
        isUserCommand: Boolean,
        isAdOrInterlude: Boolean,
        previousEndedNaturally: Boolean,
    ): Cause = when {
        isUserCommand -> Cause.COMMAND
        isAdOrInterlude -> Cause.AD
        previousEndedNaturally -> Cause.ENDED
        else -> Cause.OWN
    }

    fun formatClock(ms: Long): String {
        val totalSec = (ms.coerceAtLeast(0L) / 1000L)
        val hrs = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hrs > 0L) {
            String.format(Locale.US, "%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format(Locale.US, "%d:%02d", mins, secs)
        }
    }

    class Chain(
        private val limit: Int = 3,
        private val windowMs: Long = 30_000L,
        private val shortMs: Long = 10_000L,
    ) {
        private val events = ArrayDeque<Long>()

        /**
         * Records a transition and returns `true` if runaway-skip protection should pause playback.
         */
        fun record(nowMs: Long, cause: Cause, elapsedOnPrevMs: Long): Boolean {
            if (cause == Cause.COMMAND) {
                events.clear()
                return false
            }
            if (cause != Cause.OWN || elapsedOnPrevMs >= shortMs) {
                return false
            }
            while (events.isNotEmpty() && nowMs - events.first() > windowMs) {
                events.removeFirst()
            }
            events.addLast(nowMs)
            return events.size >= limit
        }

        fun reset() {
            events.clear()
        }
    }
}

/** Duplicate-aware playlist merge planning with fixed 100-item chunking. */
object PlaylistMerge {
    const val CHUNK = 100

    data class MergePlan(
        val all: List<String>,
        val fresh: List<String>,
    ) {
        val duplicateCount: Int get() = (all.size - fresh.size).coerceAtLeast(0)
        val hasDuplicates: Boolean get() = duplicateCount > 0
        val allDuplicate: Boolean get() = all.isNotEmpty() && fresh.isEmpty()
        val someDuplicate: Boolean get() = fresh.isNotEmpty() && duplicateCount > 0

        fun chunksOf(includeDuplicates: Boolean): List<List<String>> =
            (if (includeDuplicates) all else fresh).chunked(CHUNK)
    }

    fun plan(existing: Collection<String>, incoming: Collection<String>): MergePlan {
        val existingSet = existing.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        val allItems = incoming.map { it.trim() }.filter { it.isNotEmpty() }
        val freshItems = allItems.filterNot { it in existingSet }
        return MergePlan(all = allItems, fresh = freshItems)
    }
}
