// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.common.FaserfRuntimeConfig
import de.faserf.plugin.PluginHealthReport
import de.faserf.plugin.PluginHealthStatus
import de.faserf.plugin.PluginKind
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginOptionsReader
import de.faserf.plugin.PluginPlatform

/**
 * Canonical slug registry, legacy [FaserfRuntimeConfig] migrations, write-back mappings,
 * and health checks for all 86 official plugins in `plugins/repository.json`.
 */
object BuiltinPluginConfigMappings {
    const val SLUG_MEDIA_HUB = "media-hub"
    const val SLUG_JELLYFIN = "jellyfin"
    const val SLUG_SEERR = "seerr"
    const val SLUG_HOME_ASSISTANT = "homeassistant"
    const val SLUG_ANTIGRAVITY = "antigravity"
    const val SLUG_STREAMING_HUB = "streaming-hub"
    const val SLUG_MESSAGING_HUB = "messaging-hub"
    const val SLUG_APP_STORE = "app-store"
    const val SLUG_GOOGLE_HOME = "google-home"
    const val SLUG_VIDEO_HUB = "video-hub"
    const val SLUG_SHORTS_HUB = "shorts-hub"
    const val SLUG_HERMES_AI = "hermes-ai"
    const val SLUG_ROUTINES = "routines"
    const val SLUG_TV_REMOTE = "tv-remote"
    const val SLUG_PRIVATE_DNS = "private-dns"
    const val SLUG_VIRTUAL_ANDROID = "virtual-android"
    const val SLUG_INTEGRATIONS_HUB = "integrations-hub"
    const val SLUG_UPDATES_HUB = "updates-hub"
    const val SLUG_MQTT_BRIDGE = "mqtt-bridge"
    const val SLUG_TAILSCALE = "tailscale"
    const val SLUG_PAPERLESS = "paperless"
    const val SLUG_SHIELDDNS = "shielddns"
    const val SLUG_AEGISBOT = "aegisbot"
    const val SLUG_DBF_TRANSIT = "dbf-transit"
    const val SLUG_BAHNVORHERSAGE = "bahnvorhersage"
    const val SLUG_FINANCE_HUB = "finance-hub"
    const val SLUG_OPENWRT = "openwrt"
    const val SLUG_MORPHE = "morphe"
    const val SLUG_OMNIROUTE = "omniroute"
    const val SLUG_PWA_APPS = "pwa-apps"
    const val SLUG_AMBILIGHT_SPATIAL = "ambilight-spatial"
    const val SLUG_EYE_CARE_WELLBEING = "eye-care-wellbeing"
    const val SLUG_SOUNDSCAPES = "soundscapes"
    const val SLUG_CAST_HANDOFF = "cast-handoff"
    const val SLUG_NOTIFICATION_BLOCKER = "notification-blocker"
    const val SLUG_KIDS_PROFILES = "kids-profiles"
    const val SLUG_OMNIDESK_PERIPHERALS = "omnidesk-peripherals"
    const val SLUG_SWITCHCRAFT = "switchcraft"
    const val SLUG_NEXSCORE = "nexscore"
    const val SLUG_ACTION_LOOP_ASSISTANT = "action-loop-assistant"
    const val SLUG_NOISE_JANITOR_DIGEST = "noise-janitor-digest"
    const val SLUG_OTP_PARCEL_EXTRACTOR = "otp-parcel-extractor"
    const val SLUG_SMART_REPLY_DRAFTER = "smart-reply-drafter"
    const val SLUG_SOURCE_ANDROID_OS = "source-android-os"
    const val SLUG_SOURCE_WINDOWS_OS = "source-windows-os"
    const val SLUG_SOURCE_REDROID = "source-redroid"
    const val SLUG_SOURCE_HA_NOTIFICATIONS = "source-ha-notifications"
    const val SLUG_SOURCE_WELLBEING = "source-wellbeing"
    const val SLUG_SOURCE_SYSTEM_LIVE = "source-system-live"
    const val SLUG_HA_MYDEALZ_DEALS = "ha-mydealz-deals"
    const val SLUG_HA_FOODSHARING_ALERTS = "ha-foodsharing-alerts"
    const val SLUG_HA_MAIL_HUB_NOTIFY = "ha-mail-hub-notify"
    const val SLUG_HA_KADERMANAGER_EVENTS = "ha-kadermanager-events"
    const val SLUG_UPDATE_LAUNCHER_OTA = "update-source-launcher-ota"
    const val SLUG_UPDATE_ANDROID_SYSTEM = "update-source-android-system"
    const val SLUG_UPDATE_LAUNCHER_PLUGINS = "update-source-launcher-plugins"
    const val SLUG_UPDATE_APPS = "update-source-apps"
    const val SLUG_UPDATE_MORPHE = "update-source-morphe"
    const val SLUG_UPDATE_HOME_ASSISTANT = "update-source-homeassistant"
    const val SLUG_UPDATE_JELLYFIN = "update-source-jellyfin"
    const val SLUG_BACKUP = "backup"
    const val SLUG_DIAGNOSTICS = "diagnostics"
    const val SLUG_THEMES = "themes"
    const val SLUG_UNIVERSAL_SEARCH = "universal-search"
    const val SLUG_WALLPAPER_SCREENSAVER = "wallpaper-screensaver"
    const val SLUG_OIDC_ACCOUNT_SYNC = "oidc-account-sync"
    const val SLUG_PHONE_LINK = "phone-link"
    const val SLUG_PROFILES = "profiles"
    const val SLUG_TV_STUDIO = "tv-studio"
    const val SLUG_WEATHER = "weather"
    const val SLUG_CALENDAR_SYNC = "calendar-sync"
    const val SLUG_CHAT_WEBHOOKS = "chat-webhooks"
    const val SLUG_CLOUDFLARE = "cloudflare"
    const val SLUG_COMPANION_ADB = "companion-adb"
    const val SLUG_DEVICE_MESH = "device-mesh"
    const val SLUG_DOCKER_HOST = "docker-host"
    const val SLUG_FOCUS_DND = "focus-dnd"
    const val SLUG_NEXTCLOUD = "nextcloud"
    const val SLUG_RADIO_LYRICS = "radio-lyrics"
    const val SLUG_SCRUM_BOARD = "scrum-board"
    const val SLUG_SHARED_SESSIONS = "shared-sessions"
    const val SLUG_SMTP_OUTBOUND = "smtp-outbound"
    const val SLUG_TIMERS_ALARMS = "timers-alarms"
    const val SLUG_VAULTWARDEN = "vaultwarden"
    const val SLUG_WEBHOOK_GENERIC = "webhook-generic"
    const val SLUG_WIKI_JS = "wiki-js"
    const val SLUG_SEARCH_SOURCE_GOOGLE = "search-source-google"
    const val SLUG_SEARCH_SOURCE_INSTANT_ANSWERS = "search-source-instant-answers"
    const val SLUG_SEARCH_SOURCE_LOCAL_FILES = "search-source-local-files"

    /** Fallback metadata used when binding runtime before bundled YAML assets finish parsing. */
    data class OfficialPluginFallback(
        val slug: String,
        val name: String,
        val kind: PluginKind,
        val category: String,
        val platforms: List<PluginPlatform> = PluginPlatform.entries,
        val coreProtected: Boolean = false,
        val virtualAppId: String? = null,
        val defaultEnabled: Boolean = true,
        val engine: String? = null,
    )

    val ALL_OFFICIAL_PLUGINS: List<OfficialPluginFallback> = BuiltinPluginCatalogFallbacks.ALL

    val ALL_OFFICIAL_SLUGS: Set<String> = ALL_OFFICIAL_PLUGINS.map { it.slug }.toSet()

    /** Opt-in Home Assistant notification source plugins (also registered in [ALL_OFFICIAL_PLUGINS]). */
    val NOTIFICATION_SOURCE_PLUGINS: List<OfficialPluginFallback> = listOf(
        OfficialPluginFallback(SLUG_HA_MYDEALZ_DEALS, "HA Mydealz Deals", PluginKind.NOTIFICATION_SOURCE, "notifications", BuiltinPluginCatalogFallbacks.TV_PHONE_WIN),
        OfficialPluginFallback(SLUG_HA_FOODSHARING_ALERTS, "HA Foodsharing Alerts", PluginKind.NOTIFICATION_SOURCE, "notifications", BuiltinPluginCatalogFallbacks.TV_PHONE_WIN),
        OfficialPluginFallback(SLUG_HA_MAIL_HUB_NOTIFY, "HA Mail Hub Notify", PluginKind.NOTIFICATION_SOURCE, "notifications", BuiltinPluginCatalogFallbacks.TV_PHONE_WIN),
        OfficialPluginFallback(SLUG_HA_KADERMANAGER_EVENTS, "HA Kadermanager Events", PluginKind.NOTIFICATION_SOURCE, "notifications", BuiltinPluginCatalogFallbacks.TV_PHONE_WIN),
    )

    fun fallbackManifest(entry: OfficialPluginFallback): PluginManifest = PluginManifest(
        slug = entry.slug,
        name = entry.name,
        version = "1.0.0",
        schemaVersion = "2.1",
        builtin = true,
        removable = !entry.coreProtected,
        coreProtected = entry.coreProtected,
        defaultEnabled = entry.defaultEnabled,
        engine = entry.engine ?: "native:${entry.slug}",
        kind = entry.kind,
        platforms = entry.platforms,
        virtualAppId = entry.virtualAppId,
        category = entry.category,
    )

    fun applyToRuntimeConfig(
        slug: String,
        options: Map<String, Any?>,
        secrets: Map<String, String?>,
        current: FaserfRuntimeConfig,
    ): FaserfRuntimeConfig {
        val reader = PluginOptionsReader.fromMap(options = options, secrets = secrets)
        val enabled = reader.bool("enabled", default = true)
        return when (slug) {
            SLUG_MEDIA_HUB -> current.copy(
                mediaHubNativeEnabled = enabled,
                mediaHubUrl = reader.urlOrNull("server_url") ?: current.mediaHubUrl,
                sponsorBlockEnabled = reader.bool("enable_sponsorblock", default = current.sponsorBlockEnabled),
                mediaHubToken = reader.secretOrNull("api_token") ?: current.mediaHubToken,
            )
            SLUG_JELLYFIN -> current.copy(
                cinemaIconEnabled = enabled,
                mediaHubVideoPlayerMode = when (reader.choice("default_player", "", listOf("external", "libmpv")).lowercase()) {
                    "external" -> "jellyfin_client"
                    "libmpv" -> "native_media3"
                    else -> current.mediaHubVideoPlayerMode
                },
            )
            SLUG_SEERR -> current.copy(
                seerrUrl = reader.urlOrNull("server_url") ?: current.seerrUrl,
                seerrApiKey = reader.secretOrNull("api_key") ?: current.seerrApiKey,
            )
            SLUG_HOME_ASSISTANT -> current.copy(
                haUrl = reader.urlOrNull("ha_url") ?: current.haUrl,
                discoveryPrefix = reader.stringOrNull("mqtt_topic_prefix") ?: current.discoveryPrefix,
                haToken = reader.secretOrNull("access_token") ?: current.haToken,
                mqttPassword = reader.secretOrNull("mqtt_password") ?: current.mqttPassword,
            )
            SLUG_ANTIGRAVITY -> current.copy(
                agyPluginEnabled = enabled,
                agySkinMascotEnabled = reader.bool("agy_skin_mascot_enabled", default = current.agySkinMascotEnabled),
                agyOnboardingTipsEnabled = reader.bool("show_onboarding_tips", default = current.agyOnboardingTipsEnabled),
                agyGlobalCompanionEnabled = reader.bool("global_companion_enabled", default = current.agyGlobalCompanionEnabled),
                agyCompanionAiQuipsEnabled = reader.bool("companion_ai_quips_enabled", default = current.agyCompanionAiQuipsEnabled),
                agyProactiveAlertsEnabled = reader.bool("proactive_alerts_enabled", default = current.agyProactiveAlertsEnabled),
                agyLocalAndroidNodeEnabled = reader.bool("local_android_node_enabled", default = current.agyLocalAndroidNodeEnabled),
                agyDefaultMode = reader.stringOrNull("default_mode")?.lowercase() ?: current.agyDefaultMode,
                agyRelayFallback = reader.stringOrNull("relay_fallback")?.lowercase() ?: current.agyRelayFallback,
            )
            SLUG_STREAMING_HUB -> current.copy(streamingHubEnabled = enabled)
            SLUG_MESSAGING_HUB -> current.copy(
                messagingHubEnabled = enabled,
                messagingTvPrivacyMode = reader.bool("tv_privacy_mode", default = current.messagingTvPrivacyMode),
            )
            SLUG_APP_STORE -> current.copy(
                appStoreEnabled = true,
                appStoreGplayApiEnabled = reader.bool("enable_gplayapi", default = current.appStoreGplayApiEnabled),
            )
            SLUG_GOOGLE_HOME -> current.copy(
                googleHomeEnabled = enabled,
                googleHomeGeminiVoiceEnabled = reader.bool("enable_gemini_voice", default = current.googleHomeGeminiVoiceEnabled),
                googleHomeSourceMode = reader.stringOrNull("source_mode") ?: current.googleHomeSourceMode,
            )
            SLUG_VIDEO_HUB -> current.copy(videoIconEnabled = enabled)
            SLUG_SHORTS_HUB -> current.copy(shortsIconEnabled = enabled)
            SLUG_HERMES_AI -> current.copy(
                hermesIconEnabled = enabled,
                hermesHubUrl = reader.urlOrNull("hub_url") ?: current.hermesHubUrl,
                hermesToken = reader.secretOrNull("api_token") ?: reader.secretOrNull("access_token") ?: current.hermesToken,
            )
            SLUG_VIRTUAL_ANDROID -> current.copy(
                virtualAndroidEnabled = enabled,
                virtualAndroidUrl = reader.urlOrNull("endpoint_url") ?: reader.urlOrNull("server_url") ?: current.virtualAndroidUrl,
                virtualAndroidApiToken = reader.secretOrNull("auth_token") ?: reader.secretOrNull("api_token") ?: current.virtualAndroidApiToken,
            )
            SLUG_TAILSCALE -> current.copy(
                tailscaleApiUrl = reader.urlOrNull("api_url") ?: current.tailscaleApiUrl,
                tailscaleApiKey = reader.secretOrNull("api_key") ?: current.tailscaleApiKey,
            )
            SLUG_PAPERLESS -> current.copy(
                paperlessUrl = reader.urlOrNull("server_url") ?: current.paperlessUrl,
                paperlessToken = reader.secretOrNull("api_token") ?: current.paperlessToken,
            )
            SLUG_SHIELDDNS -> current.copy(
                shieldDnsUrl = reader.urlOrNull("api_url") ?: reader.urlOrNull("server_url") ?: current.shieldDnsUrl,
                shieldDnsToken = reader.secretOrNull("api_token") ?: current.shieldDnsToken,
                shieldDnsDotHost = reader.stringOrNull("dot_hostname") ?: current.shieldDnsDotHost,
            )
            SLUG_AEGISBOT -> current.copy(
                aegisBotUrl = reader.urlOrNull("endpoint_url") ?: reader.urlOrNull("server_url") ?: current.aegisBotUrl,
                aegisBotToken = reader.secretOrNull("api_token") ?: current.aegisBotToken,
            )
            SLUG_DBF_TRANSIT -> current.copy(
                dbfBaseUrl = reader.urlOrNull("api_base_url") ?: reader.urlOrNull("base_url") ?: current.dbfBaseUrl,
                dbfDataSource = reader.stringOrNull("data_source") ?: current.dbfDataSource,
                dbfFavoriteStations = reader.stringOrNull("favorite_stations") ?: current.dbfFavoriteStations,
                dbfWalkTimeMinutes = reader.int("walk_time_minutes", default = current.dbfWalkTimeMinutes, min = 1, max = 45),
                dbfAutoLocationEnabled = reader.bool("auto_location_enabled", default = current.dbfAutoLocationEnabled),
            )
            SLUG_BAHNVORHERSAGE -> current.copy(
                bahnvorhersageBaseUrl = reader.urlOrNull("api_base_url")
                    ?: reader.urlOrNull("base_url")
                    ?: current.bahnvorhersageBaseUrl,
            )
            SLUG_OPENWRT -> current.copy(
                wolMac = reader.stringOrNull("wol_mac") ?: current.wolMac,
            )
            SLUG_MQTT_BRIDGE -> current.copy(
                mqttHost = reader.stringOrNull("broker_host") ?: current.mqttHost,
                mqttPort = reader.int("broker_port", default = current.mqttPort, min = 1, max = 65535),
                mqttPassword = reader.secretOrNull("mqtt_password") ?: current.mqttPassword,
            )
            SLUG_OMNIROUTE -> current.copy(
                omniRouteUrl = reader.urlOrNull("base_url") ?: reader.urlOrNull("endpoint_url") ?: current.omniRouteUrl,
                omniRouteModel = reader.stringOrNull("default_model") ?: reader.stringOrNull("model") ?: current.omniRouteModel,
                omniRouteApiKey = reader.secretOrNull("api_key") ?: current.omniRouteApiKey,
            )
            SLUG_SOUNDSCAPES -> current.copy(launcherSoundscapesEnabled = enabled)
            SLUG_UPDATE_LAUNCHER_OTA -> {
                val explicitChannel = reader.stringOrNull("channel")?.lowercase()
                val legacyPre = if (reader.raw("include_prerelease") != null) reader.bool("include_prerelease") else null
                val resolvedChannel = when {
                    explicitChannel in setOf("stable", "beta", "dev") -> explicitChannel!!
                    legacyPre == true -> "dev"
                    legacyPre == false && current.updateChannel.isBlank() -> "stable"
                    else -> current.updateChannel.ifBlank { "stable" }
                }
                val customRepo = reader.stringOrNull("custom_repo")
                current.copy(
                    updateChannel = resolvedChannel,
                    launcherRepo = customRepo ?: current.launcherRepo,
                )
            }
            else -> current
        }
    }

    fun extractLegacyFields(
        slug: String,
        runtime: FaserfRuntimeConfig,
    ): Pair<Map<String, Any?>, Map<String, String?>> = when (slug) {
        SLUG_MEDIA_HUB -> mapOf(
            "enabled" to runtime.mediaHubNativeEnabled,
            "server_url" to runtime.mediaHubUrl,
            "enable_sponsorblock" to runtime.sponsorBlockEnabled,
        ) to mapOf("api_token" to runtime.mediaHubToken.ifBlank { null })
        SLUG_JELLYFIN -> mapOf(
            "enabled" to runtime.cinemaIconEnabled,
            "default_player" to if (runtime.mediaHubVideoPlayerMode == "jellyfin_client") "external" else "libmpv",
        ) to mapOf("server_tokens" to runtime.jellyfinApiKey.ifBlank { null })
        SLUG_SEERR -> mapOf(
            "enabled" to runtime.seerrUrl.isNotBlank(),
            "server_url" to runtime.seerrUrl,
        ) to mapOf("api_key" to runtime.seerrApiKey.ifBlank { null })
        SLUG_HOME_ASSISTANT -> mapOf(
            "enabled" to runtime.haUrl.isNotBlank(),
            "ha_url" to runtime.haUrl,
            "mqtt_topic_prefix" to runtime.discoveryPrefix.ifBlank { "homeassistant" },
        ) to mapOf(
            "access_token" to runtime.haToken.ifBlank { null },
            "mqtt_password" to runtime.mqttPassword.ifBlank { null },
        )
        SLUG_ANTIGRAVITY -> mapOf(
            "enabled" to runtime.agyPluginEnabled,
            "agy_skin_mascot_enabled" to runtime.agySkinMascotEnabled,
            "show_onboarding_tips" to runtime.agyOnboardingTipsEnabled,
            "global_companion_enabled" to runtime.agyGlobalCompanionEnabled,
            "companion_ai_quips_enabled" to runtime.agyCompanionAiQuipsEnabled,
            "proactive_alerts_enabled" to runtime.agyProactiveAlertsEnabled,
            "local_android_node_enabled" to runtime.agyLocalAndroidNodeEnabled,
            "default_mode" to runtime.agyDefaultMode,
            "relay_fallback" to runtime.agyRelayFallback,
        ) to emptyMap()
        SLUG_STREAMING_HUB -> mapOf("enabled" to runtime.streamingHubEnabled) to emptyMap()
        SLUG_MESSAGING_HUB -> mapOf(
            "enabled" to runtime.messagingHubEnabled,
            "tv_privacy_mode" to runtime.messagingTvPrivacyMode,
        ) to emptyMap()
        SLUG_APP_STORE -> mapOf(
            "enabled" to true,
            "enable_gplayapi" to runtime.appStoreGplayApiEnabled,
        ) to emptyMap()
        SLUG_GOOGLE_HOME -> mapOf(
            "enabled" to runtime.googleHomeEnabled,
            "enable_gemini_voice" to runtime.googleHomeGeminiVoiceEnabled,
            "source_mode" to runtime.googleHomeSourceMode,
        ) to emptyMap()
        SLUG_VIDEO_HUB -> mapOf("enabled" to runtime.videoIconEnabled) to emptyMap()
        SLUG_SHORTS_HUB -> mapOf("enabled" to runtime.shortsIconEnabled) to emptyMap()
        SLUG_HERMES_AI -> mapOf(
            "enabled" to runtime.hermesIconEnabled,
            "hub_url" to runtime.hermesHubUrl,
        ) to mapOf("api_token" to runtime.hermesToken.ifBlank { null })
        SLUG_VIRTUAL_ANDROID -> mapOf(
            "enabled" to runtime.virtualAndroidEnabled,
            "endpoint_url" to runtime.virtualAndroidUrl,
        ) to mapOf("auth_token" to runtime.virtualAndroidApiToken.ifBlank { null })
        SLUG_TAILSCALE -> mapOf("api_url" to runtime.tailscaleApiUrl) to
            mapOf("api_key" to runtime.tailscaleApiKey.ifBlank { null })
        SLUG_PAPERLESS -> mapOf("server_url" to runtime.paperlessUrl) to
            mapOf("api_token" to runtime.paperlessToken.ifBlank { null })
        SLUG_SHIELDDNS -> mapOf(
            "api_url" to runtime.shieldDnsUrl,
            "dot_hostname" to runtime.shieldDnsDotHost,
        ) to mapOf("api_token" to runtime.shieldDnsToken.ifBlank { null })
        SLUG_AEGISBOT -> mapOf("endpoint_url" to runtime.aegisBotUrl) to
            mapOf("api_token" to runtime.aegisBotToken.ifBlank { null })
        SLUG_DBF_TRANSIT -> mapOf(
            "api_base_url" to runtime.dbfBaseUrl,
            "data_source" to runtime.dbfDataSource,
            "favorite_stations" to runtime.dbfFavoriteStations,
            "walk_time_minutes" to runtime.dbfWalkTimeMinutes,
            "auto_location_enabled" to runtime.dbfAutoLocationEnabled,
        ) to emptyMap()
        SLUG_BAHNVORHERSAGE -> mapOf(
            "api_base_url" to runtime.bahnvorhersageBaseUrl,
        ) to emptyMap()
        SLUG_OPENWRT -> mapOf("wol_mac" to runtime.wolMac) to emptyMap()
        SLUG_MQTT_BRIDGE -> mapOf(
            "enabled" to runtime.mqttHost.isNotBlank(),
            "broker_host" to runtime.mqttHost,
            "broker_port" to runtime.mqttPort,
        ) to mapOf("mqtt_password" to runtime.mqttPassword.ifBlank { null })
        SLUG_OMNIROUTE -> mapOf(
            "base_url" to runtime.omniRouteUrl,
            "default_model" to runtime.omniRouteModel,
        ) to mapOf("api_key" to runtime.omniRouteApiKey.ifBlank { null })
        SLUG_SOUNDSCAPES -> mapOf("enabled" to runtime.launcherSoundscapesEnabled) to emptyMap()
        SLUG_UPDATE_LAUNCHER_OTA -> {
            val ch = runtime.updateChannel.lowercase().takeIf { it in setOf("stable", "beta", "dev") } ?: "stable"
            val defaultRepo = "FaserF/Cevlon"
            mapOf(
                "enabled" to true,
                "channel" to ch,
                "include_prerelease" to (ch != "stable"),
                "custom_repo" to runtime.launcherRepo.takeIf { it.isNotBlank() && it != defaultRepo }.orEmpty(),
            ) to emptyMap()
        }
        else -> emptyMap<String, Any?>() to emptyMap()
    }

    fun evaluateHealth(manifest: PluginManifest, runtime: FaserfRuntimeConfig): PluginHealthReport {
        val (status, msg) = when (manifest.slug) {
            SLUG_MEDIA_HUB -> configured(runtime.mediaHubUrl.isNotBlank(), "Connected to Media Hub", "Media Hub URL not configured")
            SLUG_JELLYFIN -> configured(runtime.jellyfinUrl.isNotBlank(), "Cinema server configured", "Add a Jellyfin or Emby server")
            SLUG_SEERR -> configured(runtime.seerrUrl.isNotBlank() || runtime.mediaHubUrl.isNotBlank(), "Requests ready", "Seerr URL not configured")
            SLUG_HOME_ASSISTANT -> configured(runtime.haUrl.isNotBlank(), "Home Assistant URL configured", "Home Assistant URL not configured")
            SLUG_ANTIGRAVITY -> configured(runtime.haUrl.isNotBlank() && runtime.haToken.isNotBlank(), "Connected via Home Assistant", "Requires Home Assistant plugin to be configured")
            SLUG_STREAMING_HUB -> toggle(runtime.streamingHubEnabled, "Streaming Hub active", "Streaming Hub disabled")
            SLUG_MESSAGING_HUB -> toggle(runtime.messagingHubEnabled, "Messaging Hub active", "Messaging Hub disabled")
            SLUG_APP_STORE -> PluginHealthStatus.HEALTHY to "Core OS Store active"
            SLUG_GOOGLE_HOME -> configured(runtime.haUrl.isNotBlank() || runtime.googleHomeEnabled, "Smart Home hub ready", "Configure Home Assistant or Google Home")
            SLUG_HERMES_AI -> configured(runtime.hermesHubUrl.isNotBlank() || runtime.hermesUrl.isNotBlank(), "Hermes Hub configured", "Hermes URL not configured")
            SLUG_TAILSCALE -> configured(runtime.tailscaleApiUrl.isNotBlank(), "Tailscale API configured", "Standalone monitor mode")
            SLUG_PAPERLESS -> configured(runtime.paperlessUrl.isNotBlank(), "Paperless configured", "Paperless URL not configured")
            SLUG_SHIELDDNS -> configured(runtime.shieldDnsUrl.isNotBlank() || runtime.shieldDnsDotHost.isNotBlank(), "ShieldDNS configured", "ShieldDNS not configured")
            SLUG_AEGISBOT -> configured(runtime.aegisBotUrl.isNotBlank(), "AegisBot configured", "AegisBot not configured")
            SLUG_DBF_TRANSIT -> configured(runtime.dbfBaseUrl.isNotBlank(), "Self-hosted DBF server configured", "Configure self-hosted DBF server URL")
            SLUG_BAHNVORHERSAGE -> configured(runtime.bahnvorhersageBaseUrl.isNotBlank(), "Bahn-Vorhersage server configured", "Configure self-hosted Bahn-Vorhersage URL")
            SLUG_OMNIROUTE -> configured(runtime.omniRouteUrl.isNotBlank(), "OmniRoute configured", "OmniRoute URL not configured")
            SLUG_VIRTUAL_ANDROID -> configured(runtime.virtualAndroidUrl.isNotBlank(), "Cloud Phone configured", "Cloud Phone URL not configured")
            SLUG_MQTT_BRIDGE -> configured(runtime.mqttHost.isNotBlank(), "MQTT broker configured", "MQTT broker host not configured")
            SLUG_OMNIDESK_PERIPHERALS -> PluginHealthStatus.HEALTHY to "Windows Desktop plugin"
            SLUG_UPDATE_LAUNCHER_OTA -> {
                val ch = runtime.updateChannel.ifBlank { "stable" }
                val repo = runtime.launcherRepo.ifBlank { "FaserF/Cevlon" }
                PluginHealthStatus.HEALTHY to "Channel: $ch · $repo"
            }
            SLUG_HA_MYDEALZ_DEALS,
            SLUG_HA_FOODSHARING_ALERTS,
            SLUG_HA_MAIL_HUB_NOTIFY,
            SLUG_HA_KADERMANAGER_EVENTS,
            -> configured(runtime.haUrl.isNotBlank(), "Notification source ready", "Requires Home Assistant URL")
            else -> PluginHealthStatus.HEALTHY to "Ready"
        }
        return PluginHealthReport(slug = manifest.slug, status = status, message = msg)
    }

    private fun configured(ok: Boolean, okMsg: String, warnMsg: String): Pair<PluginHealthStatus, String> =
        if (ok) PluginHealthStatus.HEALTHY to okMsg else PluginHealthStatus.DEGRADED to warnMsg

    private fun toggle(enabled: Boolean, onMsg: String, offMsg: String): Pair<PluginHealthStatus, String> =
        if (enabled) PluginHealthStatus.HEALTHY to onMsg else PluginHealthStatus.DISABLED to offMsg
}
