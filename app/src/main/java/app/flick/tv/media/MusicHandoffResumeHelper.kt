// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.cast.HandoffMediaBridger
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.mediahub.controller.buildUniversalMusicPayload
import de.faserf.mediahub.controller.resumeFromUniversalHandoff

/**
 * Centralizes incoming/outgoing handoff resume and pull-export wiring so
 * `FaserfEcosystemHost.kt` stays cleanly under the 500-line ceiling.
 */
internal object MusicHandoffResumeHelper {
    fun handleIncoming(ecosystem: FaserfEcosystemHost, payload: UniversalHandoffPayload) {
        when (payload.kind) {
            HandoffContentKind.CINEMA_VIDEO -> ecosystem.openOverlay(
                EcosystemOverlay.Cinema(initialItemId = payload.itemId),
            )
            HandoffContentKind.VIDEO_YOUTUBE -> ecosystem.openVideoOrBridge(
                payload.videoId ?: payload.webUrl ?: payload.title,
            )
            else -> {
                ecosystem.playbackController.resumeFromUniversalHandoff(payload)
                ecosystem.openOverlay(EcosystemOverlay.Music)
            }
        }
    }

    fun exportFromLocalEnvelope(
        env: NowPlayingEnvelope,
        deviceId: String,
        deviceName: String,
    ): UniversalHandoffPayload? {
        if (!env.isActive) return null
        return HandoffMediaBridger.buildPayloadFromEnvelope(
            env = env,
            sourceDeviceId = deviceId,
            sourceDeviceName = deviceName,
        )
    }

    fun exportLocalMusicPayload(ecosystem: FaserfEcosystemHost): UniversalHandoffPayload? {
        if (ecosystem.isPlaybackInitialized.value) {
            runCatching { ecosystem.playbackController.buildUniversalMusicPayload() }.getOrNull()?.let { return it }
        }
        val env = buildUnifiedNowPlayingEnvelope(
            musicUi = null,
            videoUi = if (ecosystem.isVideoHubInitialized.value) ecosystem.videoHubController.uiState.value else null,
            cinema = CinemaPlaybackBroadcastReceiver.state.value,
            systemMedia = LauncherNotificationListenerService.media.value,
        )
        val cfg = ecosystem.configStore.current
        return exportFromLocalEnvelope(env, cfg.deviceId, cfg.deviceName)
    }
}
