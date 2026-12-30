// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.engine.mpv

import com.edde746.mpv.GpuVoPolicy
import kotlin.math.abs

/**
 * Tracks playback progress against a monotonic clock to detect silent decoder stalls
 * via [GpuVoPolicy.decodeStall] (HW -> SW fallback once, then fail).
 */
class MpvDecodeStallMonitor(
    private val nowSeconds: () -> Double = { System.nanoTime() / 1_000_000_000.0 },
) {
    @Volatile private var lastPos: Double = Double.NaN
    @Volatile private var lastChangeAt: Double = Double.NaN
    @Volatile private var softwareFallbackUsed: Boolean = false
    @Volatile private var activeLoadId: Long = -1L

    @Synchronized
    fun reset(loadId: Long) {
        activeLoadId = loadId
        lastPos = Double.NaN
        lastChangeAt = Double.NaN
        softwareFallbackUsed = false
    }

    @Synchronized
    fun markSoftwareFallbackUsed() {
        softwareFallbackUsed = true
        lastChangeAt = nowSeconds()
    }

    @Synchronized
    fun evaluate(state: EngineState, videoCacheSeconds: Double?): GpuVoPolicy.DecodeStall {
        if (state.loadId != activeLoadId) reset(state.loadId)
        val now = nowSeconds()
        if (!state.loaded || state.paused || state.buffering || state.eof) {
            lastPos = state.positionSeconds
            lastChangeAt = now
            return GpuVoPolicy.DecodeStall.NONE
        }
        val moved = lastPos.isNaN() || abs(state.positionSeconds - lastPos) > 0.01
        if (moved || lastChangeAt.isNaN()) {
            lastPos = state.positionSeconds
            lastChangeAt = now
            return GpuVoPolicy.DecodeStall.NONE
        }
        val unchanged = (now - lastChangeAt).coerceAtLeast(0.0)
        val hwAllowed = !softwareFallbackUsed && !state.hwdec.isNullOrBlank() && state.hwdec != "no"
        val sample = GpuVoPolicy.DecodeSample(
            position = state.positionSeconds,
            restarts = if (softwareFallbackUsed) 1 else 0,
            videoReaderPts = null,
            restartPending = false,
            paused = state.paused,
            pausedForCache = state.buffering,
            eof = state.eof,
        )
        return GpuVoPolicy.decodeStall(sample, unchanged, videoCacheSeconds, hwAllowed)
    }
}
