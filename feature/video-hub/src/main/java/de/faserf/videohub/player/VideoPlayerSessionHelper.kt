// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.player

import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.PlayerMessage
import de.faserf.videoengine.SponsorAction
import de.faserf.videoengine.SponsorCategory
import de.faserf.videoengine.SponsorSegment
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videohub.VideoHubController

/**
 * Pure/Media3 playback session helpers extracted from [NativeVideoPlayerScreen]:
 * exact [ExoPlayer.createMessage] SponsorBlock scheduling, watch-time pingbacks,
 * and silent HTTP 403/410 URL-expiry recovery preserving playback position.
 */
@OptIn(UnstableApi::class)
internal object VideoPlayerSessionHelper {
    const val MAX_URL_RECOVERY_ATTEMPTS = 2

    fun scheduleSponsorBlockMessages(
        player: ExoPlayer,
        segments: List<SponsorSegment>,
        policy: Map<SponsorCategory, SponsorAction>,
        skippedUuids: MutableSet<String>,
        onAutoSkip: (segment: SponsorSegment, originMs: Long) -> Unit,
        onToast: (segment: SponsorSegment) -> Unit,
    ): List<PlayerMessage> {
        if (segments.isEmpty()) return emptyList()
        val looper = Looper.getMainLooper()
        val scheduled = mutableListOf<PlayerMessage>()
        segments.forEach { seg ->
            val action = policy[seg.category] ?: seg.category.defaultAction
            if (action != SponsorAction.AUTO_SKIP && action != SponsorAction.TOAST) return@forEach
            val targetStartMs = (seg.startSec * 1000.0).toLong().coerceAtLeast(0L)
            val msg = player.createMessage { _, _ ->
                if (!skippedUuids.add(seg.uuid)) return@createMessage
                if (action == SponsorAction.AUTO_SKIP) {
                    val origin = player.currentPosition.coerceAtLeast(0L)
                    val endMs = (seg.endSec * 1000.0).toLong().coerceAtLeast(origin)
                    player.seekTo(endMs)
                    onAutoSkip(seg, origin)
                } else {
                    onToast(seg)
                }
            }
                .setLooper(looper)
                .setPosition(targetStartMs)
                .setDeleteAfterDelivery(false)
                .send()
            scheduled.add(msg)
        }
        return scheduled
    }

    fun cancelSponsorMessages(messages: List<PlayerMessage>) {
        messages.forEach { msg ->
            runCatching { msg.cancel() }
        }
    }

    suspend fun reportWatchTimeSafely(
        controller: VideoHubController,
        bundle: VideoPlaybackBundle,
        positionMs: Long,
        startMs: Long,
        durationMs: Long,
        state: String,
        incognito: Boolean,
    ) {
        if (incognito || bundle.playbackTrackingUrl.isBlank()) return
        runCatching {
            controller.reportWatchTime(
                videoId = bundle.videoId,
                playbackTrackingUrl = bundle.playbackTrackingUrl,
                positionSec = (positionMs / 1000L).coerceAtLeast(0L),
                startSec = (startMs / 1000L).coerceAtLeast(0L),
                totalDurationSec = (durationMs / 1000L).coerceAtLeast(0L),
                state = state,
                incognito = false,
            )
        }
    }

    suspend fun recoverExpiredUrl(
        controller: VideoHubController,
        videoId: String,
        settings: VideoSettingsConfig,
        attempt: Int,
    ): VideoPlaybackBundle? {
        if (attempt >= MAX_URL_RECOVERY_ATTEMPTS || videoId.isBlank()) return null
        return runCatching { controller.resolvePlaybackBundle(videoId, settings) }.getOrNull()
    }
}
