// SPDX-License-Identifier: GPL-3.0-only
// Stream resilience policies adapted from upstream GPL-3.0-only engine; see THIRD_PARTY_NOTICES.md.
package de.faserf.cinema.player

import java.util.Locale

/**
 * Mid-stream EOF recovery preventing premature end-of-playback on dropped HTTP connections.
 * Max [MAX_ATTEMPTS] in-place reloads; progress >= [PROGRESS_RESET_SECONDS] resets the budget.
 */
class SpuriousEofRecovery(
    private val maxAttempts: Int = MAX_ATTEMPTS,
    private val progressResetSeconds: Double = PROGRESS_RESET_SECONDS,
) {
    sealed interface Decision {
        data object RealEof : Decision
        data class ReloadInPlace(val resumeSeconds: Double, val attempt: Int) : Decision
    }

    private var attempts: Int = 0
    private var lastReloadAtSeconds: Double = -1.0

    fun reset() {
        attempts = 0
        lastReloadAtSeconds = -1.0
    }

    fun onProgress(positionSeconds: Double) {
        if (attempts > 0 && lastReloadAtSeconds >= 0.0 && positionSeconds - lastReloadAtSeconds >= progressResetSeconds) {
            attempts = 0
            lastReloadAtSeconds = -1.0
        }
    }

    fun onEof(
        positionSeconds: Double,
        durationSeconds: Double,
        isLive: Boolean,
        isDirectPlay: Boolean,
        isLocalFile: Boolean,
    ): Decision {
        if (isLocalFile || isLive) return Decision.RealEof
        if (!isDirectPlay && durationSeconds <= 0.0) return Decision.RealEof
        if (durationSeconds > 0.0 && positionSeconds >= (durationSeconds - EOF_TOLERANCE_SECONDS).coerceAtLeast(0.0)) {
            return Decision.RealEof
        }
        if (positionSeconds <= 1.0 || attempts >= maxAttempts) {
            return Decision.RealEof
        }
        attempts++
        lastReloadAtSeconds = positionSeconds
        return Decision.ReloadInPlace(resumeSeconds = positionSeconds, attempt = attempts)
    }

    companion object {
        const val MAX_ATTEMPTS = 2
        const val PROGRESS_RESET_SECONDS = 30.0
        const val EOF_TOLERANCE_SECONDS = 15.0
    }
}

/**
 * Breaks infinite FFmpeg reconnect hangs when a server repeatedly responds HTTP 503
 * before the first video frame arrives.
 */
class Http503Watchdog(
    private val timeoutMs: Long = TIMEOUT_MS,
    private val nowMs: () -> Long = { System.nanoTime() / 1_000_000L },
) {
    private var first503AtMs: Long? = null
    private var firstFrameSeen: Boolean = false

    fun reset() {
        first503AtMs = null
        firstFrameSeen = false
    }

    fun onFirstFrame() {
        firstFrameSeen = true
        first503AtMs = null
    }

    /** Returns true once elapsed pre-first-frame HTTP 503 retry time exceeds [timeoutMs]. */
    fun onLogLine(text: String): Boolean {
        if (firstFrameSeen) return false
        val has503 = HTTP_503_REGEX.containsMatchIn(text)
        if (!has503) return false
        val now = nowMs()
        val start = first503AtMs ?: now.also { first503AtMs = it }
        return now - start >= timeoutMs
    }

    companion object {
        const val TIMEOUT_MS = 20_000L
        private val HTTP_503_REGEX = Regex("""\b503\b|Service Unavailable""", RegexOption.IGNORE_CASE)
    }
}

/** Classifies raw playback errors into actionable categories and a single direct-play -> transcode offer. */
object PlaybackFailurePolicy {
    enum class Kind(val userMessage: String, val suggestTranscode: Boolean) {
        AUTH_EXPIRED("Session expired (HTTP 403). Sign in or refresh stream.", false),
        NOT_FOUND("Media not found on server (HTTP 404).", false),
        RATE_LIMITED("Server temporarily overloaded (HTTP 503/509). Try again shortly.", true),
        SERVER_ERROR("Server failed to serve stream (HTTP 500).", true),
        STREAM_INIT("Stream could not start decoding. Try transcoded playback.", true),
        GENERIC("Playback failed.", true),
    }

    data class Classification(
        val kind: Kind,
        val httpCode: Int?,
        val offerTranscodeFallback: Boolean,
    )

    private val HTTP_CODE_REGEX = Regex("""(?:HTTP\s*(?:error\s*)?|\bstatus[=: ]+)(\d{3})\b""", RegexOption.IGNORE_CASE)

    fun classify(
        rawError: String?,
        isDirectPlay: Boolean,
        transcodeAlreadyOffered: Boolean,
    ): Classification {
        val text = rawError.orEmpty()
        val lower = text.lowercase(Locale.ROOT)
        val code = HTTP_CODE_REGEX.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
        val kind = when {
            code == 401 || code == 403 || "403 forbidden" in lower -> Kind.AUTH_EXPIRED
            code == 404 || "404 not found" in lower -> Kind.NOT_FOUND
            code == 503 || code == 509 || "503" in lower || "bandwidth limit" in lower -> Kind.RATE_LIMITED
            code != null && code >= 500 -> Kind.SERVER_ERROR
            "stream_init" in lower || "failed to open" in lower || "codec" in lower -> Kind.STREAM_INIT
            else -> Kind.GENERIC
        }
        return Classification(
            kind = kind,
            httpCode = code,
            offerTranscodeFallback = isDirectPlay && !transcodeAlreadyOffered && kind.suggestTranscode,
        )
    }
}

/**
 * Pure coordinator for Live TV channel zapping:
 * tune replacement BEFORE closing the active tuner, and fall back to close -> retry -> restore
 * when a single-tuner backend rejects the concurrent open.
 */
object LiveZapCoordinator {
    sealed interface Result<out T> {
        data class Tuned<T>(val value: T, val closedPreviousFirst: Boolean) : Result<T>
        data class RestoredPrevious<T>(val previous: T, val failure: Throwable) : Result<T>
        data class Failed(val failure: Throwable) : Result<Nothing>
    }

    suspend fun <T> zap(
        previous: T?,
        openTarget: suspend () -> T,
        closeStream: suspend (T) -> Unit,
        reopenPrevious: suspend () -> T,
    ): Result<T> {
        val firstAttempt = runCatching { openTarget() }
        if (firstAttempt.isSuccess) {
            val tuned = firstAttempt.getOrThrow()
            if (previous != null && previous != tuned) runCatching { closeStream(previous) }
            return Result.Tuned(tuned, closedPreviousFirst = false)
        }
        val firstError = firstAttempt.exceptionOrNull() ?: IllegalStateException("Live tune failed")
        if (previous == null) return Result.Failed(firstError)
        runCatching { closeStream(previous) }
        val retryAfterClose = runCatching { openTarget() }
        if (retryAfterClose.isSuccess) {
            return Result.Tuned(retryAfterClose.getOrThrow(), closedPreviousFirst = true)
        }
        val restore = runCatching { reopenPrevious() }
        return if (restore.isSuccess) {
            Result.RestoredPrevious(restore.getOrThrow(), retryAfterClose.exceptionOrNull() ?: firstError)
        } else {
            Result.Failed(retryAfterClose.exceptionOrNull() ?: firstError)
        }
    }
}
