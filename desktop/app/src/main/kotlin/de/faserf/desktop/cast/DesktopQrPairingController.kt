// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.cast

import de.faserf.desktop.DesktopLog
import de.faserf.tvshell.SetupCompletionChannel
import de.faserf.tvshell.TvModeSelectionPolicy
import de.faserf.tvshell.TvOperatingMode
import de.faserf.tvui.TvAccountSyncChip
import de.faserf.tvui.TvZeroTouchSetupState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface

/** Result delivered once a phone completes QR Setup & AccountSync approval. */
data class QrProvisionResult(
    val operatingMode: TvOperatingMode,
    val hubUrl: String = "",
    val hubToken: String = "",
    val haUrl: String = "",
    val haToken: String = "",
    val jellyfinUrl: String = "",
    val jellyfinApiKey: String = "",
    val deviceName: String = "",
    val displayName: String = "",
    val syncedProviders: List<String> = emptyList(),
)

/**
 * Orchestrates zero-touch Setup Screen 1 QR pairing on Linux TV OS, HA Add-on, and Desktop:
 * 1. If a Hub URL is known, uses `/api/v1/auth/tv/pair/{start,poll}` + pulls `/api/v1/accounts/sync`.
 * 2. Otherwise falls back seamlessly to the local Companion `:8765/pair` provisioning URL.
 */
class DesktopQrPairingController(
    private val http: OkHttpClient = OkHttpClient(),
    private val hubUrlProvider: () -> String,
    private val companionPortProvider: () -> Int,
    private val deviceNameProvider: () -> String,
    private val onProvisioned: (QrProvisionResult) -> Unit,
) {
    private val _state = MutableStateFlow(TvZeroTouchSetupState())
    val state: StateFlow<TvZeroTouchSetupState> = _state.asStateFlow()

    @Volatile private var hadLocalRemoteInteraction: Boolean = false
    private var pollJob: Job? = null

    fun recordLocalRemoteInteraction() {
        hadLocalRemoteInteraction = true
        _state.value = _state.value.copy(hadLocalRemoteInteraction = true, selectedModeWire = TvOperatingMode.FULL_TV.wire)
    }

    fun startSession(scope: CoroutineScope, localPin: String = "") {
        pollJob?.cancel()
        val hubUrl = hubUrlProvider().trimEnd('/')
        val devName = deviceNameProvider().ifBlank { "Cevlon TV" }
        if (hubUrl.isBlank()) {
            val lanIp = resolveLanIp()
            val port = companionPortProvider()
            val code = localPin.ifBlank { "LOCAL" }
            val url = "http://$lanIp:$port/pair?code=$code"
            _state.value = TvZeroTouchSetupState(
                deviceName = devName,
                qrUrl = url,
                pairingCode = code,
                lanHintUrl = "http://$lanIp:$port/pair",
                statusText = "Scan with phone (local LAN setup)",
                hadLocalRemoteInteraction = hadLocalRemoteInteraction,
                selectedModeWire = defaultModeWire(),
            )
            return
        }
        pollJob = scope.launch(Dispatchers.IO) {
            val started = startHubPairing(hubUrl, devName)
            if (started == null) {
                val lanIp = resolveLanIp()
                val port = companionPortProvider()
                val code = localPin.ifBlank { "LOCAL" }
                val fallbackUrl = "http://$lanIp:$port/pair?code=$code"
                _state.value = TvZeroTouchSetupState(
                    deviceName = devName,
                    qrUrl = fallbackUrl,
                    pairingCode = code,
                    lanHintUrl = "http://$lanIp:$port/pair",
                    statusText = "Hub unreachable — scan for local setup",
                    hadLocalRemoteInteraction = hadLocalRemoteInteraction,
                    selectedModeWire = defaultModeWire(),
                )
                return@launch
            }
            val (token, userCode, approveUrl) = started
            _state.value = TvZeroTouchSetupState(
                deviceName = devName,
                qrUrl = approveUrl,
                pairingCode = userCode,
                lanHintUrl = hubUrl,
                statusText = "Scan with phone to sign in & sync accounts",
                hadLocalRemoteInteraction = hadLocalRemoteInteraction,
                selectedModeWire = defaultModeWire(),
            )
            repeat(100) {
                delay(3_000L)
                val pollResult = pollHubPairing(hubUrl, token) ?: return@repeat
                if (pollResult.optString("status") == "expired") {
                    _state.value = _state.value.copy(errorText = "QR expired — refresh to try again")
                    return@launch
                }
                if (pollResult.optString("status") == "approved") {
                    val devToken = pollResult.optString("device_token").ifBlank { pollResult.optString("access_token") }
                    val reqMode = TvOperatingMode.fromWire(pollResult.optString("operating_mode").ifBlank { defaultModeWire() })
                    val finalMode = TvModeSelectionPolicy.resolveFinalMode(
                        explicitChoice = reqMode,
                        hadLocalRemoteInteraction = hadLocalRemoteInteraction,
                        completionChannel = SetupCompletionChannel.PHONE_QR_ZERO_TOUCH,
                    )
                    val synced = pullAccountSync(hubUrl, devToken)
                    val providers = synced?.providers.orEmpty()
                    val chips = listOf(
                        "home_assistant" to "Home Assistant",
                        "jellyfin" to "Jellyfin / Emby",
                        "spotify" to "Spotify",
                        "youtube" to "YouTube",
                    ).map { (id, label) -> TvAccountSyncChip(id, label, connected = id in providers || (id == "youtube" && "youtube_music" in providers)) }
                    val displayName = pollResult.optString("display_name", "Owner")
                    _state.value = _state.value.copy(
                        connectedUser = displayName,
                        selectedModeWire = finalMode.wire,
                        syncedAccounts = chips,
                        statusText = "Configured!",
                    )
                    onProvisioned(
                        QrProvisionResult(
                            operatingMode = finalMode,
                            hubUrl = pollResult.optString("hub_url").ifBlank { hubUrl },
                            hubToken = devToken,
                            haUrl = synced?.haUrl?.ifBlank { pollResult.optString("ha_url") } ?: pollResult.optString("ha_url"),
                            haToken = synced?.haToken.orEmpty(),
                            jellyfinUrl = synced?.jellyfinUrl.orEmpty(),
                            jellyfinApiKey = synced?.jellyfinApiKey.orEmpty(),
                            deviceName = pollResult.optString("device_name").ifBlank { devName },
                            displayName = displayName,
                            syncedProviders = providers,
                        ),
                    )
                    return@launch
                }
            }
        }
    }

    fun applyLocalProvision(payload: JSONObject) {
        val rawMode = payload.optString("operating_mode").ifBlank { defaultModeWire() }
        val finalMode = TvModeSelectionPolicy.resolveFinalMode(
            explicitChoice = if (payload.has("operating_mode")) TvOperatingMode.fromWire(rawMode) else null,
            hadLocalRemoteInteraction = hadLocalRemoteInteraction,
            completionChannel = SetupCompletionChannel.PHONE_QR_ZERO_TOUCH,
        )
        onProvisioned(
            QrProvisionResult(
                operatingMode = finalMode,
                hubUrl = payload.optString("hub_url").trim(),
                hubToken = payload.optString("hub_token").trim(),
                haUrl = payload.optString("ha_url").trim(),
                haToken = payload.optString("ha_token").trim(),
                jellyfinUrl = payload.optString("jellyfin_url").trim(),
                jellyfinApiKey = payload.optString("jellyfin_api_key").trim(),
                deviceName = payload.optString("device_name").trim(),
            ),
        )
    }

    fun stop() {
        pollJob?.cancel()
        pollJob = null
    }

    private fun defaultModeWire(): String =
        TvModeSelectionPolicy.defaultModeForSetup(hadLocalRemoteInteraction, SetupCompletionChannel.PHONE_QR_ZERO_TOUCH).wire

    private fun startHubPairing(hubUrl: String, devName: String): Triple<String, String, String>? = runCatching {
        val body = JSONObject()
            .put("had_local_remote", hadLocalRemoteInteraction)
            .put("device_name", devName)
            .toString()
            .toRequestBody(JSON_MEDIA)
        val req = Request.Builder().url("$hubUrl/api/v1/auth/tv/pair/start").post(body).build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val raw = resp.body?.string().orEmpty()
            val json = JSONObject(raw)
            val tok = json.optString("token")
            val code = json.optString("user_code")
            val url = json.optString("approve_url")
            if (tok.isBlank() || url.isBlank()) null else Triple(tok, code, url)
        }
    }.onFailure { DesktopLog.d(TAG) { "Hub QR start failed: ${it.message}" } }.getOrNull()

    private fun pollHubPairing(hubUrl: String, token: String): JSONObject? = runCatching {
        val body = JSONObject().put("token", token).toString().toRequestBody(JSON_MEDIA)
        val req = Request.Builder().url("$hubUrl/api/v1/auth/tv/pair/poll").post(body).build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || raw.isBlank()) null else JSONObject(raw)
        }
    }.getOrNull()

    private data class SyncedCreds(val providers: List<String>, val haUrl: String, val haToken: String, val jellyfinUrl: String, val jellyfinApiKey: String)

    private fun pullAccountSync(hubUrl: String, bearerToken: String): SyncedCreds? = runCatching {
        if (bearerToken.isBlank()) return null
        val req = Request.Builder()
            .url("$hubUrl/api/v1/accounts/sync?include_secrets=true")
            .header("Authorization", "Bearer $bearerToken")
            .get()
            .build()
        http.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful || raw.isBlank()) return null
            val accounts = JSONObject(raw).optJSONObject("accounts") ?: return null
            val providers = accounts.keys().asSequence().toList()
            val ha = accounts.optJSONObject("home_assistant")
            val jf = accounts.optJSONObject("jellyfin")
            SyncedCreds(
                providers = providers,
                haUrl = ha?.optString("server_url").orEmpty(),
                haToken = ha?.optJSONObject("credentials")?.optString("token").orEmpty(),
                jellyfinUrl = jf?.optString("server_url").orEmpty(),
                jellyfinApiKey = jf?.optJSONObject("credentials")?.optString("api_key").orEmpty(),
            )
        }
    }.getOrNull()

    companion object {
        private const val TAG = "DesktopQrPairing"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        fun resolveLanIp(): String = runCatching {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull { !it.isLinkLocalAddress }
                ?.hostAddress
        }.getOrNull() ?: "127.0.0.1"
    }
}
