// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.mediahub.controller.buildUniversalMusicPayload
import de.faserf.mediahub.controller.resumeFromUniversalHandoff

/**
 * Keeps music handoff queue export & resume wiring out of [FaserfEcosystemHost] to preserve file-size hygiene.
 */
internal object MusicHandoffResumeHelper {
    fun exportActiveMusic(host: FaserfEcosystemHost, initialized: Boolean): UniversalHandoffPayload? {
        if (!initialized) return null
        return host.playbackController.buildUniversalMusicPayload()
    }

    fun resumeMusicHandoff(host: FaserfEcosystemHost, payload: UniversalHandoffPayload) {
        host.playbackController.connect()
        val resumed = host.playbackController.resumeFromUniversalHandoff(payload)
        if (resumed) {
            host.openOverlay(EcosystemOverlay.Music)
        } else {
            host.openMusicWithPayload(payload.itemId ?: payload.title)
        }
    }
}
