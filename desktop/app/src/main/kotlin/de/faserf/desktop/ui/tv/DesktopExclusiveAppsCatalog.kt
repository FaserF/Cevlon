// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import de.faserf.desktop.linux.LinuxAppCatalog
import de.faserf.desktop.linux.LinuxPlatform
import org.json.JSONArray
import org.json.JSONObject

data class ExclusiveLinuxApp(
    val id: String,
    val title: String,
    val category: String,
    val description: String,
    val launchKind: String,
    val target: String,
    val badge: String = "Linux",
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("title", title)
        .put("category", category)
        .put("description", description)
        .put("launch_kind", launchKind)
        .put("target", target)
        .put("badge", badge)
}

/**
 * Curated Linux/HA-exclusive app catalog published to paired Android TV Launchers
 * via Account Login (`/api/v1/mesh/exclusive-apps`) and LAN Companion (`/api/v1/exclusive-apps`).
 * SwitchCraft is strictly excluded on Linux/macOS.
 */
object DesktopExclusiveAppsCatalog {
    fun buildCurated(enabledOverrides: Map<String, Boolean> = emptyMap()): List<ExclusiveLinuxApp> {
        val base = mutableListOf(
            ExclusiveLinuxApp("linux-chromium-drm", "Chromium Desktop", "Web & DRM", "Full Wayland kiosk browser with extensions & Widevine", "browser", "https://duckduckgo.com"),
            ExclusiveLinuxApp("linux-mpv-vaapi", "MPV VA-API Player", "Media", "Hardware-decoded 4K60 media & IPTV playback", "route", "cinema"),
            ExclusiveLinuxApp("linux-ha-admin", "Home Assistant Admin", "Smart Home", "Full desktop Home Assistant & YAML/Logs view", "browser", "http://homeassistant.local:8123"),
            ExclusiveLinuxApp("linux-hermes-desk", "Hermes Workbench", "AI", "Full Hermes Hub & agent chat workspace", "route", "hermes"),
        )
        if (LinuxPlatform.isLinux()) {
            val installed = runCatching { LinuxAppCatalog().listInstalledApps() }.getOrDefault(emptyList())
            installed
                .filterNot { app -> app.name.contains("switchcraft", ignoreCase = true) }
                .filter { app -> app.source.name.equals("FLATPAK", ignoreCase = true) || app.name.contains("komodo", true) || app.name.contains("moonlight", true) }
                .take(12)
                .forEach { app ->
                    base += ExclusiveLinuxApp(
                        id = "linux-app-${app.id.lowercase().replace(Regex("[^a-z0-9]+"), "-")}",
                        title = app.name,
                        category = if (app.source.name.equals("FLATPAK", true)) "Flatpak" else "Linux App",
                        description = "Run on Linux & stream to Android TV",
                        launchKind = app.source.name.lowercase(),
                        target = app.execCommand,
                    )
                }
        }
        return base.filter { enabledOverrides[it.id] ?: true }
    }

    fun toJsonPayload(
        deviceId: String,
        deviceName: String,
        hdmiInput: String = "hdmi2",
        enabledOverrides: Map<String, Boolean> = emptyMap(),
    ): JSONObject {
        val apps = buildCurated(enabledOverrides)
        return JSONObject()
            .put("ok", true)
            .put("device_id", deviceId)
            .put("device_name", deviceName)
            .put("platform", if (LinuxPlatform.isLinux()) "linux" else "windows")
            .put("hdmi_input", hdmiInput)
            .put("apps", JSONArray().apply { apps.forEach { put(it.toJson()) } })
    }
}
