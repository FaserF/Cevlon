// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.cast

import de.faserf.cast.receivers.CastIdleReturnPolicy
import de.faserf.cast.receivers.ExternalCastPlaybackState
import de.faserf.cast.receivers.IncomingExternalCastEvent
import de.faserf.cast.receivers.NativeVirtualAppCastRouter
import de.faserf.cast.receivers.ProtocolTargetPreferences
import de.faserf.cast.receivers.VirtualAppCastTarget
import de.faserf.desktop.linux.LinuxMprisBridge
import de.faserf.desktop.linux.LinuxMprisMetadata
import de.faserf.desktop.linux.LinuxPlatform
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopRoute
import de.faserf.desktop.state.DesktopVideoItem
import de.faserf.desktop.state.seekAbsolute
import de.faserf.desktop.windows.WindowsSmtcBridge

/**
 * Spotify/SmartTube-style Cast dispatcher shared across Windows Desktop & Linux TV OS.
 *
 * Zero generic cast player UI: routes incoming casts directly into the native integrated
 * Virtual App (`VIDEO`, `MUSIC`, `CINEMA`), forwards all transport/queue/track controls,
 * and pushes live state back to YouTube Lounge, DLNA DMR, Windows SMTC, and Linux MPRIS.
 */
internal class DesktopVirtualAppCastDispatcher(
    private val controller: DesktopAppController,
    private val onWakeWindow: () -> Unit,
    private val onReturnToAmbient: () -> Unit = {},
) {
    @Volatile private var lastVideoId: String = ""
    @Volatile private var lastListId: String = ""
    @Volatile private var lastIdleSinceMs: Long = 0L

    fun currentPreferences(): ProtocolTargetPreferences {
        val p = controller.state.value.preferences
        return ProtocolTargetPreferences(
            youtubeTarget = VirtualAppCastTarget.fromWire(p.youtubeTargetApp),
            spotifyTarget = VirtualAppCastTarget.fromWire(p.spotifyTargetApp),
            dlnaTarget = VirtualAppCastTarget.fromWire(p.dlnaTargetApp),
            shortsTarget = VirtualAppCastTarget.fromWire(p.shortsTargetApp),
        )
    }

    fun currentPlaybackState(): ExternalCastPlaybackState {
        val st = controller.state.value
        val pb = st.playback
        val music = controller.musicController.state.value
        val track = st.activeTrack
        return ExternalCastPlaybackState(
            isPlaying = pb?.let { !it.paused } ?: music.isPlaying,
            isPaused = pb?.paused ?: (track != null && !music.isPlaying),
            positionMs = ((pb?.positionSeconds ?: 0.0) * 1000.0).toLong().takeIf { it > 0 } ?: (music.positionSec * 1000.0).toLong(),
            durationMs = ((pb?.durationSeconds ?: 0.0) * 1000.0).toLong().takeIf { it > 0 } ?: (track?.durationMs ?: 0L),
            volumePercent = (pb?.volume ?: 100.0).toInt().coerceIn(0, 100),
            muted = pb?.muted ?: false,
            currentUri = track?.streamUrl.orEmpty().ifBlank { track?.id.orEmpty() },
            currentTitle = pb?.title.orEmpty().ifBlank { track?.title.orEmpty() },
            activeVirtualApp = st.route.name.lowercase(),
            videoId = lastVideoId,
            listId = lastListId,
        )
    }

    fun dispatch(event: IncomingExternalCastEvent) {
        val prefs = currentPreferences()
        val p = controller.state.value.preferences
        when (event) {
            is IncomingExternalCastEvent.PlayYouTubeVideo -> {
                if (p.autoWakeOnCast) onWakeWindow()
                lastVideoId = event.videoId
                lastListId = event.listId
                lastIdleSinceMs = 0L
                val url = "https://www.youtube.com/watch?v=${event.videoId}"
                when (NativeVirtualAppCastRouter.resolveTarget(event, prefs)) {
                    VirtualAppCastTarget.CINEMA -> {
                        controller.navigate(DesktopRoute.CINEMA)
                        controller.playVideo(event.title.ifBlank { "YouTube" }, url)
                    }
                    else -> {
                        controller.navigate(DesktopRoute.VIDEO)
                        controller.videoController.playItem(
                            item = DesktopVideoItem(
                                id = event.videoId,
                                videoId = event.videoId,
                                title = event.title.ifBlank { "YouTube" },
                                watchUrl = url,
                            ),
                            startSeconds = event.startSeconds.toDouble(),
                        )
                    }
                }
            }
            is IncomingExternalCastEvent.PlayUrl -> {
                if (p.autoWakeOnCast) onWakeWindow()
                lastIdleSinceMs = 0L
                when (NativeVirtualAppCastRouter.resolveTarget(event, prefs)) {
                    VirtualAppCastTarget.MUSIC_HUB -> {
                        controller.navigate(DesktopRoute.MUSIC)
                        controller.playVideo(event.title.ifBlank { "Audio Cast" }, event.url)
                    }
                    VirtualAppCastTarget.VIDEO_HUB -> {
                        controller.navigate(DesktopRoute.VIDEO)
                        controller.playVideo(event.title.ifBlank { "Video Cast" }, event.url)
                    }
                    else -> {
                        controller.navigate(DesktopRoute.CINEMA)
                        controller.playVideo(event.title.ifBlank { "Cast Stream" }, event.url)
                    }
                }
            }
            is IncomingExternalCastEvent.Play -> {
                lastIdleSinceMs = 0L
                if (controller.state.value.playback?.paused == true) controller.togglePause()
            }
            is IncomingExternalCastEvent.Pause -> {
                lastIdleSinceMs = System.currentTimeMillis()
                if (controller.state.value.playback?.paused == false) controller.togglePause()
            }
            is IncomingExternalCastEvent.Stop -> {
                lastIdleSinceMs = System.currentTimeMillis()
                controller.stopPlayback()
            }
            is IncomingExternalCastEvent.SeekMs ->
                controller.seekAbsolute(event.positionMs / 1000.0)
            is IncomingExternalCastEvent.SetVolume -> {
                val cur = controller.state.value.playback?.volume ?: 100.0
                controller.adjustVolume(event.volumePercent.coerceIn(0, 100) - cur)
            }
            is IncomingExternalCastEvent.Next -> controller.musicController.next()
            is IncomingExternalCastEvent.Previous -> controller.musicController.previous()
            is IncomingExternalCastEvent.SetShuffle -> {
                if (controller.musicController.state.value.shuffle != event.enabled) {
                    controller.musicController.toggleShuffle()
                }
            }
            is IncomingExternalCastEvent.SetRepeat -> controller.musicController.cycleRepeatMode()
            is IncomingExternalCastEvent.QueueReorder ->
                controller.musicController.reorderQueue(event.fromIndex, event.toIndex)
            else -> Unit
        }
        syncOsMediaSurface()
    }

    fun tickReturnPolicy(castHost: DesktopExternalCastHost) {
        val st = currentPlaybackState()
        castHost.publishPlaybackState(st)
        syncOsMediaSurface()
        val p = controller.state.value.preferences
        if (!st.isPlaying) {
            if (lastIdleSinceMs == 0L) lastIdleSinceMs = System.currentTimeMillis()
            val policy = CastIdleReturnPolicy(
                returnToAmbientOnStopSec = p.returnToAmbientOnStopSec,
                returnToAmbientOnPauseSec = p.returnToAmbientOnPauseSec,
                returnInFullTvMode = p.returnInFullTvMode,
                returnInDesktopMode = p.returnInDesktopMode,
                autoWakeAndBringToFront = p.autoWakeOnCast,
            )
            val isCastOnly = p.castOnlyMode
            val isFullTv = !isCastOnly && p.uiMode.equals("tv", ignoreCase = true)
            if (NativeVirtualAppCastRouter.shouldReturnToAmbient(
                    isCastOnlyMode = isCastOnly,
                    isFullTvMode = isFullTv,
                    isDesktopMode = !isCastOnly && !isFullTv,
                    isPlaying = st.isPlaying,
                    isPaused = st.isPaused,
                    idleMs = System.currentTimeMillis() - lastIdleSinceMs,
                    policy = policy,
                )
            ) {
                lastIdleSinceMs = 0L
                onReturnToAmbient()
            }
        } else {
            lastIdleSinceMs = 0L
        }
    }

    private fun syncOsMediaSurface() {
        val p = controller.state.value.preferences
        if (!p.osMediaSyncEnabled) return
        val st = currentPlaybackState()
        val track = controller.state.value.activeTrack
        if (LinuxPlatform.isLinux()) {
            LinuxMprisBridge.syncMetadata(
                LinuxMprisMetadata(
                    title = st.currentTitle,
                    artist = track?.artist.orEmpty(),
                    album = track?.album.orEmpty(),
                    artworkUrl = track?.artworkUrl.orEmpty(),
                    isPlaying = st.isPlaying,
                    positionMs = st.positionMs,
                    durationMs = st.durationMs,
                    volumePercent = st.volumePercent,
                ),
                enabled = true,
            )
        } else {
            // Windows SMTC updates are driven by DesktopAppController's WindowsSmtcBridge instance.
        }
    }
}
