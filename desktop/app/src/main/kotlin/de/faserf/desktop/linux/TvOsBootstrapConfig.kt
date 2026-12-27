// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.linux

import de.faserf.desktop.DesktopLog
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path

/**
 * One-time bootstrap configuration loaded from `--bootstrap=<path>` or `/etc/cevlon/bootstrap.json`.
 * Mirrors the server's `server-config.yaml` bootstrap so automated deployments (such as Dell Worker)
 * can pre-configure Hub URL, Home Assistant, MQTT, and preset cleanly outside git.
 */
data class TvOsBootstrapConfig(
    val hubUrl: String = "",
    val hubToken: String = "",
    val haUrl: String = "",
    val haToken: String = "",
    val mqttHost: String = "",
    val mqttPort: Int = 1883,
    val mqttUsername: String = "",
    val mqttPassword: String = "",
    val mqttUseTls: Boolean = false,
    val preset: String = "default",
    val receiverName: String = "",
    val language: String = "",
    val skipOobe: Boolean = false,
    val allowLanCompanion: Boolean = true,
    val enableCec: Boolean = true,
    val idleSleepMinutes: Int = 5,
    val logLevel: String = "info",
) {
    val isProvisioned: Boolean
        get() = hubUrl.isNotBlank() || haUrl.isNotBlank() || mqttHost.isNotBlank()

    companion object {
        val DEFAULT_PATH: Path = Path.of("/etc/cevlon/bootstrap.json")

        fun load(explicitPath: Path? = null): TvOsBootstrapConfig? {
            val candidate = explicitPath?.takeIf { Files.isRegularFile(it) }
                ?: DEFAULT_PATH.takeIf { Files.isRegularFile(it) }
                ?: return null
            return runCatching {
                val obj = JSONObject(Files.readString(candidate, Charsets.UTF_8))
                TvOsBootstrapConfig(
                    hubUrl = obj.optString("hub_url", obj.optString("hubUrl", "")).trim(),
                    hubToken = obj.optString("hub_token", obj.optString("hubToken", "")).trim(),
                    haUrl = obj.optString("ha_url", obj.optString("haUrl", "")).trim(),
                    haToken = obj.optString("ha_token", obj.optString("haToken", "")).trim(),
                    mqttHost = obj.optString("mqtt_host", obj.optString("mqttHost", "")).trim(),
                    mqttPort = obj.optInt("mqtt_port", obj.optInt("mqttPort", 1883)).coerceIn(1, 65535),
                    mqttUsername = obj.optString("mqtt_username", obj.optString("mqttUsername", "")).trim(),
                    mqttPassword = obj.optString("mqtt_password", obj.optString("mqttPassword", "")).trim(),
                    mqttUseTls = obj.optBoolean("mqtt_use_tls", obj.optBoolean("mqttUseTls", false)),
                    preset = obj.optString("preset", "default").ifBlank { "default" },
                    receiverName = obj.optString("receiver_name", obj.optString("receiverName", "")).trim(),
                    language = obj.optString("language", "").trim(),
                    skipOobe = obj.optBoolean("skip_oobe", obj.optBoolean("skipOobe", false)),
                    allowLanCompanion = obj.optBoolean("allow_lan_companion", obj.optBoolean("allowLanCompanion", true)),
                    enableCec = obj.optBoolean("enable_cec", obj.optBoolean("enableCec", true)),
                    idleSleepMinutes = obj.optInt("idle_sleep_minutes", obj.optInt("idleSleepMinutes", 5)).coerceIn(0, 120),
                    logLevel = obj.optString("log_level", obj.optString("logLevel", "info")).ifBlank { "info" },
                )
            }.onFailure { err ->
                DesktopLog.w("TvOsBootstrap", err) { "Failed to parse bootstrap file at $candidate" }
            }.getOrNull()
        }
    }
}
