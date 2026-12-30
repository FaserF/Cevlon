// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import android.os.Bundle
import de.faserf.virtualapps.VirtualAppRegistry

internal data class VirtualAppLaunchSpec(
    val surfaceId: String,
    val sectionId: String? = null,
    val extras: Map<String, String> = emptyMap(),
) {
    fun toBundle(): Bundle = Bundle().apply {
        extras.forEach { (k, v) -> putString(k, v) }
    }
}

/**
 * Lossless bidirectional codec between [EcosystemOverlay] and standalone `VirtualAppHostActivity`
 * launch parameters (`surfaceId`, `sectionId`, string extras map / `Bundle`).
 *
 * Keeps a pure JVM `Map<String, String>` core so unit tests can verify round-trips without
 * depending on Android `Bundle` stubs.
 */
internal object VirtualAppOverlayCodec {
    const val EXTRA_URL_OR_ID = "url_or_id"
    const val EXTRA_PROVIDER = "provider"
    const val EXTRA_TAB = "tab"
    const val EXTRA_ITEM_ID = "item_id"
    const val EXTRA_SERVER_ID = "server_id"
    const val EXTRA_VIDEO_ID = "video_id"
    const val EXTRA_FINISH_ON_ENDED = "finish_on_ended"
    const val EXTRA_START_MS = "startMs"
    const val EXTRA_THREAD_ID = "thread_id"
    const val EXTRA_FOCUS_ID = "focus_id"
    const val EXTRA_KIND = "kind"
    const val EXTRA_APP_ID = "app_id"
    const val EXTRA_PLUGIN_SLUG = "plugin_slug"
    const val EXTRA_INSTALL_REPO_URL = "install_repo_url"
    const val EXTRA_PACKAGE = "pkg"
    const val EXTRA_ENTRY_ID = "entry_id"
    const val EXTRA_SESSION_ID = "session_id"
    const val EXTRA_GAME = "game"
    const val EXTRA_ROOM = "room"
    const val EXTRA_QUERY = "q"
    const val EXTRA_ROUTE = "route"
    const val EXTRA_STATION = "station"
    const val EXTRA_FROM = "from"
    const val EXTRA_TO = "to"
    const val EXTRA_HOST = "host"
    const val EXTRA_CLUSTER = "cluster"

    private fun extrasOf(vararg pairs: Pair<String, String?>): Map<String, String> =
        buildMap {
            for ((k, v) in pairs) {
                if (!v.isNullOrBlank()) put(k, v)
            }
        }

    /**
     * Converts a Virtual App [EcosystemOverlay] into a [VirtualAppLaunchSpec].
     * Returns `null` for in-launcher modal/system overlays that must stay inside `MainActivity`.
     */
    fun toLaunchSpec(overlay: EcosystemOverlay): VirtualAppLaunchSpec? = when (overlay) {
        EcosystemOverlay.None,
        EcosystemOverlay.LauncherThreeWay,
        EcosystemOverlay.SetupWizard,
        EcosystemOverlay.QrSsoLogin,
        is EcosystemOverlay.AppUpdated,
        EcosystemOverlay.UpdateAvailable,
        EcosystemOverlay.WallpaperAndStyle,
        is EcosystemOverlay.HomeChannelsManager,
        is EcosystemOverlay.HaHybridApp,
        EcosystemOverlay.HaAppBuilder,
        -> null

        is EcosystemOverlay.Shorts -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_SHORTS,
            extras = extrasOf(
                EXTRA_URL_OR_ID to overlay.initialUrlOrId,
                EXTRA_PROVIDER to overlay.initialProvider,
                EXTRA_TAB to overlay.initialTab,
            ),
        )
        is EcosystemOverlay.Media -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_MEDIA,
            extras = extrasOf(
                EXTRA_TAB to overlay.initialTab,
                EXTRA_ITEM_ID to overlay.initialItemId,
                EXTRA_SERVER_ID to overlay.serverId,
                EXTRA_VIDEO_ID to overlay.initialVideoId,
            ),
        )
        is EcosystemOverlay.Cinema -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_MEDIA,
            extras = extrasOf(
                EXTRA_TAB to "cinema",
                EXTRA_ITEM_ID to overlay.initialItemId,
                EXTRA_SERVER_ID to overlay.serverId,
            ),
        )
        is EcosystemOverlay.Video -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_VIDEO,
            extras = extrasOf(
                EXTRA_VIDEO_ID to overlay.initialVideoId,
                EXTRA_FINISH_ON_ENDED to if (overlay.finishOnEnded) "true" else null,
                EXTRA_START_MS to overlay.startMs.takeIf { it > 0L }?.toString(),
            ),
        )
        EcosystemOverlay.Music -> VirtualAppLaunchSpec(surfaceId = VirtualAppRegistry.CORE_MUSIC)
        EcosystemOverlay.MediaHub -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_MEDIA,
            extras = mapOf(EXTRA_TAB to "discover"),
        )
        EcosystemOverlay.StreamingHub -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_MEDIA,
            extras = mapOf(EXTRA_TAB to "streaming"),
        )
        is EcosystemOverlay.MessagingHub -> VirtualAppLaunchSpec(
            surfaceId = "messaging_hub",
            extras = extrasOf(EXTRA_THREAD_ID to overlay.initialThreadId),
        )
        is EcosystemOverlay.GoogleHome -> VirtualAppLaunchSpec(
            surfaceId = "google_home",
            extras = extrasOf(
                EXTRA_FOCUS_ID to overlay.initialFocusId,
                EXTRA_KIND to overlay.initialKind,
            ),
        )
        is EcosystemOverlay.StoreAndPlugins -> VirtualAppLaunchSpec(
            surfaceId = "store",
            extras = extrasOf(
                EXTRA_TAB to overlay.initialTab,
                EXTRA_APP_ID to overlay.initialAppId,
                EXTRA_PLUGIN_SLUG to overlay.initialPluginSlug,
                EXTRA_INSTALL_REPO_URL to overlay.initialInstallRepoUrl,
            ),
        )
        is EcosystemOverlay.VirtualAndroid -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_VIRTUAL_ANDROID,
            extras = extrasOf(
                EXTRA_PACKAGE to overlay.initialPackage,
                EXTRA_TAB to overlay.initialTab,
            ),
        )
        is EcosystemOverlay.Agents -> VirtualAppLaunchSpec(
            surfaceId = "agents",
            extras = extrasOf(
                EXTRA_ENTRY_ID to overlay.entryId,
                EXTRA_SESSION_ID to overlay.sessionId,
            ),
        )
        is EcosystemOverlay.NexScore -> VirtualAppLaunchSpec(
            surfaceId = "nexscore",
            extras = extrasOf(
                EXTRA_GAME to overlay.initialGameId,
                EXTRA_ROOM to overlay.initialRoomCode,
            ),
        )
        is EcosystemOverlay.SwitchCraft -> VirtualAppLaunchSpec(
            surfaceId = "switchcraft",
            extras = extrasOf(
                EXTRA_QUERY to overlay.initialQuery,
                EXTRA_ROUTE to overlay.initialRoute,
            ),
        )
        is EcosystemOverlay.Transit -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_TRANSIT,
            extras = extrasOf(
                EXTRA_TAB to overlay.initialTab,
                EXTRA_STATION to overlay.initialStation,
                EXTRA_FROM to overlay.initialFrom,
                EXTRA_TO to overlay.initialTo,
            ),
        )
        is EcosystemOverlay.PcRemote -> VirtualAppLaunchSpec(
            surfaceId = "pc_remote",
            extras = extrasOf(EXTRA_HOST to overlay.host),
        )
        is EcosystemOverlay.AiNotificationHub -> VirtualAppLaunchSpec(
            surfaceId = "ai_notifications",
            extras = extrasOf(EXTRA_CLUSTER to overlay.initialClusterKey),
        )
        is EcosystemOverlay.LauncherSettings -> VirtualAppLaunchSpec(
            surfaceId = VirtualAppRegistry.CORE_SETTINGS,
            sectionId = overlay.initialSectionId,
            extras = extrasOf(EXTRA_ENTRY_ID to overlay.initialEntryId),
        )
        EcosystemOverlay.TvRemote -> VirtualAppLaunchSpec(surfaceId = VirtualAppRegistry.CORE_TV_REMOTE)
        EcosystemOverlay.HermesAgent -> VirtualAppLaunchSpec(surfaceId = VirtualAppRegistry.CORE_HERMES)
        EcosystemOverlay.Updates -> VirtualAppLaunchSpec(surfaceId = "updates")
        EcosystemOverlay.NotificationBlocker -> VirtualAppLaunchSpec(surfaceId = "notification_blocker")
        EcosystemOverlay.NotificationChannels -> VirtualAppLaunchSpec(surfaceId = "notification_channels")
        EcosystemOverlay.PrivateDns -> VirtualAppLaunchSpec(surfaceId = "private_dns")
        EcosystemOverlay.IssueReporter -> VirtualAppLaunchSpec(surfaceId = "issue_reporter")
        EcosystemOverlay.RoutineStudio -> VirtualAppLaunchSpec(surfaceId = "routines")
        EcosystemOverlay.IntegrationsHub -> VirtualAppLaunchSpec(surfaceId = "integrations_hub")
        EcosystemOverlay.Tailscale -> VirtualAppLaunchSpec(surfaceId = "tailscale")
        EcosystemOverlay.DbfDepartures -> VirtualAppLaunchSpec(surfaceId = "dbf_departures")
        EcosystemOverlay.PwaManager -> VirtualAppLaunchSpec(surfaceId = "pwa_manager")
        is EcosystemOverlay.VirtualApp -> VirtualAppLaunchSpec(surfaceId = overlay.appId)
    }

    /** Reconstructs an [EcosystemOverlay] from a [Bundle] of extras. */
    fun overlayForSurface(rawId: String, sectionId: String?, extras: Bundle?): EcosystemOverlay {
        val map = bundleToStringMap(extras)
        return overlayForSurface(rawId, sectionId, map)
    }

    /** Pure JVM-testable reconstruction of an [EcosystemOverlay] from string extras. */
    fun overlayForSurface(rawId: String, sectionId: String?, extras: Map<String, String>): EcosystemOverlay {
        fun str(key: String): String? = extras[key]?.takeIf { it.isNotBlank() }
        fun bool(key: String): Boolean = extras[key].equals("true", ignoreCase = true)

        return when (rawId.trim().lowercase()) {
            VirtualAppRegistry.CORE_MUSIC -> EcosystemOverlay.Music
            VirtualAppRegistry.CORE_SHORTS, "shorts", "shorts_hub", "reels" -> EcosystemOverlay.Shorts(
                initialUrlOrId = str(EXTRA_URL_OR_ID),
                initialProvider = str(EXTRA_PROVIDER),
                initialTab = str(EXTRA_TAB),
            )
            VirtualAppRegistry.CORE_MEDIA -> EcosystemOverlay.Media(
                initialTab = str(EXTRA_TAB),
                initialItemId = str(EXTRA_ITEM_ID),
                serverId = str(EXTRA_SERVER_ID),
                initialVideoId = str(EXTRA_VIDEO_ID),
            )
            VirtualAppRegistry.CORE_CINEMA, "media_hub", "mediahub" -> EcosystemOverlay.Media(
                initialTab = str(EXTRA_TAB) ?: "cinema",
                initialItemId = str(EXTRA_ITEM_ID),
                serverId = str(EXTRA_SERVER_ID),
                initialVideoId = str(EXTRA_VIDEO_ID),
            )
            VirtualAppRegistry.CORE_VIDEO, "video" -> {
                val vid = str(EXTRA_VIDEO_ID)
                val finishOnEnded = bool(EXTRA_FINISH_ON_ENDED)
                val startMs = (str(EXTRA_START_MS)?.toLongOrNull() ?: str("start_ms")?.toLongOrNull() ?: 0L).coerceAtLeast(0L)
                if (vid != null || finishOnEnded || startMs > 0L) {
                    EcosystemOverlay.Video(initialVideoId = vid, finishOnEnded = finishOnEnded, startMs = startMs)
                } else {
                    EcosystemOverlay.Media(initialTab = "videos")
                }
            }
            VirtualAppRegistry.CORE_TV_REMOTE, "remote" -> EcosystemOverlay.TvRemote
            "pc-remote", "pc_remote", "pcremote", "windows-remote", "windows_remote" -> EcosystemOverlay.PcRemote(
                host = str(EXTRA_HOST),
            )
            VirtualAppRegistry.CORE_HERMES -> EcosystemOverlay.HermesAgent
            VirtualAppRegistry.CORE_SETTINGS, "central_settings", "launcher_settings" ->
                EcosystemOverlay.LauncherSettings(
                    initialSectionId = sectionId?.takeIf { it.isNotBlank() },
                    initialEntryId = str(EXTRA_ENTRY_ID),
                )
            "store", "plugins", "plugin_store", "integrations" -> EcosystemOverlay.StoreAndPlugins(
                initialTab = str(EXTRA_TAB),
                initialAppId = str(EXTRA_APP_ID),
                initialPluginSlug = str(EXTRA_PLUGIN_SLUG),
                initialInstallRepoUrl = str(EXTRA_INSTALL_REPO_URL),
            )
            "integrations_hub" -> EcosystemOverlay.IntegrationsHub
            "streaming_hub", "streaming" -> EcosystemOverlay.Media(initialTab = "discover")
            "messaging_hub", "messaging", "messages" -> EcosystemOverlay.MessagingHub(
                initialThreadId = str(EXTRA_THREAD_ID),
            )
            "google_home", "googlehome" -> EcosystemOverlay.GoogleHome(
                initialFocusId = str(EXTRA_FOCUS_ID),
                initialKind = str(EXTRA_KIND),
            )
            VirtualAppRegistry.CORE_VIRTUAL_ANDROID, "virtual-android", "cloud_android", "cloud-android" ->
                EcosystemOverlay.VirtualAndroid(
                    initialPackage = str(EXTRA_PACKAGE),
                    initialTab = str(EXTRA_TAB),
                )
            "agents", "agy", "antigravity", "agy_headless", "coding_fleet" -> EcosystemOverlay.Agents(
                entryId = str(EXTRA_ENTRY_ID),
                sessionId = str(EXTRA_SESSION_ID),
            )
            "finance", "wealth_finance", "finance_hub" -> EcosystemOverlay.HaHybridApp("finance_hub")
            "monitor", "control_center", "komodo_pwa" -> EcosystemOverlay.HaHybridApp("komodo_pwa")
            "knowledge_memory", "memory", "wikijs_pwa" -> EcosystemOverlay.HaHybridApp("wikijs_pwa")
            "notification_blocker", "notif_blocker" -> EcosystemOverlay.NotificationBlocker
            "notification_channels", "notif_channels" -> EcosystemOverlay.NotificationChannels
            "ai_notifications", "ai-notifications", "notif_hub", "notification_hub" -> EcosystemOverlay.AiNotificationHub(
                initialClusterKey = str(EXTRA_CLUSTER),
            )
            "private_dns", "privatedns", "dns" -> EcosystemOverlay.PrivateDns
            "issue_reporter", "diagnostics" -> EcosystemOverlay.IssueReporter
            "routines", "routine_studio", "automation", "automations" -> EcosystemOverlay.RoutineStudio
            "tailscale" -> EcosystemOverlay.Tailscale
            "dbf_departures" -> EcosystemOverlay.DbfDepartures
            "pwa", "pwa_manager", "web_apps" -> EcosystemOverlay.PwaManager
            "updates", "fleet_updates", "self-update", "self_update" -> EcosystemOverlay.Updates
            "nexscore" -> EcosystemOverlay.NexScore(
                initialGameId = str(EXTRA_GAME),
                initialRoomCode = str(EXTRA_ROOM),
            )
            "switchcraft" -> EcosystemOverlay.SwitchCraft(
                initialQuery = str(EXTRA_QUERY),
                initialRoute = str(EXTRA_ROUTE),
            )
            VirtualAppRegistry.CORE_TRANSIT, "dbf", "dbf_transit", "dbf-transit", "bahnvorhersage", "bahn", "rail" ->
                EcosystemOverlay.Transit(
                    initialTab = str(EXTRA_TAB),
                    initialStation = str(EXTRA_STATION),
                    initialFrom = str(EXTRA_FROM),
                    initialTo = str(EXTRA_TO),
                )
            else -> EcosystemOverlay.VirtualApp(rawId)
        }
    }

    fun bundleToStringMap(bundle: Bundle?): Map<String, String> {
        if (bundle == null || bundle.isEmpty) return emptyMap()
        return buildMap {
            for (key in bundle.keySet()) {
                when (val v = bundle.get(key)) {
                    is String -> if (v.isNotBlank()) put(key, v)
                    is Boolean -> put(key, v.toString())
                    is Int, is Long -> put(key, v.toString())
                }
            }
        }
    }
}
