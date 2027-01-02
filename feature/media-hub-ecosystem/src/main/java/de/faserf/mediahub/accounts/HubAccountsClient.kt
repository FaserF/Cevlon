// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class HubProviderStatus(
    val provider: String,
    val connected: Boolean,
    val username: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val authMode: String = "",
)

data class HubAccountsSnapshot(
    val ok: Boolean,
    val authenticated: Boolean,
    val userId: String = "",
    val userDisplayName: String = "",
    val connectedCount: Int = 0,
    val totalProviders: Int = 4,
    val spotifyOAuthConfigured: Boolean = false,
    val youtubeOAuthConfigured: Boolean = false,
    val hubPublicUrl: String = "",
    val providers: Map<String, HubProviderStatus> = emptyMap(),
    val error: String = "",
)

data class DeviceFlowStart(
    val ok: Boolean,
    val deviceCode: String = "",
    val userCode: String = "",
    val verificationUrl: String = "",
    val intervalSeconds: Long = 5L,
    val expiresInSeconds: Long = 900L,
    val error: String = "",
)

data class DeviceFlowPollResult(
    val ok: Boolean,
    val status: String = "",
    val displayName: String = "",
    val error: String = "",
)

data class ProviderConnectResult(
    val ok: Boolean,
    val verified: Boolean = false,
    val warning: String = "",
    val linkedProviders: List<String> = emptyList(),
    val displayName: String = "",
    val error: String = "",
)

/**
 * Pure OkHttp client for the unified Launcher-user Account Hub (`/api/v1/accounts/hub`).
 */
class HubAccountsClient(
    private val configStore: EcosystemConfigStore,
    internal val http: OkHttpClient = defaultClient(),
) {
    internal fun baseUrl(): String {
        val cfg = configStore.current
        return cfg.mediaHubUrl.trimEnd('/').ifBlank { cfg.mediaHubPublicUrl.trimEnd('/') }
    }

    internal fun authToken(): String {
        val cfg = configStore.current
        return cfg.mediaHubToken.ifBlank { cfg.haToken }
    }

    internal fun Request.Builder.withAuth(): Request.Builder {
        val tok = authToken()
        if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
        return this
    }

    suspend fun fetchStatus(): HubAccountsSnapshot = withContext(Dispatchers.IO) {
        val base = baseUrl()
        if (base.isBlank()) return@withContext HubAccountsSnapshot(ok = false, authenticated = false, error = "Hub URL not configured")
        runCatching {
            val req = Request.Builder().url("$base/api/v1/accounts/hub/status").get().withAuth().build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    return@runCatching HubAccountsSnapshot(ok = false, authenticated = false, error = "HTTP ${resp.code}")
                }
                parseStatusSnapshot(raw)
            }
        }.getOrElse { err ->
            HubAccountsSnapshot(ok = false, authenticated = false, error = err.message ?: "Network error")
        }
    }

    suspend fun connectSession(
        provider: String,
        cookie: String = "",
        tokenJson: String = "",
        accessToken: String = "",
        linkBothYouTube: Boolean = true,
        deviceId: String = "android",
    ): ProviderConnectResult = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("provider", provider)
            .put("cookie", cookie)
            .put("token_json", tokenJson)
            .put("access_token", accessToken)
            .put("link_both_youtube", linkBothYouTube)
            .put("device_id", deviceId)
        postJson("/api/v1/accounts/sync/provider-session", body) { json ->
            val arr = json.optJSONArray("linked_providers") ?: JSONArray()
            val linked = (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
            ProviderConnectResult(
                ok = json.optBoolean("ok", true),
                verified = json.optBoolean("verified", false),
                warning = json.optString("warning"),
                linkedProviders = linked,
                displayName = json.optString("display_name"),
            )
        }
    }

    suspend fun disconnect(provider: String, deviceId: String = "android"): Boolean = withContext(Dispatchers.IO) {
        val base = baseUrl()
        if (base.isBlank()) return@withContext false
        runCatching {
            val req = Request.Builder()
                .url("$base/api/v1/accounts/sync/${android.net.Uri.encode(provider)}?device_id=${android.net.Uri.encode(deviceId)}")
                .delete()
                .withAuth()
                .build()
            http.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    suspend fun startGitHubDeviceFlow(): DeviceFlowStart = withContext(Dispatchers.IO) {
        startDeviceFlow("/api/v1/accounts/sync/github/device/start", "https://github.com/login/device")
    }

    suspend fun pollGitHubDeviceFlow(deviceCode: String, deviceId: String = "android"): DeviceFlowPollResult = withContext(Dispatchers.IO) {
        val body = JSONObject().put("device_code", deviceCode).put("device_id", deviceId)
        pollDeviceFlow("/api/v1/accounts/sync/github/device/poll", body)
    }

    suspend fun startYouTubeDeviceFlow(): DeviceFlowStart = withContext(Dispatchers.IO) {
        startDeviceFlow("/api/v1/accounts/sync/youtube/device/start", "https://www.google.com/device")
    }

    suspend fun pollYouTubeDeviceFlow(
        deviceCode: String,
        linkBothYouTube: Boolean = true,
        deviceId: String = "android",
    ): DeviceFlowPollResult = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("device_code", deviceCode)
            .put("link_both_youtube", linkBothYouTube)
            .put("device_id", deviceId)
        pollDeviceFlow("/api/v1/accounts/sync/youtube/device/poll", body)
    }

    private fun startDeviceFlow(path: String, fallbackUrl: String): DeviceFlowStart {
        val base = baseUrl()
        if (base.isBlank()) return DeviceFlowStart(ok = false, error = "Hub URL not configured")
        return runCatching {
            val req = Request.Builder()
                .url("$base$path")
                .post("{}".toRequestBody(JSON_TYPE))
                .withAuth()
                .build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful || !json.optBoolean("ok", false)) {
                    return@runCatching DeviceFlowStart(ok = false, error = extractError(json, "HTTP ${resp.code}"))
                }
                parseDeviceStart(json, fallbackUrl)
            }
        }.getOrElse { err -> DeviceFlowStart(ok = false, error = err.message ?: "Network error") }
    }

    private fun pollDeviceFlow(path: String, body: JSONObject): DeviceFlowPollResult {
        val base = baseUrl()
        if (base.isBlank()) return DeviceFlowPollResult(ok = false, status = "error", error = "Hub URL not configured")
        return runCatching {
            val req = Request.Builder()
                .url("$base$path")
                .post(body.toString().toRequestBody(JSON_TYPE))
                .withAuth()
                .build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful) {
                    return@runCatching DeviceFlowPollResult(ok = false, status = "error", error = extractError(json, "HTTP ${resp.code}"))
                }
                DeviceFlowPollResult(
                    ok = json.optBoolean("ok", false),
                    status = json.optString("status"),
                    displayName = json.optString("display_name").ifBlank { json.optString("username") },
                    error = json.optString("error"),
                )
            }
        }.getOrElse { err -> DeviceFlowPollResult(ok = false, status = "error", error = err.message ?: "Network error") }
    }

    private fun postJson(
        path: String,
        body: JSONObject,
        onOk: (JSONObject) -> ProviderConnectResult,
    ): ProviderConnectResult {
        val base = baseUrl()
        if (base.isBlank()) return ProviderConnectResult(ok = false, error = "Hub URL not configured")
        return runCatching {
            val req = Request.Builder()
                .url("$base$path")
                .post(body.toString().toRequestBody(JSON_TYPE))
                .withAuth()
                .build()
            http.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                val json = runCatching { JSONObject(raw) }.getOrDefault(JSONObject())
                if (!resp.isSuccessful) {
                    return@runCatching ProviderConnectResult(ok = false, error = extractError(json, "HTTP ${resp.code}"))
                }
                onOk(json)
            }
        }.getOrElse { err -> ProviderConnectResult(ok = false, error = err.message ?: "Network error") }
    }

    companion object {
        private val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
        val PROVIDER_ORDER = listOf("spotify", "youtube_music", "youtube", "github")

        val SPOTIFY_COOKIE_DOMAINS = listOf(
            "https://open.spotify.com",
            "https://accounts.spotify.com",
            "https://www.spotify.com",
            "https://spotify.com",
        )
        val YOUTUBE_COOKIE_DOMAINS = listOf(
            "https://music.youtube.com",
            "https://m.youtube.com",
            "https://www.youtube.com",
            "https://youtube.com",
        )
        private val YOUTUBE_AUTH_COOKIE_NAMES = setOf(
            "SAPISID",
            "__Secure-3PAPISID",
            "__Secure-1PAPISID",
            "__Secure-3PSID",
            "__Secure-1PSID",
            "LOGIN_INFO",
        )

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .build()

        fun extractSpotifySpDc(cookieString: String): String {
            val clean = cookieString.trim()
            if (clean.isEmpty()) return ""
            if (!clean.contains('=')) return clean
            return clean.split(';')
                .map { it.trim() }
                .firstOrNull { it.startsWith("sp_dc=") }
                ?.substringAfter("sp_dc=")
                ?.trim()
                .orEmpty()
        }

        fun hasYouTubeAuthCookies(cookieString: String): Boolean {
            return cookieString.split(';').any { pair ->
                val eq = pair.indexOf('=')
                if (eq <= 0) return@any false
                val name = pair.substring(0, eq).trim()
                val value = pair.substring(eq + 1).trim()
                name in YOUTUBE_AUTH_COOKIE_NAMES && value.isNotEmpty()
            }
        }

        /** Merge semicolon-separated cookie headers across domains, deduplicating by cookie name. */
        fun mergeCookies(vararg headers: String): String {
            val map = linkedMapOf<String, String>()
            headers.forEach { raw ->
                raw.split(';').forEach { pair ->
                    val eq = pair.indexOf('=')
                    if (eq <= 0) return@forEach
                    val name = pair.substring(0, eq).trim()
                    val value = pair.substring(eq + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) {
                        map[name] = value
                    }
                }
            }
            return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
        }

        /** Validate and extract the credential payload for [provider] from one or more domain cookie strings. */
        fun extractValidCredential(provider: String, domainCookies: List<String>): String? {
            val merged = mergeCookies(*domainCookies.toTypedArray())
            return if (provider == "spotify") {
                extractSpotifySpDc(merged).takeIf { it.length >= 16 }
            } else {
                merged.takeIf { hasYouTubeAuthCookies(it) }
            }
        }

        /** Merge remote Hub status with local on-device [MusicCredentialVault] presence. */
        fun resolveConnectionLabel(
            hubConnected: Boolean,
            hubDisplay: String,
            localConnected: Boolean,
            german: Boolean,
        ): Pair<Boolean, String> = when {
            hubConnected -> true to hubDisplay.ifBlank { if (german) "Synchronisiert" else "Synced" }
            localConnected -> true to (if (german) "Auf diesem Gerät" else "On-device")
            else -> false to (if (german) "Nicht verknüpft" else "Not linked")
        }

        fun buildTvHandoffUrl(hubPublicUrl: String, provider: String): String {
            val base = hubPublicUrl.trimEnd('/')
            return if (base.isBlank()) "" else "$base/#media?tab=accounts&connect=$provider"
        }

        fun parseStatusSnapshot(rawJson: String): HubAccountsSnapshot {
            val json = JSONObject(rawJson)
            val userObj = json.optJSONObject("user")
            val oauthObj = json.optJSONObject("oauth_configured")
            val provObj = json.optJSONObject("providers") ?: JSONObject()
            val map = linkedMapOf<String, HubProviderStatus>()
            for (p in PROVIDER_ORDER) {
                val entry = provObj.optJSONObject(p)
                map[p] = HubProviderStatus(
                    provider = p,
                    connected = entry?.optBoolean("connected", false) ?: false,
                    username = entry?.optString("username").orEmpty(),
                    displayName = entry?.optString("display_name").orEmpty(),
                    avatarUrl = entry?.optString("avatar_url").orEmpty(),
                    authMode = entry?.optString("auth_mode").orEmpty(),
                )
            }
            return HubAccountsSnapshot(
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

        fun parseDeviceStart(json: JSONObject, fallbackUrl: String): DeviceFlowStart = DeviceFlowStart(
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
