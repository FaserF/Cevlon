// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import java.nio.charset.StandardCharsets

/** Redacts secrets/PII, strips noisy lines, collapses consecutive duplicates, and enforces byte/count caps. */
object DiagnosticDigest {
    const val PER_KIND = 80
    const val MAX_BYTES = 190_000

    private val BEARER_RE = Regex("(?i)(Bearer\\s+)[A-Za-z0-9._~+/=-]+")
    private val EMAIL_RE = Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}")
    private val USER_URI_RE = Regex("(?i)\\bspotify:user:[A-Za-z0-9._-]+")
    private val JSON_SECRET_RE = Regex(
        "(?i)(\"(?:access_?token|refresh_?token|id_?token|token|password|secret|api_?key|authorization|cookie|email|account_?id|user_?id)\"\\s*:\\s*\")([^\"]*)(\")",
    )
    private val URL_PARAM_RE = Regex(
        "(?i)([?&](?:token|access_token|refresh_token|sig|signature|key|api_key|apikey|auth|sid|session|expires|policy)=)([^&#\\s]+)",
    )
    private val IPV6_RE = Regex("\\b(?:[0-9a-fA-F]{1,4}:){3,7}[0-9a-fA-F]{1,4}\\b")
    private val IPV4_RE = Regex("\\b(?:\\d{1,3}\\.){3}\\d{1,3}\\b")
    private val OPAQUE_TOKEN_RE = Regex("(?<![A-Za-z0-9_])[A-Za-z0-9_\\-]{32,}(?![A-Za-z0-9_])")
    private val NOISE_LINE_RE = Regex(
        "(?i)(?:font(?:config|s)?\\b|favicon\\.ico|healthz|ping\\s+pong|poll(?:ing)?\\s+tick|choreographer|skipped\\s+\\d+\\s+frames)",
    )

    fun mask(raw: String): String {
        if (raw.isEmpty()) return raw
        var out = raw
        out = BEARER_RE.replace(out) { "${it.groupValues[1]}[REDACTED]" }
        out = USER_URI_RE.replace(out, "spotify:user:[REDACTED]")
        out = EMAIL_RE.replace(out, "[EMAIL]")
        out = JSON_SECRET_RE.replace(out) { "${it.groupValues[1]}[REDACTED]${it.groupValues[3]}" }
        out = URL_PARAM_RE.replace(out) { "${it.groupValues[1]}[REDACTED]" }
        out = IPV6_RE.replace(out, "[IP]")
        out = IPV4_RE.replace(out, "[IP]")
        out = OPAQUE_TOKEN_RE.replace(out, "[TOKEN]")
        return out
    }

    fun isNoise(line: String): Boolean {
        val trimmed = line.trim()
        return trimmed.isEmpty() || NOISE_LINE_RE.containsMatchIn(trimmed)
    }

    fun digestEntries(kind: String, rawLines: List<String>, perKindLimit: Int = PER_KIND): String {
        val collapsed = mutableListOf<String>()
        var lastLine: String? = null
        var repeatCount = 0
        for (raw in rawLines) {
            if (isNoise(raw)) continue
            val masked = mask(raw.trim())
            if (masked == lastLine) {
                repeatCount++
            } else {
                if (lastLine != null) {
                    collapsed += if (repeatCount > 1) "$lastLine (×$repeatCount)" else lastLine
                }
                lastLine = masked
                repeatCount = 1
            }
        }
        if (lastLine != null) {
            collapsed += if (repeatCount > 1) "$lastLine (×$repeatCount)" else lastLine
        }
        val tail = if (collapsed.size > perKindLimit) collapsed.takeLast(perKindLimit) else collapsed
        return buildString {
            append("=== ").append(kind).append(" (").append(tail.size).append(") ===\n")
            tail.forEach { append(it).append('\n') }
        }
    }

    fun buildReport(sections: Map<String, List<String>>, maxBytes: Int = MAX_BYTES): String {
        val blocks = sections.entries.map { (kind, lines) -> digestEntries(kind, lines) }
        val combined = blocks.joinToString("\n")
        val bytes = combined.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size <= maxBytes) return combined
        val dropCount = bytes.size - maxBytes
        val sliceStart = dropCount.coerceIn(0, bytes.size)
        val trimmed = String(bytes, sliceStart, bytes.size - sliceStart, StandardCharsets.UTF_8)
        val firstNl = trimmed.indexOf('\n')
        return "[...truncated oldest entries...]\n" + if (firstNl >= 0) trimmed.substring(firstNl + 1) else trimmed
    }
}
