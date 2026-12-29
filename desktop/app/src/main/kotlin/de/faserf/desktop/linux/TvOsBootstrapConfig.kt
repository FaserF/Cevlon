// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.linux

import de.faserf.desktop.DesktopCache
import de.faserf.desktop.DesktopLog
import de.faserf.desktop.DesktopProjectIdentity
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path

/**
 * One-time bootstrap configuration loaded from `--bootstrap=<path>`, `/etc/cevlon/bootstrap.json`
 * (Linux), `C:\ProgramData\FaserF\<ExeName>\bootstrap.json` (Windows), or `<dataDir>/bootstrap.json`.
 * Mirrors the server's `server-config.yaml` bootstrap so automated deployments can pre-configure
 * Hub URL, Media Hub, Home Assistant, MQTT, Jellyfin, Seerr, and preset cleanly outside git.
 */
data class TvOsBootstrapConfig(
    val hubUrl: String = "",
    val hubToken: String = "",
    val mediaHubUrl: String = "",
    val haUrl: String = "",
    val haToken: String = "",
    val mqttHost: String = "",
    val mqttPort: Int = 1883,
    val mqttUsername: String = "",
    val mqttPassword: String = "",
    val mqttUseTls: Boolean = false,
    val mqttTopicPrefix: String = "",
    val jellyfinUrl: String = "",
    val jellyfinApiKey: String = "",
    val jellyfinUserId: String = "",
    val jellyfinServerName: String = "",
    val seerrUrl: String = "",
    val seerrApiKey: String = "",
    val tvCompanionHost: String = "",
    val tvCompanionPort: Int = 8765,
    val omnideskEnabled: Boolean? = null,
    val preset: String = "default",
    val receiverName: String = "",
    val language: String = "",
    val skipOobe: Boolean = false,
    val allowLanCompanion: Boolean = true,
    val enableCec: Boolean = true,
    val idleSleepMinutes: Int = 5,
    val logLevel: String = "info",
    val castOnlyMode: Boolean = false,
    val spotifyConnectEnabled: Boolean = true,
    val youtubeLoungeEnabled: Boolean = true,
    val dlnaDmrEnabled: Boolean = true,
    val airplayEnabled: Boolean = false,
    val screenMirrorEnabled: Boolean = true,
) {
    val isProvisioned: Boolean
        get() = hubUrl.isNotBlank() || mediaHubUrl.isNotBlank() || haUrl.isNotBlank() ||
            mqttHost.isNotBlank() || jellyfinUrl.isNotBlank()

    companion object {
        val DEFAULT_PATH: Path = Path.of("/etc/${DesktopProjectIdentity.slug}/bootstrap.json")

        fun windowsDefaultPath(env: (String) -> String? = System::getenv): Path {
            val base = env("ProgramData")?.takeIf { it.isNotBlank() } ?: """C:\ProgramData"""
            return Path.of(base, DesktopCache.VENDOR_FOLDER, DesktopProjectIdentity.exeName, "bootstrap.json")
        }

        fun load(
            explicitPath: Path? = null,
            osName: String = System.getProperty("os.name").orEmpty(),
            env: (String) -> String? = System::getenv,
        ): TvOsBootstrapConfig? {
            val candidates = buildList {
                explicitPath?.let(this::add)
                if (osName.startsWith("Windows", ignoreCase = true)) {
                    add(windowsDefaultPath(env))
                } else {
                    add(DEFAULT_PATH)
                }
                add(DesktopCache.dataDirectory(osName = osName, env = env).resolve("bootstrap.json"))
            }
            val candidate = candidates.firstOrNull { Files.isRegularFile(it) } ?: return null
            return parseFile(candidate)
        }

        internal fun parseFile(candidate: Path): TvOsBootstrapConfig? = runCatching {
            val obj = JSONObject(Files.readString(candidate, Charsets.UTF_8))
            fun str(snake: String, camel: String = snake): String =
                obj.optString(snake, obj.optString(camel, "")).trim()
            fun bool(snake: String, camel: String, default: Boolean): Boolean =
                if (obj.has(snake)) obj.optBoolean(snake, default) else obj.optBoolean(camel, default)
            fun optBool(snake: String, camel: String): Boolean? = when {
                obj.has(snake) -> obj.optBoolean(snake)
                obj.has(camel) -> obj.optBoolean(camel)
                else -> null
            }
            TvOsBootstrapConfig(
                hubUrl = str("hub_url", "hubUrl"),
                hubToken = str("hub_token", "hubToken"),
                mediaHubUrl = str("media_hub_url", "mediaHubUrl"),
                haUrl = str("ha_url", "haUrl"),
                haToken = str("ha_token", "haToken"),
                mqttHost = str("mqtt_host", "mqttHost"),
                mqttPort = obj.optInt("mqtt_port", obj.optInt("mqttPort", 1883)).coerceIn(1, 65535),
                mqttUsername = str("mqtt_username", "mqttUsername"),
                mqttPassword = str("mqtt_password", "mqttPassword"),
                mqttUseTls = bool("mqtt_use_tls", "mqttUseTls", false),
                mqttTopicPrefix = str("mqtt_topic_prefix", "mqttTopicPrefix"),
                jellyfinUrl = str("jellyfin_url", "jellyfinUrl"),
                jellyfinApiKey = str("jellyfin_api_key", "jellyfinApiKey"),
                jellyfinUserId = str("jellyfin_user_id", "jellyfinUserId"),
                jellyfinServerName = str("jellyfin_server_name", "jellyfinServerName"),
                seerrUrl = str("seerr_url", "seerrUrl"),
                seerrApiKey = str("seerr_api_key", "seerrApiKey"),
                tvCompanionHost = str("tv_companion_host", "tvCompanionHost"),
                tvCompanionPort = obj.optInt("tv_companion_port", obj.optInt("tvCompanionPort", 8765)).coerceIn(1, 65535),
                omnideskEnabled = optBool("omnidesk_enabled", "omnideskEnabled"),
                preset = obj.optString("preset", "default").ifBlank { "default" },
                receiverName = str("receiver_name", "receiverName"),
                language = str("language"),
                skipOobe = bool("skip_oobe", "skipOobe", false),
                allowLanCompanion = bool("allow_lan_companion", "allowLanCompanion", true),
                enableCec = bool("enable_cec", "enableCec", true),
                idleSleepMinutes = obj.optInt("idle_sleep_minutes", obj.optInt("idleSleepMinutes", 5)).coerceIn(0, 120),
                logLevel = obj.optString("log_level", obj.optString("logLevel", "info")).ifBlank { "info" },
                castOnlyMode = bool("cast_only_mode", "castOnlyMode", false),
                spotifyConnectEnabled = bool("enable_spotify_connect", "spotifyConnectEnabled", true),
                youtubeLoungeEnabled = bool("enable_youtube_lounge", "youtubeLoungeEnabled", true),
                dlnaDmrEnabled = bool("enable_dlna_dmr", "dlnaDmrEnabled", true),
                airplayEnabled = bool("enable_airplay", "airplayEnabled", false),
                screenMirrorEnabled = bool("enable_screen_mirror", "screenMirrorEnabled", true),
            )
        }.onFailure { err ->
            DesktopLog.w("TvOsBootstrap", err) { "Failed to parse bootstrap file at $candidate" }
        }.getOrNull()
    }
}
