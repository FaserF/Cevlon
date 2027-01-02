// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.BuildConfig
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.cast.HandoffMediaBridger
import app.flick.tv.cast.ProactiveHandoffSuggestion
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.common.DeviceModeHelper
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.TargetDeviceKind
import de.faserf.hamqtt.CrossDeviceSynergyBus
import kotlinx.coroutines.flow.MutableStateFlow

internal data class UnifiedNowPlayingState(
    val localEnvelope: NowPlayingEnvelope,
    val allTargets: List<NowPlayingEnvelope>,
    val activeEnvelope: NowPlayingEnvelope,
    val proactiveSuggestion: ProactiveHandoffSuggestion?,
    val isDismissed: Boolean,
)

/**
 * Shared local + cross-device Now Playing state used by both Android TV (`TvSplitHeroStage`
 * alongside the Wallpaper Carousel) and Phone (`PixelPhoneUnifiedNowPlayingDock`).
 */
@Composable
internal fun rememberUnifiedNowPlayingState(
    ecosystem: FaserfEcosystemHost,
): UnifiedNowPlayingState {
    val context = LocalContext.current
    val localEnvelope = rememberActiveNowPlayingEnvelope(ecosystem)
    val remotePeers by CrossDeviceSynergyBus.remotePeers.collectAsStateWithLifecycle()
    val handoffReady by ecosystem.isUniversalHandoffInitialized.collectAsStateWithLifecycle()
    val emptyActivities = remember { MutableStateFlow<List<LiveActivityRecord>>(emptyList()) }
    val emptyTargets = remember { MutableStateFlow<List<HandoffTarget>>(emptyList()) }
    val emptyProactive = remember { MutableStateFlow<ProactiveHandoffSuggestion?>(null) }
    val liveActivities by (if (handoffReady) ecosystem.universalHandoff.liveActivities else emptyActivities).collectAsStateWithLifecycle()
    val handoffTargets by (if (handoffReady) ecosystem.universalHandoff.allTargets else emptyTargets).collectAsStateWithLifecycle()
    val haSnap by ecosystem.haLiveRepo.state.collectAsStateWithLifecycle()
    val selectedDeviceId by RemoteMediaSessionRepository.selectedDeviceId.collectAsStateWithLifecycle()
    val dismissedFingerprints by RemoteMediaSessionRepository.dismissedFingerprints.collectAsStateWithLifecycle()
    val proactive by (if (handoffReady) ecosystem.universalHandoff.proactiveSuggestion else emptyProactive).collectAsStateWithLifecycle()

    val cfg = ecosystem.configStore.current
    val isTvLocal = BuildConfig.TV_ONLY || DeviceModeHelper.isTvHardware(context)
    val allTargets = remember(
        localEnvelope,
        remotePeers,
        liveActivities,
        handoffTargets,
        haSnap.entities,
        cfg.deviceId,
        cfg.deviceName,
        cfg.pairedTvDeviceId,
        proactive,
    ) {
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
    val selectedEnvelope = remember(allTargets, selectedDeviceId) {
        RemoteMediaSessionRepository.selectActiveEnvelope(allTargets, selectedDeviceId)
    }
    val computedSuggestion = remember(
        localEnvelope,
        selectedEnvelope,
        handoffTargets,
        liveActivities,
        cfg.deviceId,
        cfg.deviceName,
        isTvLocal,
    ) {
        HandoffMediaBridger.computeProactiveSuggestion(
            localEnv = localEnvelope,
            remoteEnv = selectedEnvelope.takeIf { it.targetDeviceKind != TargetDeviceKind.LOCAL },
            targets = handoffTargets,
            liveActivities = liveActivities,
            localDeviceId = cfg.deviceId,
            localDeviceName = cfg.deviceName,
            isTvLocal = isTvLocal,
            dismissedIds = emptySet(),
        )
    }
    LaunchedEffect(handoffReady, computedSuggestion?.id) {
        if (handoffReady) ecosystem.universalHandoff.publishProactiveSuggestion(computedSuggestion)
    }
    LaunchedEffect(selectedEnvelope.sessionFingerprint, selectedEnvelope.isPlaying) {
        if (selectedEnvelope.isPlaying && selectedEnvelope.sessionFingerprint in dismissedFingerprints) {
            RemoteMediaSessionRepository.clearDismissedFingerprint(selectedEnvelope.sessionFingerprint)
        }
    }
    val isDismissed = !selectedEnvelope.isActive || selectedEnvelope.sessionFingerprint in dismissedFingerprints
    val effectiveEnvelope = if (isDismissed) NowPlayingEnvelope.Empty else selectedEnvelope
    return UnifiedNowPlayingState(
        localEnvelope = localEnvelope,
        allTargets = allTargets,
        activeEnvelope = effectiveEnvelope,
        proactiveSuggestion = proactive,
        isDismissed = isDismissed,
    )
}
