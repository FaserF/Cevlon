// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.media.MediaRoute2Info
import android.media.MediaRoute2ProviderService
import android.media.MediaRouter2
import android.media.RouteListingPreference
import android.media.RoutingSessionInfo
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffDeviceGroup
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.common.FaserfLogger
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Shared bridge connecting [UniversalHandoffCoordinator] with Android's native
 * System Output Switcher (`MediaRoute2ProviderService`, API 30+ / Android 15–17).
 */
object CevlonMediaRoute2Bridge {
    @Volatile var targetsProvider: () -> List<HandoffDeviceGroup> = { emptyList() }
    @Volatile var onSelectTarget: (targetId: String, targetName: String) -> Unit = { _, _ -> }
    @Volatile var onReleaseSession: () -> Unit = {}
    @Volatile var onSetVolume: (volumePercent: Int) -> Unit = {}
    @Volatile var onAdjustVolume: (deltaPercent: Int) -> Unit = {}
    @Volatile var outputSwitcherEnabledProvider: () -> Boolean = { true }
    @Volatile var hardwareVolumeEnabledProvider: () -> Boolean = { true }

    @Volatile private var activeService: CevlonMediaRoute2ProviderService? = null

    internal fun attach(service: CevlonMediaRoute2ProviderService) {
        activeService = service
    }

    internal fun detach(service: CevlonMediaRoute2ProviderService) {
        if (activeService === service) activeService = null
    }

    fun refreshRoutes() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            activeService?.publishCurrentRoutes()
        }
    }

    /** Updates Android 14–17 `RouteListingPreference` so Cevlon receivers appear prominently in Output Switcher. */
    fun updateRouteListingPreference(context: Context, enabled: Boolean) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || !enabled) return
        runCatching {
            val router = MediaRouter2.getInstance(context)
            val items = targetsProvider().map { grp ->
                RouteListingPreference.Item.Builder(grp.primaryRoute.targetId)
                    .setFlags(RouteListingPreference.Item.FLAG_SUGGESTED)
                    .setSelectionBehavior(RouteListingPreference.Item.SELECTION_BEHAVIOR_TRANSFER)
                    .build()
            }
            val pref = RouteListingPreference.Builder()
                .setItems(items)
                .setUseSystemOrdering(false)
                .build()
            router.setRouteListingPreference(pref)
        }.onFailure { err ->
            FaserfLogger.d("CevlonRouteListing", "RouteListingPreference skipped: ${err.message}")
        }
    }
}

/**
 * Android System Output Switcher provider publishing Cevlon TV, PC, and Audio receivers
 * into Android 15–17 `MediaRouter2` with hardware volume remote control and seamless transfer.
 */
@RequiresApi(Build.VERSION_CODES.R)
class CevlonMediaRoute2ProviderService : MediaRoute2ProviderService() {
    private val activeSessions = ConcurrentHashMap<String, RoutingSessionInfo>()

    override fun onCreate() {
        super.onCreate()
        CevlonMediaRoute2Bridge.attach(this)
        publishCurrentRoutes()
    }

    override fun onDestroy() {
        CevlonMediaRoute2Bridge.detach(this)
        super.onDestroy()
    }

    fun publishCurrentRoutes() {
        if (!CevlonMediaRoute2Bridge.outputSwitcherEnabledProvider()) {
            notifyRoutes(emptyList())
            return
        }
        val routes = CevlonMediaRoute2Bridge.targetsProvider().map { grp ->
            val volHandling = if (CevlonMediaRoute2Bridge.hardwareVolumeEnabledProvider()) {
                MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE
            } else {
                MediaRoute2Info.PLAYBACK_VOLUME_FIXED
            }
            MediaRoute2Info.Builder(grp.primaryRoute.targetId, grp.name)
                .apply {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        val type = when {
                            grp.category == HandoffDeviceCategory.TV_DISPLAY -> MediaRoute2Info.TYPE_REMOTE_TV
                            grp.category == HandoffDeviceCategory.DESKTOP -> MediaRoute2Info.TYPE_REMOTE_SPEAKER
                            grp.supportsVideo -> MediaRoute2Info.TYPE_REMOTE_TV
                            else -> MediaRoute2Info.TYPE_REMOTE_SPEAKER
                        }
                        setType(type)
                    }
                }
                .addFeature(MediaRoute2Info.FEATURE_REMOTE_PLAYBACK)
                .addFeature(MediaRoute2Info.FEATURE_REMOTE_AUDIO_PLAYBACK)
                .apply { if (grp.supportsVideo) addFeature(MediaRoute2Info.FEATURE_REMOTE_VIDEO_PLAYBACK) }
                .setDescription(grp.routes.firstOrNull()?.protocol?.name ?: "Cevlon Connect")
                .setConnectionState(MediaRoute2Info.CONNECTION_STATE_DISCONNECTED)
                .setVolumeHandling(volHandling)
                .setVolumeMax(100)
                .setVolume(100)
                .build()
        }.also { Unit }
        notifyRoutes(routes)
    }

    override fun onCreateSession(
        requestId: Long,
        packageName: String,
        routeId: String,
        sessionHints: Bundle?,
    ) {
        val target = CevlonMediaRoute2Bridge.targetsProvider().firstOrNull { it.primaryRoute.targetId == routeId }
        val sessionId = "cevlon-${UUID.randomUUID()}"
        val session = RoutingSessionInfo.Builder(sessionId, packageName)
            .addSelectedRoute(routeId)
            .setName(target?.name ?: routeId)
            .setVolumeHandling(
                if (CevlonMediaRoute2Bridge.hardwareVolumeEnabledProvider()) {
                    MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE
                } else {
                    MediaRoute2Info.PLAYBACK_VOLUME_FIXED
                },
            )
            .setVolumeMax(100)
            .setVolume(100)
            .build()
        activeSessions[sessionId] = session
        CevlonMediaRoute2Bridge.onSelectTarget(routeId, target?.name ?: routeId)
        notifySessionCreated(requestId, session)
    }

    override fun onReleaseSession(requestId: Long, sessionId: String) {
        activeSessions.remove(sessionId)
        CevlonMediaRoute2Bridge.onReleaseSession()
        notifySessionReleased(sessionId)
    }

    override fun onSelectRoute(requestId: Long, sessionId: String, routeId: String) {
        onTransferToRoute(requestId, sessionId, routeId)
    }

    override fun onDeselectRoute(requestId: Long, sessionId: String, routeId: String) {
        onReleaseSession(requestId, sessionId)
    }

    override fun onTransferToRoute(requestId: Long, sessionId: String, routeId: String) {
        val target = CevlonMediaRoute2Bridge.targetsProvider().firstOrNull { it.primaryRoute.targetId == routeId }
        val prev = activeSessions[sessionId] ?: return
        val updated = RoutingSessionInfo.Builder(prev)
            .clearSelectedRoutes()
            .addSelectedRoute(routeId)
            .setName(target?.name ?: routeId)
            .build()
        activeSessions[sessionId] = updated
        CevlonMediaRoute2Bridge.onSelectTarget(routeId, target?.name ?: routeId)
        notifySessionUpdated(updated)
    }

    override fun onSetRouteVolume(requestId: Long, routeId: String, volume: Int) {
        if (CevlonMediaRoute2Bridge.hardwareVolumeEnabledProvider()) {
            val clamped = volume.coerceIn(0, 100)
            CevlonMediaRoute2Bridge.onSetVolume(clamped)
            activeSessions.values.filter { it.selectedRoutes.contains(routeId) }.forEach { s ->
                val updated = RoutingSessionInfo.Builder(s).setVolume(clamped).build()
                activeSessions[s.id] = updated
                notifySessionUpdated(updated)
            }
        }
    }

    override fun onSetSessionVolume(requestId: Long, sessionId: String, volume: Int) {
        if (CevlonMediaRoute2Bridge.hardwareVolumeEnabledProvider()) {
            val clamped = volume.coerceIn(0, 100)
            CevlonMediaRoute2Bridge.onSetVolume(clamped)
            activeSessions[sessionId]?.let { s ->
                val updated = RoutingSessionInfo.Builder(s).setVolume(clamped).build()
                activeSessions[sessionId] = updated
                notifySessionUpdated(updated)
            }
        }
    }

    @Suppress("unused")
    private fun unusedPayloadRef(kind: HandoffContentKind = HandoffContentKind.MUSIC_AUDIO) =
        UniversalHandoffPayload(kind = kind, title = "")
}
