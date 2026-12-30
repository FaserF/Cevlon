// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Learned per-track loudness envelope and beat-grid estimate for smart Automix transitions. */
data class TrackMixShape(
    val trackId: String,
    val estimatedBpm: Float = 0f,
    val integratedLufs: Float = -14f,
    val headQuietMs: Long = 0L,
    val tailQuietMs: Long = 0L,
    val albumId: String? = null,
    val trackNumber: Int = -1,
    val isPodcast: Boolean = false,
)

data class SmartMixPlan(
    val bypassCrossfade: Boolean,
    val crossfadeDurationMs: Long,
    val incomingTempoRatio: Float,
    val mixOutBeforeEndMs: Long,
)

/**
 * Clean-room loudness envelope meter and smart transition planner:
 * - Bypasses crossfade for consecutive tracks on the same album and for podcasts/speech.
 * - Computes bounded incoming tempo-match ratio (`±6%`).
 */
object TrackEnvelopeAndBeatPlanner {
    /** Computes RMS dBFS of a mono float frame. */
    fun rmsDbfs(samples: FloatArray): Float {
        if (samples.isEmpty()) return -96f
        var sum = 0.0
        for (s in samples) sum += s * s
        return (20.0 * log10(sqrt(sum / samples.size).coerceAtLeast(1e-5))).toFloat()
    }

    /** Estimates BPM from a sequence of onset energy values sampled at [frameRateHz] (60–180 BPM). */
    fun estimateBpmFromOnsets(onsets: FloatArray, frameRateHz: Float = 20f): Float {
        if (onsets.size < 40) return 0f
        val minLag = (frameRateHz * 60f / 180f).toInt().coerceAtLeast(2)
        val maxLag = (frameRateHz * 60f / 60f).toInt().coerceAtMost(onsets.size / 2)
        var bestLag = 0
        var bestScore = -1.0
        for (lag in minLag..maxLag) {
            val count = onsets.size - lag
            if (count <= 0) continue
            var corr = 0.0
            for (i in 0 until count) {
                corr += onsets[i] * onsets[i + lag]
            }
            val normCorr = corr / count.toDouble()
            if (normCorr > bestScore) {
                bestScore = normCorr
                bestLag = lag
            }
        }
        return if (bestLag > 0 && bestScore > 0.01) (frameRateHz * 60f / bestLag) else 0f
    }

    /** Plans transition parameters between [outgoing] and [incoming]. */
    fun planTransition(
        outgoing: TrackMixShape,
        incoming: TrackMixShape,
        userCrossfadeMs: Long,
    ): SmartMixPlan {
        val consecutiveAlbum = !outgoing.albumId.isNullOrBlank() &&
            outgoing.albumId == incoming.albumId &&
            outgoing.trackNumber > 0 &&
            incoming.trackNumber == outgoing.trackNumber + 1
        if (outgoing.isPodcast || incoming.isPodcast || consecutiveAlbum || userCrossfadeMs <= 0L) {
            return SmartMixPlan(
                bypassCrossfade = true,
                crossfadeDurationMs = 0L,
                incomingTempoRatio = 1.0f,
                mixOutBeforeEndMs = 0L,
            )
        }
        val tempoRatio = if (outgoing.estimatedBpm in 60f..180f && incoming.estimatedBpm in 60f..180f) {
            val raw = outgoing.estimatedBpm / incoming.estimatedBpm
            if (abs(raw - 1f) <= 0.08f) raw.coerceIn(0.94f, 1.06f) else 1.0f
        } else {
            1.0f
        }
        val mixOutMs = max(userCrossfadeMs, outgoing.tailQuietMs.coerceAtMost(12_000L))
        return SmartMixPlan(
            bypassCrossfade = false,
            crossfadeDurationMs = userCrossfadeMs.coerceIn(1_000L, 12_000L),
            incomingTempoRatio = tempoRatio,
            mixOutBeforeEndMs = mixOutMs,
        )
    }

    /** Computes linear ReplayGain/LUFS compensation gain clamped safely to `[-12 dB, +6 dB]`. */
    fun lufsCompensationGain(measuredLufs: Float, targetLufs: Float = -14f): Float {
        if (!measuredLufs.isFinite() || measuredLufs <= -60f) return 1.0f
        val deltaDb = (targetLufs - measuredLufs).coerceIn(-12f, 6f)
        return Math.pow(10.0, deltaDb / 20.0).toFloat()
    }
}
