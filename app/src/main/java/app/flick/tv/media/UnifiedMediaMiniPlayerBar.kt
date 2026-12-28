// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.EcosystemGlueHelpers
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.TvRemoteSessionCoordinator
import coil.compose.AsyncImage
import de.faserf.designsystem.media.FaserfOmnipresentMiniPlayer
import de.faserf.designsystem.media.MiniPlayerPresentation
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.resolveNowPlayingEnvelope
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.ActiveMediaSnapshot
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.videohub.VideoHubUiState

/**
 * Pure builder translating Music Hub, Video Hub, Cinema IPC, and System MediaSession snapshots
 * into a single canonical [NowPlayingEnvelope].
 */
internal fun buildUnifiedNowPlayingEnvelope(
    musicUi: NativePlayerUiState?,
    videoUi: VideoHubUiState?,
    cinema: CinemaPlaybackSnapshot,
    systemMedia: ActiveMediaSnapshot,
): NowPlayingEnvelope {
    val musicEnv = musicUi?.track?.let { track ->
        NowPlayingEnvelope(
            source = NowPlayingSource.MUSIC,
            title = track.title,
            subtitle = listOf(track.artist, "Music").filter { it.isNotBlank() }.joinToString(" · "),
            artworkUrl = track.artworkUrl,
            isPlaying = musicUi.isPlaying,
            positionMs = musicUi.positionMs.coerceAtLeast(0L),
            durationMs = musicUi.durationMs.coerceAtLeast(track.durationMs).coerceAtLeast(0L),
            mediaId = track.id,
            canSwitchAudioVideo = true,
            canSkipPrev = true,
            canSkipNext = true,
            isRetained = !musicUi.isPlaying,
            canDismiss = true,
            sessionFingerprint = "music:${track.id}:${track.title}",
        )
    }
    val videoEnv = videoUi?.activePlayingItem?.let { vid ->
        val snap = videoUi.nowPlayingSnapshot
        val resolvedPlaying = snap?.isPlaying ?: (videoUi.activePlayback != null && !videoUi.isPlayerMinimized)
        val resolvedPos = (snap?.positionMs ?: videoUi.activePositionMs).coerceAtLeast(0L)
        val resolvedDur = (snap?.durationMs ?: vid.durationMs).coerceAtLeast(0L)
        NowPlayingEnvelope(
            source = NowPlayingSource.VIDEO,
            title = vid.title.ifBlank { snap?.title.orEmpty() },
            subtitle = listOf(vid.channelName.ifBlank { snap?.channelName.orEmpty() }, "Video")
                .filter { it.isNotBlank() }
                .joinToString(" · "),
            artworkUrl = vid.thumbnailUrl.ifBlank { snap?.artworkUrl.orEmpty() },
            isPlaying = resolvedPlaying,
            positionMs = resolvedPos,
            durationMs = resolvedDur,
            mediaId = vid.videoId.ifBlank { vid.id },
            streamUrl = vid.watchUrl,
            canSwitchAudioVideo = true,
            canSkipPrev = false,
            canSkipNext = false,
            isRetained = !resolvedPlaying,
            canDismiss = true,
            sessionFingerprint = "video:${vid.videoId.ifBlank { vid.id }}",
        )
    } ?: videoUi?.nowPlayingSnapshot?.takeIf { it.title.isNotBlank() }?.let { snap ->
        NowPlayingEnvelope(
            source = NowPlayingSource.VIDEO,
            title = snap.title,
            subtitle = listOf(snap.channelName, "Video").filter { it.isNotBlank() }.joinToString(" · "),
            artworkUrl = snap.artworkUrl,
            isPlaying = snap.isPlaying,
            positionMs = snap.positionMs.coerceAtLeast(0L),
            durationMs = snap.durationMs.coerceAtLeast(0L),
            packageName = snap.packageName,
            canSwitchAudioVideo = false,
        )
    }
    val cinemaEnv = cinema.toEnvelope()
    val systemEnv = if (systemMedia.isActive) {
        NowPlayingEnvelope(
            source = NowPlayingSource.SYSTEM_MEDIA,
            title = systemMedia.title.ifBlank { "Now Playing" },
            subtitle = listOf(systemMedia.artist, systemMedia.album)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "Media" },
            artworkUrl = systemMedia.artworkUri,
            isPlaying = systemMedia.state == "playing",
            positionMs = systemMedia.positionMs.coerceAtLeast(0L),
            durationMs = systemMedia.durationMs.coerceAtLeast(0L),
            packageName = systemMedia.packageName,
            canSwitchAudioVideo = false,
            canSkipPrev = systemMedia.canSkipPrev,
            canSkipNext = systemMedia.canSkipNext,
            isRetained = systemMedia.isRetained,
            canDismiss = true,
            sessionFingerprint = systemMedia.sessionFingerprint.ifBlank {
                "sys:${systemMedia.packageName}:${systemMedia.title}"
            },
        )
    } else null

    return resolveNowPlayingEnvelope(
        music = musicEnv,
        video = videoEnv,
        cinema = cinemaEnv,
        systemMedia = systemEnv,
    )
}

@Composable
internal fun rememberActiveNowPlayingEnvelope(
    ecosystem: FaserfEcosystemHost,
): NowPlayingEnvelope {
    val context = LocalContext.current
    DisposableEffect(context) {
        val receiver = CinemaPlaybackBroadcastReceiver.register(context)
        onDispose { CinemaPlaybackBroadcastReceiver.unregister(context, receiver) }
    }
    val musicUi by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    val videoUi by ecosystem.videoHubController.uiState.collectAsStateWithLifecycle()
    val cinema by CinemaPlaybackBroadcastReceiver.state.collectAsStateWithLifecycle()
    val systemMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()

    return remember(musicUi, videoUi, cinema, systemMedia) {
        buildUnifiedNowPlayingEnvelope(musicUi, videoUi, cinema, systemMedia)
    }
}

/**
 * Reusable action bundle driving Split Hero Stage, Continue lead card, Header pill, and Overlay bar
 * from one unified dispatch path.
 */
data class UnifiedMediaActions(
    val onOpenPlayer: () -> Unit,
    val onTogglePlayPause: () -> Unit,
    val onSkipPrevious: () -> Unit,
    val onSkipNext: () -> Unit,
    val onSwitchAudioVideo: () -> Unit,
    val onDismiss: () -> Unit,
)

@Composable
internal fun rememberUnifiedMediaActions(
    ecosystem: FaserfEcosystemHost,
    envelope: NowPlayingEnvelope,
    onSwitchToVideo: (() -> Unit)? = null,
): UnifiedMediaActions {
    val context = LocalContext.current
    return remember(ecosystem, envelope, onSwitchToVideo, context) {
        UnifiedMediaActions(
            onOpenPlayer = {
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> ecosystem.openOverlay(EcosystemOverlay.Music)
                    NowPlayingSource.VIDEO -> onSwitchToVideo?.invoke()
                        ?: ecosystem.openVideoOrBridge(envelope.mediaId.ifBlank { null })
                    NowPlayingSource.CINEMA -> ecosystem.openOverlay(
                        EcosystemOverlay.Cinema(initialItemId = envelope.mediaId.ifBlank { null }),
                    )
                    NowPlayingSource.SYSTEM_MEDIA, NowPlayingSource.NONE -> {
                        if (!LauncherNotificationListenerService.openActiveApp(context)) {
                            ecosystem.openOverlay(EcosystemOverlay.Music)
                        }
                    }
                }
            },
            onTogglePlayPause = {
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> ecosystem.playbackController.togglePlayPause()
                    else -> LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                }
            },
            onSkipPrevious = {
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> ecosystem.playbackController.skipPrevious()
                    else -> LauncherNotificationListenerService.sendTransportCommand(context, "previous")
                }
            },
            onSkipNext = {
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> ecosystem.playbackController.skipNext()
                    else -> LauncherNotificationListenerService.sendTransportCommand(context, "next")
                }
            },
            onSwitchAudioVideo = {
                when (envelope.source) {
                    NowPlayingSource.VIDEO -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(
                        ecosystem = ecosystem,
                        videoId = envelope.mediaId,
                        title = envelope.title,
                        streamUrl = envelope.streamUrl,
                    )
                    NowPlayingSource.MUSIC -> onSwitchToVideo?.invoke()
                        ?: ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video"))
                    else -> ecosystem.openOverlay(EcosystemOverlay.Media(initialTab = "video"))
                }
            },
            onDismiss = {
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> {
                        if (ecosystem.playbackController.uiState.value.isPlaying) {
                            ecosystem.playbackController.togglePlayPause()
                        }
                    }
                    NowPlayingSource.CINEMA -> CinemaPlaybackBroadcastReceiver.clear()
                    NowPlayingSource.VIDEO -> ecosystem.videoHubController.dismissPlayer()
                    NowPlayingSource.SYSTEM_MEDIA -> LauncherNotificationListenerService.dismissCurrentMedia()
                    NowPlayingSource.NONE -> Unit
                }
            },
        )
    }
}

/**
 * Omnipresent Now Playing Mini-Player mounted inside `FaserfMediaShell.miniPlayerSlot`,
 * `FaserfOverlayHost` overlays, TV Top Bar, and Phone Dock Island.
 */
@Composable
fun UnifiedMediaMiniPlayerBar(
    ecosystem: FaserfEcosystemHost,
    onSwitchToVideo: (() -> Unit)? = null,
    presentation: MiniPlayerPresentation = MiniPlayerPresentation.OVERLAY_BAR,
    onOpenQuickRemote: (() -> Unit)? = { TvRemoteSessionCoordinator.toggleFloatingRemote() },
    modifier: Modifier = Modifier,
) {
    val envelope = rememberActiveNowPlayingEnvelope(ecosystem)
    if (!envelope.isActive) return
    val actions = rememberUnifiedMediaActions(ecosystem, envelope, onSwitchToVideo)

    val artworkSlot: (@Composable () -> Unit)? = if (envelope.artworkUrl.isNotBlank()) {
        {
            AsyncImage(
                model = envelope.artworkUrl,
                contentDescription = envelope.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
            )
        }
    } else null

    FaserfOmnipresentMiniPlayer(
        envelope = envelope,
        presentation = presentation,
        onOpenPlayer = actions.onOpenPlayer,
        onTogglePlayPause = actions.onTogglePlayPause,
        onSkipPrevious = actions.onSkipPrevious,
        onSkipNext = actions.onSkipNext,
        onSwitchAudioVideo = actions.onSwitchAudioVideo,
        onOpenQuickRemote = onOpenQuickRemote,
        onDismiss = actions.onDismiss,
        artworkSlot = artworkSlot,
        modifier = modifier.padding(vertical = if (presentation == MiniPlayerPresentation.OVERLAY_BAR) 4.dp else 0.dp),
    )
}
