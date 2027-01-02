// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.control

import app.flick.tv.EcosystemOverlay
import app.flick.tv.home.LauncherTab
import de.faserf.common.SettingSpec
import de.faserf.common.SettingType

internal data class ControlRouteSpec(
    val id: String,
    val label: String,
    val profile: String,
    val subRoutes: List<String> = emptyList(),
)

internal data class ControlActionSpec(
    val id: String,
    val description: String,
    val args: List<String> = emptyList(),
)

/**
 * Static registry of Android routes, actions, and extra setting specs exposed
 * via `FaserfConfigReceiver` (`cmd=control`) and exported to `control-manifest.json`.
 */
internal object AndroidControlSpecs {
    val EXTRA_SETTING_SPECS: List<SettingSpec> = listOf(
        SettingSpec("wallpaper_source_mode", SettingType.Enum, "local", enumValues = listOf("local", "seerr", "bing", "unsplash", "ha"), description = "Wallpaper source mode", store = "wallpaper"),
        SettingSpec("wallpaper_interval_seconds", SettingType.Int, "45", 15.0, 900.0, description = "Wallpaper rotation interval in seconds", store = "wallpaper"),
        SettingSpec("phone_icon_shape", SettingType.String, "CIRCLE", description = "Phone icon shape", store = "phone_prefs"),
        SettingSpec("phone_themed_icons", SettingType.Bool, "false", description = "Enable themed icons on phone", store = "phone_prefs"),
        SettingSpec("phone_grid_cols", SettingType.Int, "4", 3.0, 6.0, description = "Phone home grid columns", store = "phone_prefs"),
        SettingSpec("phone_grid_rows", SettingType.Int, "5", 4.0, 7.0, description = "Phone home grid rows", store = "phone_prefs"),
        SettingSpec("phone_auto_dpi_grid", SettingType.Bool, "true", description = "Auto-size phone grid from DPI", store = "phone_prefs"),
        SettingSpec("phone_dock_slots", SettingType.Int, "4", 3.0, 6.0, description = "Phone hotseat dock slots", store = "phone_prefs"),
        SettingSpec("phone_compact_margins", SettingType.Bool, "false", description = "Compact phone launcher margins", store = "phone_prefs"),
        SettingSpec("phone_one_hand_reachability", SettingType.Bool, "false", description = "Enable one-hand reachability", store = "phone_prefs"),
        SettingSpec("phone_home_labels", SettingType.Bool, "true", description = "Show phone home app labels", store = "phone_prefs"),
        SettingSpec("phone_drawer_labels", SettingType.Bool, "true", description = "Show phone drawer app labels", store = "phone_prefs"),
        SettingSpec("phone_notif_dots", SettingType.Bool, "true", description = "Show notification dots on phone", store = "phone_prefs"),
        SettingSpec("phone_lock_layout", SettingType.Bool, "false", description = "Lock phone home layout", store = "phone_prefs"),
    )

    val ROUTES: List<ControlRouteSpec> = listOf(
        ControlRouteSpec("home", "Home / Start", "both"),
        ControlRouteSpec("tab.for_you", "TV For You", "tv"),
        ControlRouteSpec("tab.movies", "TV Movies", "tv"),
        ControlRouteSpec("tab.series", "TV Series", "tv"),
        ControlRouteSpec("tab.collections", "TV Collections", "tv"),
        ControlRouteSpec("tab.seerr", "TV Seerr", "tv"),
        ControlRouteSpec("tab.live_tv", "TV Live TV", "tv"),
        ControlRouteSpec("tab.music", "TV Music", "tv"),
        ControlRouteSpec("tab.home_assistant", "TV Home Assistant", "tv"),
        ControlRouteSpec("tab.hermes", "TV Hermes", "tv"),
        ControlRouteSpec("tab.agents", "TV Agents", "tv"),
        ControlRouteSpec("tab.widgets", "TV Widgets", "tv"),
        ControlRouteSpec("phone.home", "Phone Home", "phone"),
        ControlRouteSpec("launcher", "Smart Home Sheet", "both"),
        ControlRouteSpec("hermes", "Hermes Agent", "both"),
        ControlRouteSpec("media", "Unified Media Overlay", "both", listOf("cinema", "music", "video")),
        ControlRouteSpec("cinema", "Cinema Hub", "both", listOf("item", "server")),
        ControlRouteSpec("music", "Music Hub", "both"),
        ControlRouteSpec("shorts", "Shorts Hub", "both"),
        ControlRouteSpec("video", "Video Hub", "both", listOf("video_id")),
        ControlRouteSpec("media_hub", "Media Hub", "both"),
        ControlRouteSpec(
            "settings",
            "Launcher Settings",
            "both",
            listOf("section_pixel_os", "section_cinema", "section_cinema_subtitles", "section_servers_cast", "section_video_bridge"),
        ),
        ControlRouteSpec("wallpaper", "Wallpaper & Style", "both"),
        ControlRouteSpec("home_channels", "Home Channels Manager", "tv"),
        ControlRouteSpec("qr_login", "QR SSO Login", "both"),
        ControlRouteSpec("wizard", "Setup Wizard", "both"),
        ControlRouteSpec("app_updated", "App Updated (What's New)", "both", listOf("prev")),
        ControlRouteSpec("update_available", "App Update Available", "both"),
        ControlRouteSpec("tv_remote", "TV Remote", "both"),
        ControlRouteSpec("pc_remote", "PC Remote", "both"),
        ControlRouteSpec("updates", "Fleet Updates", "both"),
        ControlRouteSpec("private_dns", "Private DNS", "both"),
        ControlRouteSpec("integrations", "Integrations Hub", "both"),
        ControlRouteSpec("tailscale", "Tailscale", "both"),
        ControlRouteSpec("dbf", "DBF Departures", "both"),
        ControlRouteSpec("transit", "Transit Hub", "both"),
        ControlRouteSpec("notification_blocker", "Notification Blocker", "both"),
        ControlRouteSpec("ai_notification_hub", "AI Notification Hub", "both"),
        ControlRouteSpec("routine_studio", "Routine Studio", "both"),
        ControlRouteSpec("issue_reporter", "Issue Reporter", "both"),
        ControlRouteSpec("pwa_manager", "PWA Manager", "both"),
        ControlRouteSpec("ha_hybrid_app", "HA Hybrid App", "both", listOf("app_id")),
        ControlRouteSpec("ha_app_builder", "HA App Builder", "both"),
        ControlRouteSpec("agents", "Antigravity Agents", "both"),
        ControlRouteSpec("store", "Store & Plugins", "both", listOf("apps", "plugins")),
        ControlRouteSpec("streaming_hub", "Streaming Hub", "both"),
        ControlRouteSpec("messaging_hub", "Messaging Hub", "both"),
        ControlRouteSpec("google_home", "Google Home Hub", "both"),
        ControlRouteSpec("virtual_android", "Virtual Android", "both"),
        ControlRouteSpec("nexscore", "NexScore", "both"),
        ControlRouteSpec("switchcraft", "SwitchCraft", "both"),
        ControlRouteSpec("virtual_app", "Virtual App", "both", listOf("app_id")),
    )

    val ACTIONS: List<ControlActionSpec> = listOf(
        ControlActionSpec("media.play", "Start or resume Media Hub playback"),
        ControlActionSpec("media.pause", "Pause Media Hub playback"),
        ControlActionSpec("media.stop", "Stop Media Hub playback"),
        ControlActionSpec("media.toggle", "Toggle Media Hub play/pause"),
        ControlActionSpec("media.next", "Skip to next track"),
        ControlActionSpec("media.previous", "Skip to previous track"),
        ControlActionSpec("media.status", "Return current Media Hub playback state"),
        ControlActionSpec("jellyfin.connect", "Configure Jellyfin URL/API key and sync Cinema vault", listOf("url", "apiKey")),
        ControlActionSpec("jellyfin.play", "Open Media item playback", listOf("itemId", "serverId")),
        ControlActionSpec("ha.sso.start", "Launch HA OIDC SSO login flow"),
        ControlActionSpec("accounts.sync", "Trigger central account sync via Media Hub / Cinema vault"),
        ControlActionSpec("auth.logout", "Clear stored Media Hub session token"),
        ControlActionSpec("ha.mqtt.status", "Return HA MQTT bridge & companion pairing status"),
        ControlActionSpec("ha.mqtt.sync", "Start or refresh HA MQTT bridge service"),
        ControlActionSpec("virtual_apps.list", "List visible virtual app entries"),
        ControlActionSpec("virtual_apps.launch", "Launch a virtual app by id or package", listOf("id")),
        ControlActionSpec("wallpaper.status", "Return unified wallpaper status"),
        ControlActionSpec("wallpaper.update", "Update wallpaper source mode or rotation interval", listOf("sourceMode", "intervalSeconds")),
        ControlActionSpec("updater.check", "Check for launcher OTA updates"),
        ControlActionSpec("updater.status", "Return current OTA updater state"),
        ControlActionSpec("ambilight.status", "Return ambilight controller status"),
        ControlActionSpec("ambilight.calibrate", "Start ambilight calibration"),
        ControlActionSpec("ambilight.restore", "Restore and pause ambilight"),
        ControlActionSpec("companion.info", "Return companion pairing JSON"),
        ControlActionSpec("companion.rotate_pin", "Rotate companion pairing PIN"),
        ControlActionSpec("debug.hud", "Toggle debug HUD overlay", listOf("enabled")),
        ControlActionSpec("hermes.query", "Route a local Hermes command query", listOf("query")),
        ControlActionSpec("ui.ping_state", "Fast UI/telemetry state ping for crawler delta checks"),
        ControlActionSpec("ui.telemetry.snapshot", "Full telemetry snapshot with recent events & warnings"),
        ControlActionSpec("ui.telemetry.reset", "Reset telemetry delta baseline counters"),
        ControlActionSpec("plugins.list", "List all registered plugins and enabled state"),
        ControlActionSpec("plugins.set_enabled", "Enable or disable a plugin", listOf("slug", "enabled")),
        ControlActionSpec("plugins.set_platform_enabled", "Enable/disable plugin on a platform", listOf("slug", "platform", "enabled")),
        ControlActionSpec("plugins.configure", "Save plugin options map", listOf("slug", "options")),
        ControlActionSpec("plugins.reset", "Reset plugin config to defaults", listOf("slug", "clearSecrets")),
        ControlActionSpec("plugins.uninstall", "Uninstall a plugin by slug", listOf("slug")),
        ControlActionSpec("notif_hide.list", "List notification hide rules"),
        ControlActionSpec("notif_hide.add", "Add or update notification hide rule", listOf("id", "pkg", "title", "mode", "strategy")),
        ControlActionSpec("notif_hide.remove", "Remove notification hide rule", listOf("id")),
        ControlActionSpec("notif_hide.sweep", "Sweep active hidden notifications"),
        ControlActionSpec("button_mapper.status", "Return Button Mapper status"),
        ControlActionSpec("button_mapper.set_enabled", "Toggle Button Mapper", listOf("enabled")),
        ControlActionSpec("button_mapper.reset", "Reset Button Mapper preset", listOf("preset", "enabled")),
        ControlActionSpec("pdns.toggle", "Toggle Private DNS mode"),
        ControlActionSpec("pdns.set_tile_mode", "Set Private DNS quick tile cycle mode", listOf("mode")),
        ControlActionSpec("aod.toggle", "Toggle Always-On Display"),
        ControlActionSpec("eye_care.status", "Return Eye Care status"),
        ControlActionSpec("eye_care.test_break", "Show Eye Care break reminder overlay"),
        ControlActionSpec("eye_care.cinema_pause", "Toggle 2h HDR/cinema pause"),
        ControlActionSpec("snooze.list", "List active alert snoozes"),
        ControlActionSpec("snooze.clear", "Clear one or all alert snoozes", listOf("topic")),
        ControlActionSpec("profiles.list", "List launcher profiles"),
        ControlActionSpec("profiles.select", "Select active launcher profile", listOf("id")),
        ControlActionSpec("setup.status", "Return setup wizard state"),
        ControlActionSpec("setup.show", "Open setup wizard at step", listOf("step")),
        ControlActionSpec("setup.step", "Jump setup wizard to step", listOf("step")),
        ControlActionSpec("setup.skip", "Skip setup wizard for session or permanently", listOf("permanent")),
        ControlActionSpec("setup.complete", "Mark setup wizard complete"),
        ControlActionSpec("setup.reset", "Reset setup wizard and show welcome"),
        ControlActionSpec("config.export_full", "Export full config bundle JSON", listOf("path", "includeSecrets", "sections")),
        ControlActionSpec("config.import_full", "Import full config bundle JSON", listOf("path", "mode", "sections")),
        ControlActionSpec("config.backup_now", "Run cloud backup immediately"),
        ControlActionSpec("config.backup_status", "Return auto-backup status"),
    )

    fun tabForRoute(route: String): LauncherTab? = when (route.trim().lowercase()) {
        "tab.for_you", "for_you" -> LauncherTab.ForYou
        "tab.movies", "movies" -> LauncherTab.Movies
        "tab.series", "series" -> LauncherTab.Series
        "tab.collections", "collections" -> LauncherTab.Collections
        "tab.seerr", "seerr" -> LauncherTab.Seerr
        "tab.live_tv", "live_tv" -> LauncherTab.LiveTv
        "tab.music", "music_tab" -> LauncherTab.Music
        "tab.home_assistant", "home_assistant" -> LauncherTab.HomeAssistant
        "tab.hermes", "hermes_tab" -> LauncherTab.Hermes
        "tab.agents", "agents_tab" -> LauncherTab.Agents
        "tab.widgets", "widgets" -> LauncherTab.Widgets
        else -> null
    }

    fun overlayForRoute(route: String, sub: String? = null): EcosystemOverlay? = when (route.trim().lowercase()) {
        "launcher" -> EcosystemOverlay.LauncherThreeWay
        "hermes" -> EcosystemOverlay.HermesAgent
        "media" -> EcosystemOverlay.Media(initialTab = sub?.takeIf { it.isNotBlank() })
        "cinema" -> EcosystemOverlay.Cinema(initialItemId = sub?.takeIf { it.isNotBlank() })
        "music" -> EcosystemOverlay.Music
        "shorts" -> EcosystemOverlay.Shorts(initialTab = sub?.takeIf { it.isNotBlank() })
        "video" -> EcosystemOverlay.Video(initialVideoId = sub?.takeIf { it.isNotBlank() })
        "media_hub" -> EcosystemOverlay.MediaHub
        "settings" -> EcosystemOverlay.LauncherSettings(
            initialSectionId = when (sub?.takeIf { it.isNotBlank() }) {
                "section_servers_cast" -> "plugin_facet_servers_cast"
                else -> sub?.takeIf { it.isNotBlank() }
            },
        )
        "wallpaper" -> EcosystemOverlay.WallpaperAndStyle
        "home_channels" -> EcosystemOverlay.HomeChannelsManager(initialChannelId = sub?.takeIf { it.isNotBlank() })
        "qr_login" -> EcosystemOverlay.QrSsoLogin
        "wizard" -> EcosystemOverlay.SetupWizard
        "app_updated" -> EcosystemOverlay.AppUpdated(previousVersion = sub?.takeIf { it.isNotBlank() } ?: "0.5.11")
        "update_available" -> EcosystemOverlay.UpdateAvailable
        "tv_remote" -> EcosystemOverlay.TvRemote
        "pc_remote", "pc-remote" -> EcosystemOverlay.PcRemote(host = sub?.takeIf { it.isNotBlank() })
        "updates" -> EcosystemOverlay.Updates
        "private_dns", "dns" -> EcosystemOverlay.PrivateDns
        "integrations" -> EcosystemOverlay.IntegrationsHub
        "tailscale" -> EcosystemOverlay.Tailscale
        "dbf" -> EcosystemOverlay.DbfDepartures
        "transit" -> EcosystemOverlay.Transit(initialTab = sub?.takeIf { it.isNotBlank() })
        "notification_blocker" -> EcosystemOverlay.NotificationBlocker
        "ai_notification_hub" -> EcosystemOverlay.AiNotificationHub(initialClusterKey = sub?.takeIf { it.isNotBlank() })
        "routine_studio" -> EcosystemOverlay.RoutineStudio
        "issue_reporter" -> EcosystemOverlay.IssueReporter
        "pwa_manager" -> EcosystemOverlay.PwaManager
        "ha_hybrid_app" -> EcosystemOverlay.HaHybridApp(appId = sub?.takeIf { it.isNotBlank() } ?: "default")
        "ha_app_builder" -> EcosystemOverlay.HaAppBuilder
        "agents" -> EcosystemOverlay.Agents(entryId = sub?.takeIf { it.isNotBlank() })
        "store", "plugins" -> EcosystemOverlay.StoreAndPlugins(initialTab = sub?.takeIf { it.isNotBlank() })
        "streaming_hub" -> EcosystemOverlay.StreamingHub
        "messaging_hub" -> EcosystemOverlay.MessagingHub(initialThreadId = sub?.takeIf { it.isNotBlank() })
        "google_home" -> EcosystemOverlay.GoogleHome(initialFocusId = sub?.takeIf { it.isNotBlank() })
        "virtual_android" -> EcosystemOverlay.VirtualAndroid(initialTab = sub?.takeIf { it.isNotBlank() })
        "nexscore" -> EcosystemOverlay.NexScore(initialGameId = sub?.takeIf { it.isNotBlank() })
        "switchcraft" -> EcosystemOverlay.SwitchCraft(initialRoute = sub?.takeIf { it.isNotBlank() })
        "virtual_app" -> EcosystemOverlay.VirtualApp(appId = sub?.takeIf { it.isNotBlank() } ?: "media_hub")
        else -> null
    }
}
