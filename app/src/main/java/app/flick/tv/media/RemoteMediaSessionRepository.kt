// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import android.content.Context
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.TvRemoteSessionCoordinator
import app.flick.tv.cast.HandoffDirection
import app.flick.tv.cast.HandoffMediaBridger
import app.flick.tv.cast.ProactiveHandoffSuggestion
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityFreshnessPolicy
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.designsystem.media.TargetDeviceKind
import de.faserf.designsystem.media.classifyMediaControlKind
import de.faserf.designsystem.media.friendlyAppLabel
import de.faserf.hamqtt.CrossDeviceSynergyBus
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.MediaSessionExclusionPolicy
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
    private const val OPTIMISTIC_GRACE_MS = 4_000L

    private val _selectedDeviceId = MutableStateFlow<String?>(null)
    val selectedDeviceId: StateFlow<String?> = _selectedDeviceId.asStateFlow()

    private val _expandedSheetOpen = MutableStateFlow(false)
    val expandedSheetOpen: StateFlow<Boolean> = _expandedSheetOpen.asStateFlow()

    private val _optimisticPlayState = MutableStateFlow<Map<String, Pair<Boolean, Long>>>(emptyMap())
    private val _dismissedFingerprints = MutableStateFlow<Set<String>>(emptySet())
    val dismissedFingerprints: StateFlow<Set<String>> = _dismissedFingerprints.asStateFlow()
    private val HA_DUMMY_TITLES = setOf("not provided", "none", "n/a", "null", "idle", "off", "no title", "unknown", "unavailable")
    fun dismissFingerprint(fp: String) { if (fp.isNotBlank()) _dismissedFingerprints.value = _dismissedFingerprints.value + fp }
    fun clearDismissedFingerprint(fp: String) { if (fp in _dismissedFingerprints.value) _dismissedFingerprints.value = _dismissedFingerprints.value - fp }

    private val _speedIndex = MutableStateFlow(1) // 1.0f default
    private val SPEED_STEPS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)

    fun currentSpeed(): Float = SPEED_STEPS.getOrElse(_speedIndex.value) { 1.0f }

    fun openExpandedSheet() { _expandedSheetOpen.value = true }
    fun closeExpandedSheet() { _expandedSheetOpen.value = false }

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

    private fun resolveEffectivePlaying(deviceId: String, reportedPlaying: Boolean, nowMs: Long): Boolean {
        val override = _optimisticPlayState.value[deviceId] ?: return reportedPlaying
        return if (nowMs - override.second <= OPTIMISTIC_GRACE_MS) override.first else reportedPlaying
    }

    private fun safeBuildModel(): String = runCatching { android.os.Build.MODEL.orEmpty().trim() }.getOrDefault("")

    private fun isSelfCandidate(
        candidateId: String,
        candidateName: String,
        localDeviceId: String,
        localDeviceName: String,
        localModel: String,
    ): Boolean {
        if (LiveActivityFreshnessPolicy.isSelfDevice(candidateId, candidateName, localDeviceId, localDeviceName)) return true
        val cname = candidateName.trim()
        return localModel.isNotBlank() && cname.isNotEmpty() && cname.equals(localModel, ignoreCase = true)
    }

    private fun normToken(raw: String): String = raw.lowercase().replace(Regex("[^a-z0-9]+"), "")

    fun buildAllTargets(
        localRaw: NowPlayingEnvelope,
        remotePeers: Map<String, PeerDeviceState>,
        liveActivities: List<LiveActivityRecord>,
        localDeviceId: String,
        localDeviceName: String,
        suggestion: ProactiveHandoffSuggestion? = null,
        nowMs: Long = System.currentTimeMillis(),
        handoffTargets: List<HandoffTarget> = emptyList(),
        pairedTvDeviceId: String = "",
        pairedTvName: String = "",
        localModel: String = safeBuildModel(),
        haMediaPlayers: List<de.faserf.ecosystem.ha.HaLiveEntity> = emptyList(),
    ): List<NowPlayingEnvelope> {
        val list = mutableListOf<NowPlayingEnvelope>()
        val enrichedLocal = enrichLocal(localRaw, localDeviceId, localDeviceName, suggestion)
        if (enrichedLocal.isActive) list.add(enrichedLocal)

        val seenRemoteIds = mutableSetOf<String>()
        val seenRemoteNames = mutableSetOf<String>()
        val seenRemoteHosts = mutableSetOf<String>()
        for (peer in remotePeers.values) {
            if (isSelfCandidate(peer.deviceId, peer.deviceName, localDeviceId, localDeviceName, localModel)) continue
            if (LiveActivityFreshnessPolicy.isInactiveState(peer.mediaState)) continue
            val peerPlaying = resolveEffectivePlaying(peer.deviceId, peer.mediaState.trim().equals("playing", ignoreCase = true), nowMs)
            if (!LiveActivityFreshnessPolicy.isFreshRemoteSession(peerPlaying, peer.mediaState, peer.updatedAtMs, nowMs)) continue
            if (peer.mediaTitle.isBlank()) continue
            if (MediaSessionExclusionPolicy.shouldExclude(peer.mediaPackage, peer.mediaTitle, peer.mediaArtist)) continue
            seenRemoteIds.add(peer.deviceId)
            val isDesktop = peer.role.equals("desktop", ignoreCase = true) || peer.role.equals("pc", ignoreCase = true)
            val cleanDeviceName = LiveActivityFreshnessPolicy.sanitizeDeviceName(peer.deviceName, if (isDesktop) "PC" else "TV")
            normToken(cleanDeviceName).takeIf { it.isNotEmpty() }?.let(seenRemoteNames::add)
            val appLabel = LiveActivityFreshnessPolicy.sanitizeAppLabel(friendlyAppLabel(peer.mediaPackage, ""), cleanDeviceName)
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
                    title = peer.mediaTitle,
                    subtitle = listOf(peer.mediaArtist, appLabel).filter { it.isNotBlank() }.joinToString(" · "),
                    artworkUrl = peer.mediaArtworkUrl,
                    isPlaying = peerPlaying,
                    packageName = peer.mediaPackage,
                    canSkipPrev = true,
                    canSkipNext = true,
                    canDismiss = false,
                    sessionFingerprint = "peer:${peer.deviceId}:${peer.mediaTitle}",
                    controlKind = kind,
                    targetDeviceId = peer.deviceId,
                    targetDeviceName = cleanDeviceName,
                    targetDeviceKind = if (isDesktop) TargetDeviceKind.DESKTOP else TargetDeviceKind.TV,
                    appLabel = appLabel,
                    canSeek = true,
                    canHandoff = true,
                    handoffHint = pullHint,
                ),
            )
        }
        for (la in liveActivities) {
            if (!la.active || la.deviceId in seenRemoteIds || la.title.isBlank()) continue
            val appPkg = la.appId.ifBlank { la.payload?.virtualAppId.orEmpty() }
            if (MediaSessionExclusionPolicy.shouldExclude(appPkg, la.title, la.subtitle)) continue
            if (isSelfCandidate(la.deviceId, la.deviceName, localDeviceId, localDeviceName, localModel)) continue
            val isGenericOrPhone = la.deviceType == "phone" || la.deviceType.isBlank() ||
                la.deviceName.isBlank() || la.deviceName.equals("Device", ignoreCase = true)
            val matchesLocalEcho = enrichedLocal.isActive && isGenericOrPhone &&
                la.title.equals(enrichedLocal.title, ignoreCase = true) &&
                (la.appId.isBlank() || la.appId.equals(enrichedLocal.packageName, ignoreCase = true) || la.appId == "de.fabiseitz.launcher")
            if (matchesLocalEcho) continue
            if (la.deviceType.isBlank() && (la.deviceName.isBlank() || la.deviceName.equals("Device", ignoreCase = true))) continue
            val isPlaying = resolveEffectivePlaying(la.deviceId, la.isPlaying, nowMs)
            if (!LiveActivityFreshnessPolicy.isFreshRemoteSession(isPlaying, null, la.updatedAtMs, nowMs)) continue
            val isDesktop = la.deviceType == "desktop" || la.deviceType == "pc" ||
                la.deviceName.contains("desktop", true) || la.deviceName.contains("pc", true)
            val isPhone = la.deviceType == "phone"
            val cleanDeviceName = LiveActivityFreshnessPolicy.sanitizeDeviceName(
                la.deviceName,
                when {
                    isDesktop -> "PC"
                    isPhone -> "Phone"
                    else -> "TV"
                },
            )
            seenRemoteIds.add(la.deviceId)
            val nameTok = normToken(cleanDeviceName)
            if (nameTok.isNotEmpty() && nameTok in seenRemoteNames) continue
            nameTok.takeIf { it.isNotEmpty() }?.let(seenRemoteNames::add)
            val appLabel = LiveActivityFreshnessPolicy.sanitizeAppLabel(
                la.appLabel.ifBlank { friendlyAppLabel(appPkg, "") },
                cleanDeviceName,
            )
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
                    isPlaying = isPlaying,
                    positionMs = la.positionMs.coerceAtLeast(0L),
                    durationMs = la.durationMs.coerceAtLeast(0L),
                    mediaId = la.payload?.itemId.orEmpty(),
                    packageName = appPkg,
                    canSkipPrev = true,
                    canSkipNext = true,
                    sessionFingerprint = "la:${la.deviceId}:${la.title}",
                    controlKind = kind,
                    targetDeviceId = la.deviceId,
                    targetDeviceName = cleanDeviceName,
                    targetDeviceKind = when {
                        isDesktop -> TargetDeviceKind.DESKTOP
                        isPhone -> TargetDeviceKind.LOCAL
                        else -> TargetDeviceKind.TV
                    },
                    appLabel = appLabel,
                    canSeek = true,
                    canHandoff = true,
                ),
            )
        }
        // Fallback: surface active TV/media playback reported by Home Assistant media_player.* entities.
        for (entity in haMediaPlayers) {
            if (entity.domain != "media_player" || entity.restored || entity.disabledBy.isNotBlank()) continue
            val isPlaying = entity.state.equals("playing", ignoreCase = true)
            val isPaused = entity.state.equals("paused", ignoreCase = true)
            if (!isPlaying && !isPaused) continue
            if (isSelfCandidate(entity.entityId, entity.name, localDeviceId, localDeviceName, localModel)) continue
            val cleanName = LiveActivityFreshnessPolicy.sanitizeDeviceName(entity.name, "TV")
            val nameKey = normToken(cleanName)
            if (entity.entityId in seenRemoteIds || (nameKey.isNotEmpty() && nameKey in seenRemoteNames)) continue
            val rawDetail = entity.detail.trim().takeIf {
                it.isNotBlank() &&
                    !it.equals(entity.state, ignoreCase = true) &&
                    it.lowercase() !in HA_DUMMY_TITLES
            }.orEmpty()
            if (!isPlaying && rawDetail.isBlank()) continue
            seenRemoteIds.add(entity.entityId)
            if (nameKey.isNotEmpty()) seenRemoteNames.add(nameKey)
            list.add(
                NowPlayingEnvelope(
                    source = NowPlayingSource.REMOTE_DEVICE,
                    title = rawDetail.ifBlank { cleanName },
                    subtitle = listOfNotNull(cleanName.takeIf { rawDetail.isNotBlank() }, "Home Assistant").joinToString(" · "),
                    isPlaying = isPlaying,
                    mediaId = entity.entityId,
                    packageName = "",
                    canSkipPrev = true,
                    canSkipNext = true,
                    sessionFingerprint = "ha:${entity.entityId}:${rawDetail.ifBlank { entity.state }}",
                    controlKind = MediaControlKind.TV_REMOTE_GENERIC,
                    targetDeviceId = entity.entityId,
                    targetDeviceName = cleanName,
                    targetDeviceKind = TargetDeviceKind.TV,
                    appLabel = "Home Assistant",
                    canSeek = false,
                    canHandoff = true,
                ),
            )
        }
        // Surface idle online TV/Desktop/HA handoff targets so users can always switch & control them.
        for (target in handoffTargets) {
            if (!target.isOnline || target.category == HandoffDeviceCategory.PHONE_TABLET) continue
            if (isSelfCandidate(target.id, target.name, localDeviceId, localDeviceName, localModel)) continue
            val hostKey = target.host.orEmpty().trim()
            val cleanName = LiveActivityFreshnessPolicy.sanitizeDeviceName(
                target.name,
                if (target.category == HandoffDeviceCategory.DESKTOP) "PC" else "TV",
            )
            val nameKey = normToken(cleanName)
            if (target.id in seenRemoteIds || (hostKey.isNotEmpty() && hostKey in seenRemoteHosts) || (nameKey.isNotEmpty() && nameKey in seenRemoteNames)) {
                continue
            }
            seenRemoteIds.add(target.id)
            if (hostKey.isNotEmpty()) seenRemoteHosts.add(hostKey)
            if (nameKey.isNotEmpty()) seenRemoteNames.add(nameKey)
            val isDesktop = target.category == HandoffDeviceCategory.DESKTOP
            val protoBadge = when (target.protocol) {
                HandoffProtocol.HOME_ASSISTANT -> "Home Assistant"
                HandoffProtocol.FASERF_PEER -> "Cevlon"
                HandoffProtocol.GOOGLE_CAST -> "Cast"
                HandoffProtocol.DLNA_UPNP -> "DLNA"
                HandoffProtocol.AIRPLAY_2 -> "AirPlay"
                HandoffProtocol.MATTER_CASTING -> "Matter"
                HandoffProtocol.SERVER_RELAY -> "Hub"
            }
            val sub = target.roomName?.takeIf { it.isNotBlank() }?.let { "$it · $protoBadge" } ?: protoBadge
            list.add(
                NowPlayingEnvelope(
                    source = NowPlayingSource.REMOTE_DEVICE,
                    title = "",
                    subtitle = sub,
                    isPlaying = false,
                    mediaId = target.haEntityId.orEmpty(),
                    packageName = "",
                    canSkipPrev = true,
                    canSkipNext = true,
                    sessionFingerprint = "target:${target.id}",
                    controlKind = if (isDesktop) MediaControlKind.MUSIC else MediaControlKind.TV_REMOTE_GENERIC,
                    targetDeviceId = target.id,
                    targetDeviceName = cleanName,
                    targetDeviceKind = if (isDesktop) TargetDeviceKind.DESKTOP else TargetDeviceKind.TV,
                    appLabel = protoBadge,
                    canSeek = true,
                    canHandoff = true,
                ),
            )
        }
        val pairedId = pairedTvDeviceId.trim()
        if (pairedId.isNotEmpty() && pairedId !in seenRemoteIds && !isSelfCandidate(pairedId, pairedTvName, localDeviceId, localDeviceName, localModel)) {
            val cleanName = LiveActivityFreshnessPolicy.sanitizeDeviceName(pairedTvName, "TV")
            list.add(
                NowPlayingEnvelope(
                    source = NowPlayingSource.REMOTE_DEVICE,
                    title = "",
                    subtitle = "Paired TV",
                    isPlaying = false,
                    canSkipPrev = true,
                    canSkipNext = true,
                    sessionFingerprint = "paired:$pairedId",
                    controlKind = MediaControlKind.TV_REMOTE_GENERIC,
                    targetDeviceId = pairedId,
                    targetDeviceName = cleanName,
                    targetDeviceKind = TargetDeviceKind.TV,
                    appLabel = "TV",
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
        val playingRemote = targets.firstOrNull {
            it.targetDeviceKind != TargetDeviceKind.LOCAL && it.isPlaying && it.title.isNotBlank()
        }
        val activeRemote = targets.firstOrNull {
            it.targetDeviceKind != TargetDeviceKind.LOCAL && it.title.isNotBlank()
        }
        return when {
            local != null && local.isPlaying -> local
            playingRemote != null -> playingRemote
            local != null -> local
            activeRemote != null -> activeRemote
            else -> NowPlayingEnvelope.Empty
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
            ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, "seek_delta", deltaMs = deltaMs)
            return
        }
        when (env.source) {
            NowPlayingSource.MUSIC -> {
                val cur = ecosystem.playbackController.uiState.value.positionMs
                ecosystem.playbackController.seekToMs((cur + deltaMs).coerceAtLeast(0L))
            }
            NowPlayingSource.VIDEO -> {
                if (!de.faserf.videohub.service.VideoPlaybackService.dispatchMediaCommand("seek_delta", deltaMs = deltaMs)) {
                    LauncherNotificationListenerService.seekByDelta(context, deltaMs)
                }
            }
            NowPlayingSource.CINEMA -> {
                if (!de.faserf.cinema.player.CinemaMediaSessionBridge.dispatchMediaCommand(context, "seek_delta", deltaMs = deltaMs)) {
                    LauncherNotificationListenerService.seekByDelta(context, deltaMs)
                }
            }
            NowPlayingSource.SYSTEM_MEDIA -> LauncherNotificationListenerService.seekByDelta(context, deltaMs)
            else -> Unit
        }
    }

    fun dispatchCycleSpeed(context: Context, ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope): Float {
        val nextIdx = (_speedIndex.value + 1) % SPEED_STEPS.size
        _speedIndex.value = nextIdx
        val nextSpeed = SPEED_STEPS[nextIdx]
        if (env.targetDeviceKind != TargetDeviceKind.LOCAL) {
            ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, "playback_speed", speed = nextSpeed)
        } else {
            LauncherNotificationListenerService.setPlaybackSpeed(context, nextSpeed)
        }
        return nextSpeed
    }

    fun dispatchVolumeStep(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope, step: Int) {
        val action = if (step >= 0) "volume_up" else "volume_down"
        ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, action, volumeStep = step)
    }

    fun dispatchMute(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope) {
        ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, "mute")
    }

    fun dispatchRemoteKey(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope, keyCode: String) {
        ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, "key", key = keyCode)
    }

    fun dispatchRemoteTogglePlayPause(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope) {
        if (env.targetDeviceKind != TargetDeviceKind.LOCAL) {
            val nextPlaying = !env.isPlaying
            _optimisticPlayState.value = _optimisticPlayState.value + (env.targetDeviceId to (nextPlaying to System.currentTimeMillis()))
            ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, "play_pause")
        }
    }

    fun dispatchRemoteSkip(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope, direction: String) {
        ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, direction)
    }

    fun dispatchOpenActiveApp(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope) {
        ecosystem.universalHandoff.dispatchTargetControl(env.targetDeviceId, "open_active_app")
    }

    fun triggerHandoffPicker(ecosystem: FaserfEcosystemHost, env: NowPlayingEnvelope) {
        // Close expanded Media ModalBottomSheet first so Cast/Handoff sheet never opens underneath its window.
        closeExpandedSheet()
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
