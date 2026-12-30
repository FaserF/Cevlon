// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import java.net.URI
import kotlin.math.max
import kotlin.math.min

/** Configurable Media3 buffer tiers aligned with device RAM headroom. */
enum class VideoBufferPreset(
    val label: String,
    val minBufferMs: Int,
    val maxBufferMs: Int,
    val bufferForPlaybackMs: Int,
    val bufferForPlaybackAfterRebufferMs: Int,
    val backBufferMs: Int,
) {
    LOW("Low (5s)", 5_000, 5_000, 1_500, 2_500, 2_000),
    MEDIUM("Medium (30s)", 15_000, 30_000, 2_500, 4_000, 10_000),
    HIGH("High (50s)", 25_000, 50_000, 2_500, 5_000, 20_000),
    HIGHEST("Highest (100s)", 50_000, 100_000, 3_000, 5_000, 30_000),
}

@OptIn(UnstableApi::class)
object VideoLoadControlFactory {
    /** Computes byte budget capped to `deviceRamBytes / 18` (bounded to 16..192 MB). */
    fun targetBufferBytes(preset: VideoBufferPreset, deviceRamBytes: Long): Int {
        if (preset != VideoBufferPreset.HIGHEST || deviceRamBytes <= 0L) return C.LENGTH_UNSET
        val slice = (deviceRamBytes / 18L).coerceIn(16L * 1024 * 1024, 192L * 1024 * 1024)
        return slice.toInt()
    }

    fun create(preset: VideoBufferPreset = VideoBufferPreset.MEDIUM, deviceRamBytes: Long = 0L): LoadControl {
        val builder = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                preset.minBufferMs,
                preset.maxBufferMs,
                preset.bufferForPlaybackMs,
                preset.bufferForPlaybackAfterRebufferMs,
            )
            .setBackBuffer(preset.backBufferMs, true)
        val cap = targetBufferBytes(preset, deviceRamBytes)
        if (cap != C.LENGTH_UNSET) builder.setTargetBufferBytes(cap)
        return builder.build()
    }
}

/** Blacklists broken adaptive tracks on HTTP 404/410/503 and uses capped linear retry backoff. */
@OptIn(UnstableApi::class)
class VideoLoadErrorHandlingPolicy(
    private val minLoadableRetryCount: Int = 3,
) : DefaultLoadErrorHandlingPolicy(minLoadableRetryCount) {

    override fun getFallbackSelectionFor(
        fallbackOptions: LoadErrorHandlingPolicy.FallbackOptions,
        loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo,
    ): LoadErrorHandlingPolicy.FallbackSelection? {
        val httpCode = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (httpCode != null && isTrackBlacklistCode(httpCode) &&
            fallbackOptions.isFallbackAvailable(LoadErrorHandlingPolicy.FALLBACK_TYPE_TRACK)
        ) {
            return LoadErrorHandlingPolicy.FallbackSelection(
                LoadErrorHandlingPolicy.FALLBACK_TYPE_TRACK,
                TRACK_BLACKLIST_MS,
            )
        }
        return super.getFallbackSelectionFor(fallbackOptions, loadErrorInfo)
    }

    override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
        val code = (loadErrorInfo.exception as? HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (code == 403 || code == 404 || code == 410) return C.TIME_UNSET
        return linearRetryBackoffMs(loadErrorInfo.errorCount)
    }

    companion object {
        const val TRACK_BLACKLIST_MS = 60_000L

        fun isTrackBlacklistCode(code: Int): Boolean = code == 404 || code == 410 || code == 503 || code == 500

        fun linearRetryBackoffMs(errorCount: Int): Long =
            (errorCount.coerceAtLeast(1) * 1_000L).coerceAtMost(5_000L)
    }
}

/** Detects upcoming signed stream URL expiration from the `expire=` query parameter. */
object VideoStreamExpiryMonitor {
    const val REFRESH_LEAD_SECONDS = 15L * 60L

    fun parseExpireEpochSeconds(url: String?): Long? {
        if (url.isNullOrBlank()) return null
        val query = runCatching { URI(url).rawQuery }.getOrNull() ?: url.substringAfter('?', "")
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val eq = pair.indexOf('=')
            if (eq > 0 && pair.substring(0, eq) == "expire") {
                return pair.substring(eq + 1).toLongOrNull()
            }
        }
        return null
    }

    fun shouldRefreshSoon(url: String?, nowEpochSeconds: Long, leadSeconds: Long = REFRESH_LEAD_SECONDS): Boolean {
        val expireAt = parseExpireEpochSeconds(url) ?: return false
        return expireAt - nowEpochSeconds <= leadSeconds
    }
}

/** Triggers recovery if `STATE_BUFFERING` stalls continuously past [timeoutMs]. */
class VideoBufferingStallWatchdog(
    private val timeoutMs: Long = 15_000L,
) {
    private var bufferingStartedAtMs: Long? = null
    private var firedForCurrentStall = false

    fun onState(isBuffering: Boolean, isPlayingIntent: Boolean, nowMs: Long): Boolean {
        if (!isBuffering || !isPlayingIntent) {
            bufferingStartedAtMs = null
            firedForCurrentStall = false
            return false
        }
        val start = bufferingStartedAtMs ?: nowMs.also { bufferingStartedAtMs = it }
        if (!firedForCurrentStall && nowMs - start >= timeoutMs) {
            firedForCurrentStall = true
            return true
        }
        return false
    }
}

/** Full video zoom/aspect modes replacing binary hardcoded 1.18x scaling. */
enum class VideoZoomMode(val label: String) {
    FIT("Fit"),
    FILL_CROP("Fill"),
    FIT_WIDTH("Fit W"),
    FIT_HEIGHT("Fit H"),
    STRETCH("Stretch"),
    CUSTOM_PCT("Custom"),
}

data class VideoTransform(val scaleX: Float, val scaleY: Float)

object VideoZoomMath {
    fun computeScale(
        mode: VideoZoomMode,
        videoWidth: Int,
        videoHeight: Int,
        viewWidth: Int,
        viewHeight: Int,
        customPercent: Int = 100,
    ): VideoTransform {
        if (videoWidth <= 0 || videoHeight <= 0 || viewWidth <= 0 || viewHeight <= 0) {
            val s = (customPercent.coerceIn(50, 200) / 100f)
            return if (mode == VideoZoomMode.CUSTOM_PCT) VideoTransform(s, s) else VideoTransform(1f, 1f)
        }
        val videoAspect = videoWidth.toFloat() / videoHeight.toFloat()
        val viewAspect = viewWidth.toFloat() / viewHeight.toFloat()
        return when (mode) {
            VideoZoomMode.FIT -> VideoTransform(1f, 1f)
            VideoZoomMode.FILL_CROP -> {
                val scale = max(viewAspect / videoAspect, videoAspect / viewAspect)
                VideoTransform(scale, scale)
            }
            VideoZoomMode.FIT_WIDTH -> {
                val scale = if (videoAspect < viewAspect) viewAspect / videoAspect else 1f
                VideoTransform(scale, scale)
            }
            VideoZoomMode.FIT_HEIGHT -> {
                val scale = if (videoAspect > viewAspect) videoAspect / viewAspect else 1f
                VideoTransform(scale, scale)
            }
            VideoZoomMode.STRETCH -> {
                val sx = if (videoAspect < viewAspect) viewAspect / videoAspect else 1f
                val sy = if (videoAspect > viewAspect) videoAspect / viewAspect else 1f
                VideoTransform(sx, sy)
            }
            VideoZoomMode.CUSTOM_PCT -> {
                val s = customPercent.coerceIn(50, 200) / 100f
                VideoTransform(s, s)
            }
        }
    }

    /** Progressive D-pad/hold seek step acceleration (10s -> 30s -> 60s). */
    fun acceleratedSeekStepMs(baseStepSec: Int, repeatCount: Int): Long {
        val base = baseStepSec.coerceIn(1, 60) * 1_000L
        return when {
            repeatCount >= 10 -> min(base * 6L, 60_000L)
            repeatCount >= 4 -> min(base * 3L, 30_000L)
            else -> base
        }
    }
}

/** End-of-video playback behavior modes. */
enum class PlaybackEndMode(val label: String) {
    AUTOPLAY_NEXT("Play Next"),
    REPEAT_ONE("Repeat One"),
    PAUSE_AT_END("Pause at End"),
    CLOSE_AT_END("Close Player"),
    SHUFFLE("Shuffle Queue"),
}
