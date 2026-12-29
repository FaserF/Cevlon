// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import app.flick.tv.FaserfEcosystemHost
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Binds [CevlonMediaRoute2Bridge] to live [FaserfEcosystemHost] handoff targets,
 * user toggles (`mediaRouter2OutputSwitcherEnabled`, `hardwareVolumeRemoteControlEnabled`),
 * and transfer/release/volume callbacks so Android 15–17 System Output Switcher works live.
 */
object CevlonMediaRoute2Binder {
    @Volatile private var bound = false

    fun bind(host: FaserfEcosystemHost, scope: CoroutineScope) {
        CevlonMediaRoute2Bridge.targetsProvider = { host.universalHandoff.deduplicatedGroups.value }
        CevlonMediaRoute2Bridge.outputSwitcherEnabledProvider = {
            host.configStore.current.castOnly.mediaRouter2OutputSwitcherEnabled
        }
        CevlonMediaRoute2Bridge.hardwareVolumeEnabledProvider = {
            host.configStore.current.castOnly.hardwareVolumeRemoteControlEnabled
        }
        CevlonMediaRoute2Bridge.onSelectTarget = { targetId, _ ->
            val target = host.universalHandoff.allTargets.value.firstOrNull { it.id == targetId }
            if (target != null) {
                val track = host.playbackController.uiState.value.track
                val payload = host.universalHandoff.activeRemoteSession.value?.payload
                    ?: UniversalHandoffPayload(
                        kind = HandoffContentKind.MUSIC_AUDIO,
                        title = track?.title.orEmpty().ifBlank { "Cevlon Playback" },
                        subtitle = track?.artist.orEmpty(),
                        itemId = track?.id,
                        positionMs = host.playbackController.uiState.value.positionMs,
                        durationMs = host.playbackController.uiState.value.durationMs,
                        isPlaying = host.playbackController.uiState.value.isPlaying,
                    )
                scope.launch(Dispatchers.IO) {
                    host.universalHandoff.handoff(target, payload)
                }
            }
        }
        CevlonMediaRoute2Bridge.onReleaseSession = {
            host.universalHandoff.sendRemoteControl("disconnect")
        }
        CevlonMediaRoute2Bridge.onSetVolume = { vol ->
            host.universalHandoff.sendRemoteControl("volume", vol.coerceIn(0, 100) / 100f)
        }
        CevlonMediaRoute2Bridge.onAdjustVolume = { delta ->
            host.universalHandoff.sendRemoteControl("volume_delta", delta)
        }

        if (bound) return
        bound = true
        scope.launch(Dispatchers.IO) {
            host.universalHandoff.deduplicatedGroups.collect {
                val enabled = host.configStore.current.castOnly.mediaRouter2OutputSwitcherEnabled
                CevlonMediaRoute2Bridge.updateRouteListingPreference(host.context, enabled)
                CevlonMediaRoute2Bridge.refreshRoutes()
            }
        }
        scope.launch(Dispatchers.IO) {
            host.configStore.state
                .map { it.castOnly.mediaRouter2OutputSwitcherEnabled to it.castOnly.hardwareVolumeRemoteControlEnabled }
                .distinctUntilChanged()
                .collect { (enabled, _) ->
                    CevlonMediaRoute2Bridge.updateRouteListingPreference(host.context, enabled)
                    CevlonMediaRoute2Bridge.refreshRoutes()
                }
        }
    }
}
