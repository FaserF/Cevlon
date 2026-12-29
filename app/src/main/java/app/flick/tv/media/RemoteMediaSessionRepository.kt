// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import android.content.Context
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.TvRemoteSessionCoordinator
import app.flick.tv.cast.HandoffDirection
import app.flick.tv.cast.HandoffMediaBridger
import app.flick.tv.cast.ProactiveHandoffSuggestion
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.TargetDeviceKind
import de.faserf.designsystem.media.classifyMediaControlKind
import de.faserf.designsystem.media.friendlyAppLabel
import de.faserf.hamqtt.CrossDeviceSynergyBus
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.PeerDeviceState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Unifies local playback with remote paired TV/Desktop sessions (including 3rd-party TV apps
 * like Jellyfin, SmartTube, Netflix, Spotify, YouTube via `CrossDeviceSynergyBus`, Companion WS
 * vitals, and `UniversalHandoffCoordinator.liveActivities`) and routes adaptive commands.
 */
object RemoteMediaSessionRepository {
    private val _selectedDeviceId = MutableStateFlow<String?>(null)
    val selectedDeviceId: StateFlow<String?> = _selectedDeviceId.asStateFlow()

    private val _speedIndex = MutableStateFlow(1) // 1.0f default
    private val SPEED_STEPS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    fun currentSpeed(): Float = SPEED_STEPS.getOrElse(_speedIndex.value) { 1.0f }

    fun selectDevice(deviceId: String?) {
        _selectedDeviceId.value = deviceId?.takeIf { it.isNotBlank() }
    }

    fun cycleTarget(available: List<NowPlayingEnvelope>, delta: Int) {
        if (available.size <= 1) return
        val curId = _selectedDeviceId.value
        val curIdx = available.indexOfFirst { it.targetDeviceId == curId }.takeIf { it >= 0 } ?: 0
        val nextIdx = (curIdx + delta + available.size) % available.size
        _selectedDeviceId.value = available[nextIdx].targetDeviceId
    }

    fun buildAllTargets(
        localRaw: NowPlayingEnvelope,
        remotePeers: Map<String, PeerDeviceState>,
        liveActivities: List<LiveActivityRecord>,
        localDeviceId: String,
        localDeviceName: String,
        suggestion: ProactiveHandoffSuggestion? = null,
    ): List<NowPlayingEnvelope> {
        val list = mutableListOf<NowPlayingEnvelope>()
        val enrichedLocal = enrichLocal(localRaw, localDeviceId, localDeviceName, suggestion)
        if (enrichedLocal.isActive) list.add(enrichedLocal)

        val seenRemoteIds = mutableSetOf<String>()
        for (peer in remotePeers.values) {
            if (peer.deviceId == localDeviceId) continue
            val activePeer = peer.mediaState == "playing" || peer.mediaState == "paused" || peer.mediaTitle.isNotBlank()
            if (!activePeer) continue
            seenRemoteIds.add(peer.deviceId)
            val isDesktop = peer.role.equals("desktop", ignoreCase = true) || peer.role.equals("pc", ignoreCase = true)
            val appLabel = friendlyAppLabel(peer.mediaPackage, peer.deviceName)
            val kind = classifyMediaControlKind(
                packageName = peer.mediaPackage,
                source = NowPlayingSource.REMOTE_DEVICE,
                title = peer.mediaTitle,
                subtitle = peer.mediaArtist,
            )
            val pullHint = suggestion?.takeIf {
                it.direction == HandoffDirection.PULL && it.targetId == peer.deviceId
            }?.chipLabel.orEmpty()
            list.add(
                NowPlayingEnvelope(
                    source = NowPlayingSource.REMOTE_DEVICE,
                    title = peer.mediaTitle.ifBlank { appLabel.ifBlank { peer.deviceName } },
                    subtitle = listOf(peer.mediaArtist, appLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    artworkUrl = peer.mediaArtworkUrl,
                    isPlaying = peer.mediaState == "playing",
                    packageName = peer.mediaPackage,
                    canSkipPrev = true,
                    canSkipNext = true,
                    canDismiss = false,
                    sessionFingerprint = "peer:${peer.deviceId}:${peer.mediaTitle}",
                    controlKind = kind,
                    targetDeviceId = peer.deviceId,
                    targetDeviceName = peer.deviceName.ifBlank { if (isDesktop) "PC" else "TV" },
                    targetDeviceKind = if (isDesktop) TargetDeviceKind.DESKTOP else TargetDeviceKind.TV,
                    appLabel = appLabel,
                    canSeek = true,
                    canHandoff = true,
                    handoffHint = pullHint,
                ),
            )
        }
        for (la in liveActivities) {
            if (la.deviceId == localDeviceId || la.deviceId in seenRemoteIds || la.title.isBlank()) continue
            val isDesktop = la.deviceName.contains("desktop", true) || la.deviceName.contains("pc", true)
            val appPkg = la.payload?.virtualAppId.orEmpty()
            val appLabel = friendlyAppLabel(appPkg, la.deviceName)
            val kind = classifyMediaControlKind(
                packageName = appPkg,
                source = NowPlayingSource.REMOTE_DEVICE,
                title = la.title,
                subtitle = la.subtitle,
                durationMs = la.durationMs,
            )
            list.add(
                NowPlayingEnvelope(
                    source = NowPlayingSource.REMOTE_DEVICE,
                    title = la.title,
                    subtitle = listOf(la.subtitle, appLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    artworkUrl = la.artworkUrl.orEmpty(),
                    isPlaying = la.isPlaying,
                    positionMs = la.positionMs.coerceAtLeast(0L),
                    durationMs = la.durationMs.coerceAtLeast(0L),
                    mediaId = la.payload?.itemId.orEmpty(),
                    packageName = appPkg,
                    canSkipPrev = true,
                    canSkipNext = true,
                    sessionFingerprint = "la:${la.deviceId}:${la.title}",
                    controlKind = kind,
                    targetDeviceId = la.deviceId,
                    targetDeviceName = la.deviceName.ifBlank { if (isDesktop) "PC" else "TV" },
                    targetDeviceKind = if (isDesktop) TargetDeviceKind.DESKTOP else TargetDeviceKind.TV,
                    appLabel = appLabel,
                    canSeek = true,
                    canHandoff = true,
                ),
            )
        }
        return list
    }

    fun selectActiveEnvelope(
        targets: List<NowPlayingEnvelope>,
        explicitDeviceId: String?,
    ): NowPlayingEnvelope {
        if (targets.isEmpty()) return NowPlayingEnvelope.Empty
        if (!explicitDeviceId.isNullOrBlank()) {
            targets.firstOrNull { it.targetDeviceId == explicitDeviceId }?.let { return it }
        }
        val local = targets.firstOrNull { it.targetDeviceKind == TargetDeviceKind.LOCAL }
        val playingRemote = targets.firstOrNull { it.targetDeviceKind != TargetDeviceKind.LOCAL && it.isPlaying }
        return when {
            local != null && local.isPlaying -> local
            playingRemote != null -> playingRemote
            local != null -> local
            else -> targets.first()
        }
    }

    private fun enrichLocal(
        raw: NowPlayingEnvelope,
        localDeviceId: String,
        localDeviceName: String,
        suggestion: ProactiveHandoffSuggestion?,
    ): NowPlayingEnvelope {
        if (!raw.isActive) return raw
        val appLabel = friendlyAppLabel(raw.packageName, if (raw.source == NowPlayingSource.MUSIC) "Music" else "Cevlon")
        val kind = classifyMediaControlKind(
            packageName = raw.packageName,
            source = raw.source,
            title = raw.title,
            subtitle = raw.subtitle,
            durationMs = raw.durationMs,
        )
        val pushHint = suggestion?.takeIf { it.direction == HandoffDirection.PUSH }?.chipLabel.orEmpty()
        return raw.copy(
            controlKind = kind,
            targetDeviceId = localDeviceId.ifBlank { "local" },
            targetDeviceName = localDeviceName.ifBlank { "Phone" },
            targetDeviceKind = TargetDeviceKind.LOCAL,
            appLabel = appLabel,
            canHandoff = true,
            handoffHint = pushHint,
            playbackSpeed = currentSpeed(),
        )
    }

    fun dispatchSeekDelta(
        context: Context,
        ecosystem: FaserfEcosystemHost,
        env: NowPlayingEnvelope,
        deltaMs: Long,
    ) {
        if (env.targetDeviceKind != TargetDeviceKind.LOCAL) {
            TvRemoteSessionCoordinator.sendSeekDelta(deltaMs)
            return
        }
        when (env.source) {
            NowPlayingSource.MUSIC -> {
                val cur = ecosystem.playbackController.uiState.value.positionMs
                ecosystem.playbackController.seekToMs((cur + deltaMs).coerceAtLeast(0L))
            }
            NowPlayingSource.VIDEO -> LauncherNotificationListenerService.seekByDelta(context, deltaMs)
            NowPlayingSource.CINEMA, NowPlayingSource.SYSTEM_MEDIA -> LauncherNotificationListenerService.seekByDelta(context, deltaMs)
            else -> Unit
        }
    }

    fun dispatchCycleSpeed(context: Context, env: NowPlayingEnvelope): Float {
        val nextIdx = (_speedIndex.value + 1) % SPEED_STEPS.size
        _speedIndex.value = nextIdx
        val nextSpeed = SPEED_STEPS[nextIdx]
        if (env.targetDeviceKind != TargetDeviceKind.LOCAL) {
            TvRemoteSessionCoordinator.sendMediaCommand("playback_speed", speed = nextSpeed)
        } else {
            LauncherNotificationListenerService.setPlaybackSpeed(context, nextSpeed)
        }
        return nextSpeed
    }

    fun dispatchVolumeStep(step: Int) {
        val action = if (step >= 0) "volume_up" else "volume_down"
        TvRemoteSessionCoordinator.sendMediaCommand(action)
    }

    fun dispatchRemoteTogglePlayPause(env: NowPlayingEnvelope) {
        if (env.targetDeviceKind != TargetDeviceKind.LOCAL) {
            TvRemoteSessionCoordinator.sendMediaCommand("play_pause")
        }
    }

    fun dispatchRemoteSkip(direction: String) {
        TvRemoteSessionCoordinator.sendMediaCommand(direction)
    }

    fun triggerHandoffPicker(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope) {
        val payload = HandoffMediaBridger.buildPayloadFromEnvelope(
            env = env,
            sourceDeviceId = ecosystem.configStore.current.deviceId,
            sourceDeviceName = ecosystem.configStore.current.deviceName,
        )
        ecosystem.universalHandoff.openPicker(payload, env.title)
    }

    fun triggerProactiveSuggestion(ecosystem: FaserfEcosystemHost, suggestion: ProactiveHandoffSuggestion) {
        if (suggestion.direction == HandoffDirection.PULL) {
            ecosystem.universalHandoff.requestPull(suggestion.targetId)
        } else {
            ecosystem.universalHandoff.openPicker(suggestion.payload, suggestion.payload.title)
        }
        ecosystem.universalHandoff.dismissProactiveSuggestion(suggestion.id)
    }

    fun openExpandedTarget(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope) {
        if (env.targetDeviceKind != TargetDeviceKind.LOCAL) {
            ecosystem.openOverlay(EcosystemOverlay.TvRemote)
        } else when (env.source) {
            NowPlayingSource.MUSIC -> ecosystem.openOverlay(EcosystemOverlay.Music)
            NowPlayingSource.VIDEO -> ecosystem.openVideoOrBridge(env.mediaId.ifBlank { null })
            NowPlayingSource.CINEMA -> ecosystem.openOverlay(EcosystemOverlay.Cinema(initialItemId = env.mediaId.ifBlank { null }))
            else -> ecosystem.openOverlay(EcosystemOverlay.Music)
        }
    }
}
