// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

/**
 * Pure-JVM click arbiter preventing single-click play/pause flicker when a user double-clicks
 * to toggle fullscreen on desktop video surfaces.
 */
class ClickArbiter(
    private val doubleClickWindowMs: Long = 260L,
) {
    private var hasLastClick: Boolean = false
    private var lastClickMs: Long = 0L

    /**
     * Records a pointer click at [nowMs]. Returns `true` for a confirmed double-click.
     * Single-click callers should schedule [doubleClickWindowMs] delay and check [isStillPending].
     */
    fun registerClick(nowMs: Long): Boolean {
        return if (hasLastClick && (nowMs - lastClickMs) in 0..doubleClickWindowMs) {
            hasLastClick = false
            true
        } else {
            hasLastClick = true
            lastClickMs = nowMs
            false
        }
    }

    fun isStillPending(clickMs: Long): Boolean = hasLastClick && lastClickMs == clickMs

    fun consumePending(clickMs: Long): Boolean =
        if (hasLastClick && lastClickMs == clickMs) {
            hasLastClick = false
            true
        } else {
            false
        }
}

/** Desktop video transform state (zoom, 90° rotation steps, horizontal flip). */
data class VideoTransformState(
    val zoom: Float = 1.0f,
    val rotationDeg: Int = 0,
    val flipHorizontal: Boolean = false,
) {
    fun nextZoom(): VideoTransformState = copy(
        zoom = when {
            zoom < 1.24f -> 1.25f
            zoom < 1.49f -> 1.5f
            zoom < 1.99f -> 2.0f
            else -> 1.0f
        },
    )

    fun rotateNext(): VideoTransformState = copy(rotationDeg = (rotationDeg + 90) % 360)
    fun toggleFlip(): VideoTransformState = copy(flipHorizontal = !flipHorizontal)

    fun toMpvProperties(): Map<String, String> {
        val safeZoom = if (zoom.isFinite() && zoom > 0f) zoom.toDouble() else 1.0
        return mapOf(
            "video-zoom" to String.format(java.util.Locale.US, "%.3f", kotlin.math.ln(safeZoom) / kotlin.math.ln(2.0)),
            "video-rotate" to rotationDeg.toString(),
        )
    }

    /** Returns a labeled mpv `vf` command so horizontal flip never clobbers unrelated video filters. */
    fun hflipCommand(): List<String> =
        if (flipHorizontal) listOf("vf", "add", HFLIP_FILTER)
        else listOf("vf", "remove", HFLIP_FILTER_LABEL)

    companion object {
        const val HFLIP_FILTER_LABEL = "@cevlon_hflip"
        const val HFLIP_FILTER = "$HFLIP_FILTER_LABEL:hflip"
    }
}

/** Maps SponsorBlock segments onto normalized [0..1] scrubber bar fractions. */
data class ScrubberSegmentMarker(
    val startRatio: Float,
    val endRatio: Float,
    val category: String,
    val startSec: Double,
    val endSec: Double,
)

fun mapSponsorSegmentsToBar(
    segments: List<Triple<Double, Double, String>>,
    durationSec: Double,
): List<ScrubberSegmentMarker> {
    if (!durationSec.isFinite() || durationSec <= 0.0) return emptyList()
    return segments.mapNotNull { (s, e, cat) ->
        if (!s.isFinite() || !e.isFinite() || e <= s || s >= durationSec || e <= 0.0) return@mapNotNull null
        val r0 = (s / durationSec).toFloat().coerceIn(0f, 1f)
        val r1 = (e / durationSec).toFloat().coerceIn(r0, 1f)
        ScrubberSegmentMarker(r0, r1, cat, s, e)
    }
}
