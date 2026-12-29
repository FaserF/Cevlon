// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.mediahub.controller.buildUniversalMusicPayload
import de.faserf.mediahub.controller.resumeFromUniversalHandoff

/**
 * Centralizes incoming/outgoing `MUSIC_AUDIO` handoff resume and pull-export wiring so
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

    fun exportLocalMusicPayload(ecosystem: FaserfEcosystemHost): UniversalHandoffPayload? =
        runCatching { ecosystem.playbackController.buildUniversalMusicPayload() }.getOrNull()
}
