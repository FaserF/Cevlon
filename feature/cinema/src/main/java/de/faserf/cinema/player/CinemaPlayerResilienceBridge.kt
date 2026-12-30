// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.player

import de.faserf.cinema.engine.mpv.EngineState
import de.faserf.cinema.engine.mpv.MpvEngineEvents
import de.faserf.common.FaserfLogger

/**
 * Runtime glue holding [SpuriousEofRecovery], [Http503Watchdog], and transcode-offer state
 * for a single playback item inside [CinemaPlayerController].
 */
internal class CinemaPlayerResilienceBridge(
    private val onReloadAt: (resumeMs: Long) -> Unit,
    private val onForceError: (message: String, offerTranscode: Boolean) -> Unit,
) {
    private val eofRecovery = SpuriousEofRecovery()
    private val http503Watchdog = Http503Watchdog()
    private var transcodeOfferedForItem = false

    fun resetForNewItem() {
        eofRecovery.reset()
        http503Watchdog.reset()
        transcodeOfferedForItem = false
    }

    fun engineEvents(): MpvEngineEvents = object : MpvEngineEvents {
        override fun onPlaying() {
            http503Watchdog.onFirstFrame()
        }

        override fun onLogError(prefix: String, redactedText: String) {
            if (http503Watchdog.onLogLine(redactedText)) {
                FaserfLogger.w(TAG, "HTTP 503 watchdog tripped on [$prefix]: $redactedText")
                val classified = PlaybackFailurePolicy.classify("HTTP 503", isDirectPlay = true, transcodeOfferedForItem)
                if (classified.offerTranscodeFallback) transcodeOfferedForItem = true
                onForceError(classified.kind.userMessage, classified.offerTranscodeFallback)
            }
        }

        override fun onDecodeStallFail() {
            onForceError("Video decoder stalled after software fallback.", false)
        }
    }

    fun onProgress(state: EngineState) {
        if (state.positionSeconds > 0.05) {
            http503Watchdog.onFirstFrame()
            eofRecovery.onProgress(state.positionSeconds)
        }
    }

    /** Returns true when EOF was intercepted and an in-place reload was scheduled. */
    fun handlePotentialSpuriousEof(
        state: EngineState,
        isLive: Boolean,
        isDirectPlay: Boolean,
        isLocalFile: Boolean,
    ): Boolean {
        if (!state.eof) return false
        return when (
            val decision = eofRecovery.onEof(
                positionSeconds = state.positionSeconds,
                durationSeconds = state.durationSeconds,
                isLive = isLive,
                isDirectPlay = isDirectPlay,
                isLocalFile = isLocalFile,
            )
        ) {
            SpuriousEofRecovery.Decision.RealEof -> false
            is SpuriousEofRecovery.Decision.ReloadInPlace -> {
                val resumeMs = (decision.resumeSeconds * 1000.0).toLong().coerceAtLeast(0L)
                FaserfLogger.w(TAG, "Spurious EOF at ${decision.resumeSeconds}s; reload #${decision.attempt}")
                onReloadAt(resumeMs)
                true
            }
        }
    }

    fun classifyError(rawError: String?, isDirectPlay: Boolean): PlaybackFailurePolicy.Classification {
        val classified = PlaybackFailurePolicy.classify(rawError, isDirectPlay, transcodeOfferedForItem)
        if (classified.offerTranscodeFallback) transcodeOfferedForItem = true
        return classified
    }

    private companion object {
        const val TAG = "CinemaResilience"
    }
}
