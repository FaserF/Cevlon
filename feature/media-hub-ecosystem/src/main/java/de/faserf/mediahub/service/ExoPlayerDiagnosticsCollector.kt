// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import androidx.media3.common.Format
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.analytics.AnalyticsListener
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Structured real-time telemetry snapshot backing the rich "Stats for Nerds" sheet. */
data class PlaybackDiagnosticsSnapshot(
    val codecMime: String = "—",
    val decoderName: String = "—",
    val isHardwareDecoder: Boolean = false,
    val sampleRateHz: Int = 0,
    val channelCount: Int = 0,
    val bitrateBps: Int = 0,
    val measuredBandwidthBps: Long = 0L,
    val bufferAheadMs: Long = 0L,
    val audioUnderrunCount: Int = 0,
    val sourceOrigin: String = "Network",
    val losslessVerdict: LosslessIntegrityVerdict = LosslessIntegrityVerdict.CHECKING,
) {
    fun toDisplayRows(): List<Pair<String, String>> = listOf(
        "Codec / MIME" to codecMime,
        "Decoder" to "$decoderName (${if (isHardwareDecoder) "HW" else "SW"})",
        "Audio Format" to if (sampleRateHz > 0) "${sampleRateHz / 1000.0} kHz · ${channelCount}ch" else "—",
        "Bitrate" to if (bitrateBps > 0) "${bitrateBps / 1000} kbps" else "—",
        "Est. Bandwidth" to if (measuredBandwidthBps > 0) "${measuredBandwidthBps / 1000} kbps" else "—",
        "Buffer Health" to "${bufferAheadMs / 1000.0} s",
        "Audio Underruns" to audioUnderrunCount.toString(),
        "Source Origin" to sourceOrigin,
        "Integrity" to "${losslessVerdict.label} — ${losslessVerdict.detail}",
    )
}

/** Captures live ExoPlayer decoder, bandwidth, buffer, and underrun metrics via [AnalyticsListener]. */
@UnstableApi
class ExoPlayerDiagnosticsCollector : AnalyticsListener {
    private val _snapshot = MutableStateFlow(PlaybackDiagnosticsSnapshot())
    val snapshot: StateFlow<PlaybackDiagnosticsSnapshot> = _snapshot.asStateFlow()

    fun updateBufferAndOrigin(bufferAheadMs: Long, origin: String, verdict: LosslessIntegrityVerdict) {
        _snapshot.value = _snapshot.value.copy(
            bufferAheadMs = bufferAheadMs.coerceAtLeast(0L),
            sourceOrigin = origin,
            losslessVerdict = verdict,
        )
    }

    override fun onAudioInputFormatChanged(
        eventTime: AnalyticsListener.EventTime,
        format: Format,
        decoderReuseEvaluation: DecoderReuseEvaluation?,
    ) {
        _snapshot.value = _snapshot.value.copy(
            codecMime = format.sampleMimeType ?: format.containerMimeType ?: "—",
            sampleRateHz = format.sampleRate.coerceAtLeast(0),
            channelCount = format.channelCount.coerceAtLeast(0),
            bitrateBps = format.bitrate.coerceAtLeast(0),
        )
    }

    override fun onAudioDecoderInitialized(
        eventTime: AnalyticsListener.EventTime,
        decoderName: String,
        initializedTimestampMs: Long,
        initializationDurationMs: Long,
    ) {
        val hw = !decoderName.startsWith("c2.android.", true) && !decoderName.startsWith("OMX.google.", true)
        _snapshot.value = _snapshot.value.copy(decoderName = decoderName, isHardwareDecoder = hw)
    }

    override fun onBandwidthEstimate(
        eventTime: AnalyticsListener.EventTime,
        totalLoadTimeMs: Int,
        totalBytesLoaded: Long,
        bitrateEstimate: Long,
    ) {
        _snapshot.value = _snapshot.value.copy(measuredBandwidthBps = bitrateEstimate.coerceAtLeast(0L))
    }

    override fun onAudioUnderrun(
        eventTime: AnalyticsListener.EventTime,
        bufferSize: Int,
        bufferSizeMs: Long,
        elapsedSinceLastFeedMs: Long,
    ) {
        _snapshot.value = _snapshot.value.copy(audioUnderrunCount = _snapshot.value.audioUnderrunCount + 1)
    }
}
