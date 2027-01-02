// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.EcosystemGlueHelpers
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.TvRemoteSessionCoordinator
import app.flick.tv.cast.HandoffMediaBridger
import coil.compose.AsyncImage
import de.faserf.designsystem.media.FaserfOmnipresentMiniPlayer
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.MiniPlayerPresentation
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.TargetDeviceKind
import de.faserf.designsystem.media.classifyMediaControlKind
import de.faserf.designsystem.media.friendlyAppLabel
import de.faserf.designsystem.media.resolveNowPlayingEnvelope
import de.faserf.hamqtt.ActiveMediaSnapshot
import de.faserf.hamqtt.CrossDeviceSynergyBus
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.MediaSessionExclusionPolicy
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
        val kind = classifyMediaControlKind(
            packageName = "",
            source = NowPlayingSource.MUSIC,
            title = track.title,
            subtitle = track.artist,
            durationMs = musicUi.durationMs.coerceAtLeast(track.durationMs),
        )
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
            controlKind = kind,
            appLabel = "Music",
            canSeek = true,
            canHandoff = true,
        )
    }
    val videoEnv = videoUi?.activePlayingItem?.let { vid ->
        val snap = videoUi.nowPlayingSnapshot
        val resolvedPlaying = snap?.isPlaying ?: (videoUi.activePlayback != null && !videoUi.isPlayerMinimized)
        val resolvedPos = (snap?.positionMs ?: videoUi.activePositionMs).coerceAtLeast(0L)
        val resolvedDur = (snap?.durationMs ?: vid.durationMs).coerceAtLeast(0L)
        val vidId = vid.videoId.ifBlank { vid.id }
        val kind = classifyMediaControlKind(
            packageName = snap?.packageName.orEmpty(),
            source = NowPlayingSource.VIDEO,
            title = vid.title.ifBlank { snap?.title.orEmpty() },
            subtitle = vid.channelName.ifBlank { snap?.channelName.orEmpty() },
            durationMs = resolvedDur,
        )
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
            mediaId = vidId,
            streamUrl = vid.watchUrl,
            packageName = snap?.packageName.orEmpty(),
            canSwitchAudioVideo = true,
            canSkipPrev = false,
            canSkipNext = false,
            isRetained = !resolvedPlaying,
            canDismiss = true,
            sessionFingerprint = "video:$vidId",
            controlKind = kind,
            appLabel = friendlyAppLabel(snap?.packageName.orEmpty(), "Video"),
            canSeek = true,
            canHandoff = true,
        )
    } ?: videoUi?.nowPlayingSnapshot?.takeIf { it.title.isNotBlank() }?.let { snap ->
        val kind = classifyMediaControlKind(
            packageName = snap.packageName,
            source = NowPlayingSource.VIDEO,
            title = snap.title,
            subtitle = snap.channelName,
            durationMs = snap.durationMs,
        )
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
            isRetained = !snap.isPlaying,
            canDismiss = true,
            controlKind = kind,
            appLabel = friendlyAppLabel(snap.packageName, "Video"),
            canSeek = true,
            canHandoff = true,
            sessionFingerprint = "video:${snap.packageName}:${snap.title}",
        )
    }
    val cinemaEnv = cinema.toEnvelope()
    val systemExcluded = MediaSessionExclusionPolicy.shouldExclude(
        packageName = systemMedia.packageName,
        title = systemMedia.title,
        artist = systemMedia.artist,
        album = systemMedia.album,
    )
    val systemEnv = if (systemMedia.isActive && !systemExcluded) {
        val sysKind = classifyMediaControlKind(
            packageName = systemMedia.packageName,
            source = NowPlayingSource.SYSTEM_MEDIA,
            title = systemMedia.title,
            subtitle = listOf(systemMedia.artist, systemMedia.album).filter { it.isNotBlank() }.joinToString(" "),
            durationMs = systemMedia.durationMs,
        )
        NowPlayingEnvelope(
            source = NowPlayingSource.SYSTEM_MEDIA,
            title = systemMedia.title.ifBlank { "Now Playing" },
            subtitle = listOf(systemMedia.artist, systemMedia.album)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { friendlyAppLabel(systemMedia.packageName, "Media") },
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
            controlKind = sysKind,
            appLabel = friendlyAppLabel(systemMedia.packageName, "Media"),
            canSeek = sysKind != MediaControlKind.LIVE_TV,
            canHandoff = true,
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
    val onSeekDelta: (Long) -> Unit = {},
    val onCycleSpeed: () -> Unit = {},
    val onOpenHandoff: () -> Unit = {},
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
                    NowPlayingSource.REMOTE_DEVICE -> ecosystem.openOverlay(EcosystemOverlay.TvRemote)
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
                    NowPlayingSource.VIDEO -> {
                        if (!ecosystem.videoHubController.togglePlayPause()) {
                            LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                        }
                    }
                    NowPlayingSource.CINEMA -> {
                        if (!de.faserf.cinema.player.CinemaMediaSessionBridge.dispatchMediaCommand(context, "play_pause")) {
                            LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                        }
                    }
                    NowPlayingSource.REMOTE_DEVICE -> RemoteMediaSessionRepository.dispatchRemoteTogglePlayPause(ecosystem, envelope)
                    else -> LauncherNotificationListenerService.sendTransportCommand(context, "play_pause")
                }
            },
            onSkipPrevious = {
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> ecosystem.playbackController.skipPrevious()
                    NowPlayingSource.VIDEO -> {
                        if (!ecosystem.videoHubController.skipPrevious()) {
                            LauncherNotificationListenerService.sendTransportCommand(context, "previous")
                        }
                    }
                    NowPlayingSource.REMOTE_DEVICE -> RemoteMediaSessionRepository.dispatchRemoteSkip(ecosystem, envelope, "previous")
                    else -> LauncherNotificationListenerService.sendTransportCommand(context, "previous")
                }
            },
            onSkipNext = {
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> ecosystem.playbackController.skipNext()
                    NowPlayingSource.VIDEO -> {
                        if (!ecosystem.videoHubController.skipNext()) {
                            LauncherNotificationListenerService.sendTransportCommand(context, "next")
                        }
                    }
                    NowPlayingSource.REMOTE_DEVICE -> RemoteMediaSessionRepository.dispatchRemoteSkip(ecosystem, envelope, "next")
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
                RemoteMediaSessionRepository.dismissFingerprint(envelope.sessionFingerprint)
                when (envelope.source) {
                    NowPlayingSource.MUSIC -> {
                        if (ecosystem.playbackController.uiState.value.isPlaying) {
                            ecosystem.playbackController.togglePlayPause()
                        }
                    }
                    NowPlayingSource.CINEMA -> {
                        de.faserf.cinema.player.CinemaMediaSessionBridge.dispatchMediaCommand(context, "stop")
                        CinemaPlaybackBroadcastReceiver.clear()
                    }
                    NowPlayingSource.VIDEO -> ecosystem.videoHubController.dismissPlayer()
                    NowPlayingSource.SYSTEM_MEDIA -> LauncherNotificationListenerService.dismissCurrentMedia()
                    NowPlayingSource.REMOTE_DEVICE -> {
                        if (envelope.title.isBlank() || RemoteMediaSessionRepository.selectedDeviceId.value != null) {
                            RemoteMediaSessionRepository.selectDevice(null)
                        } else if (envelope.isPlaying) {
                            RemoteMediaSessionRepository.dispatchRemoteTogglePlayPause(ecosystem, envelope)
                        }
                    }
                    NowPlayingSource.NONE -> Unit
                }
            },
            onSeekDelta = { delta -> RemoteMediaSessionRepository.dispatchSeekDelta(context, ecosystem, envelope, delta) },
            onCycleSpeed = { RemoteMediaSessionRepository.dispatchCycleSpeed(context, ecosystem, envelope) },
            onOpenHandoff = { RemoteMediaSessionRepository.triggerHandoffPicker(ecosystem, envelope) },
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
    val context = LocalContext.current
    val localEnvelope = rememberActiveNowPlayingEnvelope(ecosystem)
    val systemMedia by LauncherNotificationListenerService.media.collectAsStateWithLifecycle()
    val remotePeers by CrossDeviceSynergyBus.remotePeers.collectAsStateWithLifecycle()
    val liveActivities by ecosystem.universalHandoff.liveActivities.collectAsStateWithLifecycle()
    val handoffTargets by ecosystem.universalHandoff.allTargets.collectAsStateWithLifecycle()
    val haSnap by ecosystem.haLiveRepo.state.collectAsStateWithLifecycle()
    val selectedDeviceId by RemoteMediaSessionRepository.selectedDeviceId.collectAsStateWithLifecycle()
    val dismissedFingerprints by RemoteMediaSessionRepository.dismissedFingerprints.collectAsStateWithLifecycle()
    val proactive by ecosystem.universalHandoff.proactiveSuggestion.collectAsStateWithLifecycle()
    val showExpandedSheet by RemoteMediaSessionRepository.expandedSheetOpen.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                RemoteMediaSessionRepository.closeExpandedSheet()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    LaunchedEffect(showExpandedSheet) {
        if (showExpandedSheet) ecosystem.universalHandoff.refreshAllTargets()
    }

    val cfg = ecosystem.configStore.current
    val isTvLocal = app.flick.tv.BuildConfig.TV_ONLY || de.faserf.common.DeviceModeHelper.isTvHardware(context)
    val allTargets = remember(localEnvelope, remotePeers, liveActivities, handoffTargets, haSnap.entities, cfg.deviceId, cfg.deviceName, cfg.pairedTvDeviceId, proactive) {
        RemoteMediaSessionRepository.buildAllTargets(
            localRaw = localEnvelope,
            remotePeers = remotePeers,
            liveActivities = liveActivities,
            localDeviceId = cfg.deviceId,
            localDeviceName = cfg.deviceName,
            suggestion = proactive,
            handoffTargets = handoffTargets,
            pairedTvDeviceId = cfg.pairedTvDeviceId,
            haMediaPlayers = haSnap.entities,
        )
    }
    val activeEnvelope = remember(allTargets, selectedDeviceId) {
        RemoteMediaSessionRepository.selectActiveEnvelope(allTargets, selectedDeviceId)
    }
    val resolvedArtwork = rememberSmartMediaArtwork(
        envelope = activeEnvelope,
        cfg = cfg,
        systemBitmap = systemMedia.artworkBitmap,
    )
    val computedSuggestion = remember(localEnvelope, activeEnvelope, handoffTargets, liveActivities, cfg.deviceId, cfg.deviceName, isTvLocal) {
        HandoffMediaBridger.computeProactiveSuggestion(
            localEnv = localEnvelope,
            remoteEnv = activeEnvelope.takeIf { it.targetDeviceKind != TargetDeviceKind.LOCAL },
            targets = handoffTargets,
            liveActivities = liveActivities,
            localDeviceId = cfg.deviceId,
            localDeviceName = cfg.deviceName,
            isTvLocal = isTvLocal,
            dismissedIds = emptySet(),
        )
    }
    androidx.compose.runtime.LaunchedEffect(computedSuggestion?.id) {
        ecosystem.universalHandoff.publishProactiveSuggestion(computedSuggestion)
    }
    androidx.compose.runtime.LaunchedEffect(activeEnvelope.sessionFingerprint, activeEnvelope.isPlaying) {
        if (activeEnvelope.isPlaying && activeEnvelope.sessionFingerprint in dismissedFingerprints) {
            RemoteMediaSessionRepository.clearDismissedFingerprint(activeEnvelope.sessionFingerprint)
        }
    }
    if (!activeEnvelope.isActive || activeEnvelope.sessionFingerprint in dismissedFingerprints) return

    val actions = rememberUnifiedMediaActions(ecosystem, activeEnvelope, onSwitchToVideo)
    val isRemote = activeEnvelope.targetDeviceKind != TargetDeviceKind.LOCAL
    val effectiveOpen = {
        if (presentation == MiniPlayerPresentation.PHONE_DOCK_ISLAND) RemoteMediaSessionRepository.openExpandedSheet()
        else actions.onOpenPlayer()
    }
    val effectiveToggle = {
        RemoteMediaSessionRepository.clearDismissedFingerprint(activeEnvelope.sessionFingerprint)
        if (isRemote) RemoteMediaSessionRepository.dispatchRemoteTogglePlayPause(ecosystem, activeEnvelope)
        else actions.onTogglePlayPause()
    }
    val effectivePrev = {
        if (isRemote) RemoteMediaSessionRepository.dispatchRemoteSkip(ecosystem, activeEnvelope, "previous")
        else actions.onSkipPrevious()
    }
    val effectiveNext = {
        if (isRemote) RemoteMediaSessionRepository.dispatchRemoteSkip(ecosystem, activeEnvelope, "next")
        else actions.onSkipNext()
    }
    val artworkSlot: (@Composable () -> Unit)? = if (resolvedArtwork.hasArtwork) {
        {
            SmartMediaArtworkImage(
                artwork = resolvedArtwork,
                contentDescription = activeEnvelope.title,
            )
        }
    } else null

    FaserfOmnipresentMiniPlayer(
        envelope = activeEnvelope,
        presentation = presentation,
        onOpenPlayer = effectiveOpen,
        onTogglePlayPause = effectiveToggle,
        onSkipPrevious = effectivePrev,
        onSkipNext = effectiveNext,
        onSwitchAudioVideo = actions.onSwitchAudioVideo,
        onOpenQuickRemote = onOpenQuickRemote,
        onDismiss = actions.onDismiss,
        artworkSlot = artworkSlot,
        onSeekDelta = { delta -> RemoteMediaSessionRepository.dispatchSeekDelta(context, ecosystem, activeEnvelope, delta) },
        onVolumeStep = { step -> RemoteMediaSessionRepository.dispatchVolumeStep(ecosystem, activeEnvelope, step) },
        onCycleSpeed = { RemoteMediaSessionRepository.dispatchCycleSpeed(context, ecosystem, activeEnvelope) },
        onOpenHandoff = { RemoteMediaSessionRepository.triggerHandoffPicker(ecosystem, activeEnvelope) },
        onProactiveHandoff = proactive?.let { sug -> { RemoteMediaSessionRepository.triggerProactiveSuggestion(ecosystem, sug) } },
        onCycleTarget = { delta -> RemoteMediaSessionRepository.cycleTarget(allTargets, delta) },
        availableTargetsCount = allTargets.size,
        modifier = modifier.padding(vertical = if (presentation == MiniPlayerPresentation.OVERLAY_BAR) 4.dp else 0.dp),
    )

    if (showExpandedSheet && presentation == MiniPlayerPresentation.PHONE_DOCK_ISLAND) {
        PhoneExpandedMediaSheet(
            ecosystem = ecosystem,
            targets = allTargets,
            active = activeEnvelope,
            onSelectTarget = { RemoteMediaSessionRepository.selectDevice(it) },
            onTogglePlayPause = effectiveToggle,
            onSkipPrev = effectivePrev,
            onSkipNext = effectiveNext,
            onSeekDelta = { delta -> RemoteMediaSessionRepository.dispatchSeekDelta(context, ecosystem, activeEnvelope, delta) },
            onVolumeStep = { step -> RemoteMediaSessionRepository.dispatchVolumeStep(ecosystem, activeEnvelope, step) },
            onCycleSpeed = { RemoteMediaSessionRepository.dispatchCycleSpeed(context, ecosystem, activeEnvelope) },
            onOpenHandoff = { RemoteMediaSessionRepository.triggerHandoffPicker(ecosystem, activeEnvelope) },
            onPullHere = { ecosystem.universalHandoff.requestPull(activeEnvelope.targetDeviceId) },
            onDismiss = { RemoteMediaSessionRepository.closeExpandedSheet() },
            onRemoteKey = { key -> RemoteMediaSessionRepository.dispatchRemoteKey(ecosystem, activeEnvelope, key) },
            onMute = { RemoteMediaSessionRepository.dispatchMute(ecosystem, activeEnvelope) },
            onOpenRemoteApp = { RemoteMediaSessionRepository.dispatchOpenActiveApp(ecosystem, activeEnvelope) },
            resolvedArtwork = resolvedArtwork,
        )
    }
}
