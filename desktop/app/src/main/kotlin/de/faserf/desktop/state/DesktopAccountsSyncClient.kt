// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import org.json.JSONArray
import org.json.JSONObject

data class DesktopProviderAccountStatus(
    val provider: String,
    val connected: Boolean,
    val username: String = "",
    val displayName: String = "",
    val authMode: String = "",
)

data class DesktopAccountsHubSnapshot(
    val ok: Boolean,
    val authenticated: Boolean,
    val userId: String = "",
    val userDisplayName: String = "",
    val connectedCount: Int = 0,
    val totalProviders: Int = 4,
    val spotifyOAuthConfigured: Boolean = false,
    val youtubeOAuthConfigured: Boolean = false,
    val hubPublicUrl: String = "",
    val providers: Map<String, DesktopProviderAccountStatus> = emptyMap(),
    val error: String = "",
)

data class DesktopDeviceFlowStart(
    val ok: Boolean,
    val deviceCode: String = "",
    val userCode: String = "",
    val verificationUrl: String = "",
    val intervalSeconds: Long = 5L,
    val expiresInSeconds: Long = 900L,
    val error: String = "",
)

data class DesktopDeviceFlowPoll(
    val ok: Boolean,
    val status: String = "",
    val displayName: String = "",
    val error: String = "",
)

data class DesktopConnectResult(
    val ok: Boolean,
    val warning: String = "",
    val linkedProviders: List<String> = emptyList(),
    val error: String = "",
)

/**
 * Hub-backed unified Account Sync client for Desktop Compose (replaces DPAPI-only storage for
 * Spotify, YouTube Music, YouTube, and GitHub so accounts sync across all devices).
 */
class DesktopAccountsSyncClient(private val hubApi: DesktopHubApiClient) {
    suspend fun fetchStatus(): DesktopAccountsHubSnapshot = runCatching {
        val json = hubApi.getJson("/api/v1/accounts/hub/status")
        parseHubStatus(json)
    }.getOrElse { err ->
        DesktopAccountsHubSnapshot(ok = false, authenticated = false, error = err.message ?: "Network error")
    }

    suspend fun connectSession(
        provider: String,
        cookie: String = "",
        tokenJson: String = "",
        linkBothYouTube: Boolean = true,
    ): DesktopConnectResult = runCatching {
        val body = JSONObject()
            .put("provider", provider)
            .put("cookie", cookie)
            .put("token_json", tokenJson)
            .put("link_both_youtube", linkBothYouTube)
            .put("device_id", "desktop_compose")
        val json = hubApi.postJson("/api/v1/accounts/sync/provider-session", body)
        if (!json.optBoolean("ok", false)) {
            return@runCatching DesktopConnectResult(ok = false, error = extractError(json, "Verification failed"))
        }
        val arr = json.optJSONArray("linked_providers") ?: JSONArray()
        val linked = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
        DesktopConnectResult(ok = true, warning = json.optString("warning"), linkedProviders = linked)
    }.getOrElse { err ->
        DesktopConnectResult(ok = false, error = err.message ?: "Network error")
    }

    suspend fun disconnect(provider: String): Boolean = runCatching {
        hubApi.deleteJson("/api/v1/accounts/sync/$provider?device_id=desktop_compose")
        true
    }.getOrDefault(false)

    suspend fun startSpotifyOAuth(): Pair<Boolean, String> = runCatching {
        val json = hubApi.postJson("/api/v1/accounts/sync/spotify/oauth/start", JSONObject())
        val url = json.optString("auth_url")
        if (json.optBoolean("ok", false) && url.isNotBlank()) true to url else false to extractError(json, "Spotify OAuth unavailable")
    }.getOrElse { false to (it.message ?: "Spotify OAuth error") }

    suspend fun startGitHubDeviceFlow(): DesktopDeviceFlowStart = startDeviceFlow("/api/v1/accounts/sync/github/device/start", "https://github.com/login/device")

    suspend fun pollGitHubDeviceFlow(deviceCode: String): DesktopDeviceFlowPoll = pollDeviceFlow(
        "/api/v1/accounts/sync/github/device/poll",
        JSONObject().put("device_code", deviceCode).put("device_id", "desktop_compose"),
    )

    suspend fun startYouTubeDeviceFlow(): DesktopDeviceFlowStart = startDeviceFlow("/api/v1/accounts/sync/youtube/device/start", "https://www.google.com/device")

    suspend fun pollYouTubeDeviceFlow(deviceCode: String, linkBothYouTube: Boolean = true): DesktopDeviceFlowPoll = pollDeviceFlow(
        "/api/v1/accounts/sync/youtube/device/poll",
        JSONObject().put("device_code", deviceCode).put("link_both_youtube", linkBothYouTube).put("device_id", "desktop_compose"),
    )

    private suspend fun startDeviceFlow(path: String, fallbackUrl: String): DesktopDeviceFlowStart = runCatching {
        val json = hubApi.postJson(path, JSONObject())
        if (!json.optBoolean("ok", false)) DesktopDeviceFlowStart(ok = false, error = extractError(json, "Device flow unavailable"))
        else parseDeviceStart(json, fallbackUrl)
    }.getOrElse { err -> DesktopDeviceFlowStart(ok = false, error = err.message ?: "Network error") }

    private suspend fun pollDeviceFlow(path: String, body: JSONObject): DesktopDeviceFlowPoll = runCatching {
        val json = hubApi.postJson(path, body)
        DesktopDeviceFlowPoll(
            ok = json.optBoolean("ok", false),
            status = json.optString("status"),
            displayName = json.optString("display_name").ifBlank { json.optString("username") },
            error = extractError(json, ""),
        )
    }.getOrElse { err -> DesktopDeviceFlowPoll(ok = false, status = "error", error = err.message ?: "Network error") }

    companion object {
        val PROVIDER_ORDER = listOf("spotify", "youtube_music", "youtube", "github")

        fun parseHubStatus(json: JSONObject): DesktopAccountsHubSnapshot {
            val userObj = json.optJSONObject("user")
            val oauthObj = json.optJSONObject("oauth_configured")
            val provObj = json.optJSONObject("providers") ?: JSONObject()
            val map = linkedMapOf<String, DesktopProviderAccountStatus>()
            for (p in PROVIDER_ORDER) {
                val entry = provObj.optJSONObject(p)
                map[p] = DesktopProviderAccountStatus(
                    provider = p,
                    connected = entry?.optBoolean("connected", false) ?: false,
                    username = entry?.optString("username").orEmpty(),
                    displayName = entry?.optString("display_name").orEmpty(),
                    authMode = entry?.optString("auth_mode").orEmpty(),
                )
            }
            return DesktopAccountsHubSnapshot(
                ok = json.optBoolean("ok", true),
                authenticated = json.optBoolean("authenticated", false),
                userId = userObj?.optString("user_id").orEmpty(),
                userDisplayName = userObj?.optString("display_name").orEmpty(),
                connectedCount = json.optInt("connected_count", map.values.count { it.connected }),
                totalProviders = json.optInt("total_providers", PROVIDER_ORDER.size),
                spotifyOAuthConfigured = oauthObj?.optBoolean("spotify", false) ?: false,
                youtubeOAuthConfigured = oauthObj?.optBoolean("youtube", false) ?: false,
                hubPublicUrl = json.optString("hub_public_url"),
                providers = map,
            )
        }

        fun parseDeviceStart(json: JSONObject, fallbackUrl: String): DesktopDeviceFlowStart = DesktopDeviceFlowStart(
            ok = true,
            deviceCode = json.optString("device_code"),
            userCode = json.optString("user_code"),
            verificationUrl = json.optString("verification_uri").ifBlank { json.optString("verification_url").ifBlank { fallbackUrl } },
            intervalSeconds = json.optLong("interval", 5L).coerceAtLeast(5L),
            expiresInSeconds = json.optLong("expires_in", 900L),
        )

        private fun extractError(json: JSONObject, fallback: String): String {
            val detail = json.opt("detail")
            if (detail is String && detail.isNotBlank()) return detail
            if (detail is JSONObject) {
                val msg = detail.optString("message")
                if (msg.isNotBlank()) return msg
            }
            return json.optString("error").ifBlank { fallback }
        }
    }
}
