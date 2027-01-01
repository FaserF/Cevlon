// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.provision

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import app.flick.tv.FlickApplication
import app.flick.tv.backup.AutoBackupScheduler
import app.flick.tv.cast.HandoffLiveActivityPublisher
import de.faserf.cinema.state.CinemaVaultManager
import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.hamqtt.HaMqttBridgeService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject

/**
 * UID-gated (root=0, shell/adb=2000) provisioning ContentProvider.
 * Supports:
 * - `claim_hub`: redeems a 60s single-use code over HTTPS (zero secrets over ADB).
 * - `apply_file`: applies a JSON file under `/data/local/tmp/` and deletes it in `finally`.
 * - `status`: returns redacted health/configuration flags.
 */
class AdbProvisioningProvider : ContentProvider() {
    private val providerScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate(): Boolean = true

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? = null

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0

    override fun update(
        uri: Uri,
        values: ContentValues?,
        selection: String?,
        selectionArgs: Array<out String>?,
    ): Int = 0

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle {
        val callerUid = Binder.getCallingUid()
        if (!AdbProvisioningPolicy.isCallerUidAllowed(callerUid)) {
            throw SecurityException("ADB provisioning restricted to shell/root UID")
        }
        val ctx = context?.applicationContext
            ?: return errorBundle("Provider context unavailable")
        return when (method) {
            METHOD_CLAIM_HUB -> handleClaimHub(ctx, arg, extras)
            METHOD_APPLY_FILE -> handleApplyFile(ctx, arg, extras)
            METHOD_STATUS -> buildStatusBundle(ctx)
            else -> errorBundle("Unknown method: $method")
        }
    }

    private fun handleClaimHub(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val rawHubUrl = extras?.getString(EXTRA_HUB_URL) ?: arg
        val hubUrl = AdbProvisioningPolicy.normalizeHubBaseUrl(rawHubUrl)
            ?: return errorBundle("Invalid or missing hub_url")
        val code = extras?.getString(EXTRA_CODE)?.trim().orEmpty()
        if (code.isEmpty()) return errorBundle("Missing claim code")
        val deviceName = extras?.getString(EXTRA_DEVICE_NAME)?.trim().orEmpty()

        val payloadJson = JSONObject().apply {
            put("code", code)
            if (deviceName.isNotEmpty()) put("device_name", deviceName)
        }
        val client = FaserfHttpPool.client(connectTimeoutMs = 10_000L, readTimeoutMs = 15_000L)
        val req = Request.Builder()
            .url("$hubUrl/api/v1/auth/provision-redeem")
            .post(payloadJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        val responseBody = try {
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return errorBundle("Hub redeem failed with HTTP ${resp.code}")
                }
                resp.body?.string().orEmpty()
            }
        } catch (err: Exception) {
            return errorBundle("Hub redeem request failed: ${err.javaClass.simpleName}")
        }

        return try {
            val json = JSONObject(responseBody)
            val patch = json.optJSONObject("config_patch") ?: JSONObject()
            if (patch.optString("media_hub_url").isBlank()) {
                patch.put("media_hub_url", hubUrl)
            }
            val cinemaServers = AdbProvisioningPolicy.parseCinemaServers(json.optJSONArray("cinema_servers"))
            val appliedKeys = applyPayload(ctx, patch, cinemaServers)
            val cur = EcosystemConfigStore.get(ctx).current
            Bundle().apply {
                putBoolean("ok", true)
                putString("method", METHOD_CLAIM_HUB)
                putString("device_id", cur.deviceId)
                putString("device_name", cur.deviceName)
                putStringArrayList("applied_keys", ArrayList(appliedKeys))
                putInt("cinema_server_count", cinemaServers.size)
            }
        } catch (err: Exception) {
            errorBundle("Invalid hub redeem payload: ${err.javaClass.simpleName}")
        }
    }

    private fun handleApplyFile(ctx: Context, arg: String?, extras: Bundle?): Bundle {
        val rawPath = extras?.getString(EXTRA_PATH) ?: arg
        val file = AdbProvisioningPolicy.resolveAllowedTempFile(rawPath)
            ?: return errorBundle("File missing or outside /data/local/tmp/")
        val rawText = try {
            file.readText(Charsets.UTF_8)
        } catch (err: Exception) {
            return errorBundle("Failed reading provisioning file: ${err.javaClass.simpleName}")
        } finally {
            runCatching { file.delete() }
        }
        return try {
            val json = JSONObject(rawText)
            val hasEnvelope = json.has("config_patch") || json.has("cinema_servers")
            val patch = if (hasEnvelope) json.optJSONObject("config_patch") ?: JSONObject() else json
            val cinemaServers = AdbProvisioningPolicy.parseCinemaServers(json.optJSONArray("cinema_servers"))
            val appliedKeys = applyPayload(ctx, patch, cinemaServers)
            val cur = EcosystemConfigStore.get(ctx).current
            Bundle().apply {
                putBoolean("ok", true)
                putString("method", METHOD_APPLY_FILE)
                putString("device_id", cur.deviceId)
                putString("device_name", cur.deviceName)
                putStringArrayList("applied_keys", ArrayList(appliedKeys))
                putInt("cinema_server_count", cinemaServers.size)
                putBoolean("deleted_temp_file", !file.exists())
            }
        } catch (err: Exception) {
            errorBundle("Invalid provisioning JSON: ${err.javaClass.simpleName}")
        }
    }

    private fun applyPayload(
        ctx: Context,
        configPatch: JSONObject,
        cinemaServers: List<MediaServerConfig>,
    ): List<String> {
        val keys = mutableListOf<String>()
        val iter = configPatch.keys()
        while (iter.hasNext()) {
            keys.add(iter.next())
        }
        val store = EcosystemConfigStore.get(ctx)
        if (keys.isNotEmpty()) {
            store.applyJsonPatch(configPatch)
        }
        if (cinemaServers.isNotEmpty()) {
            val vault = CinemaVaultManager(ctx)
            cinemaServers.forEachIndexed { idx, server ->
                vault.upsertServer(server, setActive = idx == 0, syncToEcosystem = idx == 0)
            }
            providerScope.launch {
                runCatching { vault.ensureAllUserIdsResolved() }
            }
        }
        triggerReconnect(ctx)
        return keys.sorted()
    }

    private fun triggerReconnect(ctx: Context) {
        val app = ctx.applicationContext as? FlickApplication ?: return
        val eco = app.ecosystem
        runCatching {
            eco.universalHandoff.serverClient.disconnectWebSocket()
            eco.universalHandoff.serverClient.connectWebSocket()
        }
        runCatching { eco.universalHandoff.startDiscovery() }
        runCatching { HandoffLiveActivityPublisher.ensureStarted(app, eco, providerScope) }
        runCatching { AutoBackupScheduler.syncWithConfig(app) }
        runCatching { HaMqttBridgeService.start(ctx, force = false) }
    }

    private fun buildStatusBundle(ctx: Context): Bundle {
        val cur = EcosystemConfigStore.get(ctx).current
        val app = ctx.applicationContext as? FlickApplication
        val wsConnected = runCatching {
            app?.ecosystem?.universalHandoff?.serverClient?.isWebSocketConnected() ?: false
        }.getOrDefault(false)
        val serverCount = runCatching { CinemaVaultManager(ctx).vault.value.servers.size }.getOrDefault(0)
        return Bundle().apply {
            putBoolean("ok", true)
            putString("device_id", cur.deviceId)
            putString("device_name", cur.deviceName)
            putString("media_hub_url", cur.mediaHubUrl)
            putBoolean("has_hub_token", cur.mediaHubToken.isNotBlank())
            putBoolean("has_hermes_token", cur.hermesToken.isNotBlank())
            putBoolean("has_ha", cur.haUrl.isNotBlank() && cur.haToken.isNotBlank())
            putBoolean("has_mqtt", cur.mqttHost.isNotBlank())
            putBoolean("has_seerr", cur.seerrUrl.isNotBlank() && cur.seerrApiKey.isNotBlank())
            putBoolean("has_omniroute", cur.omniRouteUrl.isNotBlank() && cur.omniRouteApiKey.isNotBlank())
            putBoolean("ws_connected", wsConnected)
            putInt("cinema_server_count", serverCount)
        }
    }

    private fun errorBundle(message: String): Bundle = Bundle().apply {
        putBoolean("ok", false)
        putString("error", message)
    }

    companion object {
        private const val METHOD_CLAIM_HUB = "claim_hub"
        private const val METHOD_APPLY_FILE = "apply_file"
        private const val METHOD_STATUS = "status"
        private const val EXTRA_HUB_URL = "hub_url"
        private const val EXTRA_CODE = "code"
        private const val EXTRA_DEVICE_NAME = "device_name"
        private const val EXTRA_PATH = "path"
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
