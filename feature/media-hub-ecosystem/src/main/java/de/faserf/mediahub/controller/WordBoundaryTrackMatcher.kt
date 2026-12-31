// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import java.util.Locale

data class MatcherCandidate(
    val id: String,
    val title: String,
    val artist: String,
    val uploader: String = "",
    val durationSec: Double? = null,
    val isOfficialAudio: Boolean = false,
)

/** Word-boundary track matcher avoiding substring false rejects and stripping noisy suffixes. */
object WordBoundaryTrackMatcher {
    private const val MAX_DURATION_DELTA_SEC = 15.0

    val VERSION_TAGS: List<String> = listOf(
        "live", "remix", "instrumental", "acoustic", "karaoke", "sped up", "slowed",
        "nightcore", "demo", "edit", "cover", "tribute", "acapella", "a capella",
        "8d", "reverb", "extended", "mashup",
    )

    private val VERSION_REGEXES = VERSION_TAGS.map { tag ->
        tag to Regex("\\b${Regex.escape(tag)}\\b", RegexOption.IGNORE_CASE)
    }

    private val NOISE_PAREN_RE = Regex(
        "\\s*[\\(\\[]\\s*(?:official\\s+)?(?:music\\s+)?(?:video|audio|lyric(?:s)?|visualizer|hd|4k|remaster(?:ed)?(?:\\s+\\d{4})?|explicit|clean|feat\\.?\\s+[^\\)\\]]+|ft\\.?\\s+[^\\)\\]]+|radio\\s+edit|single\\s+version)\\s*[\\)\\]]",
        RegexOption.IGNORE_CASE,
    )
    private val TRAILING_SUFFIX_RE = Regex(
        "\\s+-\\s+(?:(?:\\d{4}\\s+)?remaster(?:ed)?(?:\\s+\\d{4})?|radio\\s+edit|single\\s+version|explicit|clean)$",
        RegexOption.IGNORE_CASE,
    )
    private val NON_WORD_RE = Regex("[^\\p{L}\\p{N}\\s]+")
    private val WS_RE = Regex("\\s+")

    fun normalize(raw: String): String {
        val stripped = TRAILING_SUFFIX_RE.replace(NOISE_PAREN_RE.replace(raw, " "), "")
            .lowercase(Locale.ROOT)
        return WS_RE.replace(NON_WORD_RE.replace(stripped, " "), " ").trim()
    }

    fun detectVersionTags(raw: String): Set<String> =
        VERSION_REGEXES.mapNotNull { (tag, re) -> if (re.containsMatchIn(raw)) tag else null }.toSet()

    fun uploaderHasVersionMismatch(targetArtist: String, candidateUploader: String): Boolean {
        val targetTags = detectVersionTags(targetArtist)
        val uploaderTags = detectVersionTags(candidateUploader)
        return (uploaderTags - targetTags).isNotEmpty()
    }

    fun scoreCandidate(
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Double?,
        candidate: MatcherCandidate,
        strict: Boolean = true,
    ): Double? {
        if (detectVersionTags(targetTitle) != detectVersionTags(candidate.title)) return null
        if (strict && uploaderHasVersionMismatch(targetArtist, candidate.uploader)) return null
        if (targetDurationSec != null && candidate.durationSec != null && targetDurationSec > 0 && candidate.durationSec > 0) {
            val delta = kotlin.math.abs(targetDurationSec - candidate.durationSec)
            if (delta > if (strict) MAX_DURATION_DELTA_SEC else MAX_DURATION_DELTA_SEC * 2) return null
        }
        val tTitle = normalize(targetTitle)
        val cTitle = normalize(candidate.title)
        if (tTitle.isEmpty() || cTitle.isEmpty()) return null
        val titleSim = tokenOverlap(tTitle, cTitle)
        val minTitle = if (strict) 0.72 else 0.50
        if (titleSim < minTitle) return null
        val tArtist = normalize(targetArtist)
        val cArtist = normalize(candidate.artist.ifBlank { candidate.uploader })
        val artistSim = if (tArtist.isEmpty()) 1.0 else tokenOverlap(tArtist, cArtist)
        val minArtist = if (strict) 0.50 else 0.25
        if (artistSim < minArtist) return null
        val bonus = if (candidate.isOfficialAudio) 0.08 else 0.0
        return (titleSim * 0.65) + (artistSim * 0.35) + bonus
    }

    /** 3-pass fallback without blindly picking index 0 when nothing matches. */
    fun selectBest(
        targetTitle: String,
        targetArtist: String,
        targetDurationSec: Double?,
        songs: List<MatcherCandidate>,
        videos: List<MatcherCandidate> = emptyList(),
    ): MatcherCandidate? {
        songs.mapNotNull { c -> scoreCandidate(targetTitle, targetArtist, targetDurationSec, c, strict = true)?.let { c to it } }
            .maxByOrNull { it.second }?.let { return it.first }
        videos.filter { it.isOfficialAudio || !uploaderHasVersionMismatch(targetArtist, it.uploader) }
            .mapNotNull { c -> scoreCandidate(targetTitle, targetArtist, targetDurationSec, c, strict = true)?.let { c to it } }
            .maxByOrNull { it.second }?.let { return it.first }
        return (songs + videos)
            .mapNotNull { c -> scoreCandidate(targetTitle, targetArtist, targetDurationSec, c, strict = false)?.let { c to it } }
            .maxByOrNull { it.second }?.first
    }

    private fun tokenOverlap(a: String, b: String): Double {
        if (a == b) return 1.0
        val ta = a.split(' ').filter { it.isNotEmpty() }.toSet()
        val tb = b.split(' ').filter { it.isNotEmpty() }.toSet()
        if (ta.isEmpty() || tb.isEmpty()) return 0.0
        val inter = ta.intersect(tb).size.toDouble()
        return inter / maxOf(ta.size, tb.size).toDouble()
    }
}

/** Matches stream URL client parameter (`c=`) to range chunk size and single-retry policy. */
object PlayerClientRangePolicy {
    const val CHUNK_VR_BYTES = 512L * 1024L
    const val CHUNK_DEFAULT_BYTES = 1024L * 1024L
    private val CLIENT_PARAM_RE = Regex("[?&]c=([A-Za-z0-9_]+)")
    private val CVER_PARAM_RE = Regex("[?&]cver=([A-Za-z0-9._-]+)")
    private val RETRYABLE_HTTP_CODES = setOf(403, 404, 410)

    fun extractClient(url: String): String =
        CLIENT_PARAM_RE.find(url)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT).orEmpty()

    fun extractClientVersion(url: String): String =
        CVER_PARAM_RE.find(url)?.groupValues?.getOrNull(1).orEmpty()

    fun maxChunkBytes(url: String): Long =
        if (extractClient(url) == "ANDROID_VR") CHUNK_VR_BYTES else CHUNK_DEFAULT_BYTES

    fun shouldReResolveOnce(httpCode: Int, alreadyRetried: Boolean): Boolean =
        !alreadyRetried && httpCode in RETRYABLE_HTTP_CODES

    fun headersForUrl(url: String): Map<String, String> {
        val client = extractClient(url)
        val cver = extractClientVersion(url)
        if (client.isEmpty()) return emptyMap()
        return buildMap {
            put("X-Client-Profile", client)
            if (cver.isNotEmpty()) put("X-Client-Version", cver)
        }
    }
}
