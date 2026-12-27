// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

data class LinuxExclusiveAppShortcut(
    val deviceId: String,
    val deviceName: String,
    val companionBaseUrl: String,
    val hdmiInput: String,
    val appId: String,
    val title: String,
    val category: String,
    val badge: String = "Linux",
)

data class LinuxLaunchResult(
    val ok: Boolean,
    val mode: String,
    val streamUrl: String,
    val hdmiInput: String,
    val error: String? = null,
)

/**
 * Discovers paired Linux / HA Cevlon launchers via Account Login (`/api/v1/mesh/exclusive-apps`)
 * or direct LAN Companion (`:8765/api/v1/exclusive-apps`) and launches exclusive Linux apps
 * either streamed live inside Android TV or natively on HDMI.
 */
class LinuxCompanionAppsProvider(
    private val http: OkHttpClient = OkHttpClient(),
) {
    suspend fun fetchFromHub(hubBaseUrl: String, bearerToken: String): List<LinuxExclusiveAppShortcut> =
        withContext(Dispatchers.IO) {
            if (hubBaseUrl.isBlank()) return@withContext emptyList()
            val req = Request.Builder()
                .url("${hubBaseUrl.trimEnd('/')}/api/v1/mesh/exclusive-apps")
                .apply { if (bearerToken.isNotBlank()) header("Authorization", "Bearer $bearerToken") }
                .get()
                .build()
            runCatching {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext emptyList()
                    parseHubPayload(resp.body?.string().orEmpty())
                }
            }.getOrDefault(emptyList())
        }

    suspend fun launchExclusiveApp(
        shortcut: LinuxExclusiveAppShortcut,
        bearerToken: String = "",
        mode: String = "stream",
    ): LinuxLaunchResult = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("app_id", shortcut.appId)
            .put("mode", mode)
            .toString()
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("${shortcut.companionBaseUrl.trimEnd('/')}/api/v1/exclusive-apps/launch")
            .apply { if (bearerToken.isNotBlank()) header("Authorization", "Bearer $bearerToken") }
            .post(body)
            .build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                val json = JSONObject(resp.body?.string().orEmpty().ifBlank { "{}" })
                LinuxLaunchResult(
                    ok = resp.isSuccessful && json.optBoolean("ok", false),
                    mode = json.optString("mode", mode),
                    streamUrl = json.optString("stream_url", "${shortcut.companionBaseUrl.trimEnd('/')}/api/v1/exclusive-apps/stream"),
                    hdmiInput = json.optString("hdmi_input", shortcut.hdmiInput),
                    error = if (resp.isSuccessful) null else json.optString("error", "HTTP ${resp.code}"),
                )
            }
        }.getOrElse { err ->
            LinuxLaunchResult(ok = false, mode = mode, streamUrl = "", hdmiInput = shortcut.hdmiInput, error = err.message)
        }
    }

    companion object {
        fun parseHubPayload(rawJson: String): List<LinuxExclusiveAppShortcut> = runCatching {
            val root = JSONObject(rawJson)
            val devices = root.optJSONArray("devices") ?: return@runCatching emptyList()
            buildList {
                for (i in 0 until devices.length()) {
                    val d = devices.optJSONObject(i) ?: continue
                    val devId = d.optString("device_id")
                    val devName = d.optString("device_name", devId)
                    val host = d.optString("host").ifBlank { continue }
                    val port = d.optInt("port", 8765)
                    val hdmi = d.optString("hdmi_input", "hdmi2")
                    val apps = d.optJSONArray("apps") ?: continue
                    for (j in 0 until apps.length()) {
                        val a = apps.optJSONObject(j) ?: continue
                        val appId = a.optString("id").ifBlank { continue }
                        if (appId.contains("switchcraft", ignoreCase = true)) continue
                        add(
                            LinuxExclusiveAppShortcut(
                                deviceId = devId,
                                deviceName = devName,
                                companionBaseUrl = "http://$host:$port",
                                hdmiInput = hdmi,
                                appId = appId,
                                title = a.optString("title", appId),
                                category = a.optString("category", "Linux"),
                                badge = a.optString("badge", "Linux"),
                            ),
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }
}
