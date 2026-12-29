// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import de.faserf.common.MqttPayloadCrypto
import de.faserf.common.notify.LauncherNotificationHub
import de.faserf.hamqtt.phonelink.PhoneLinkConfigStore
import de.faserf.hamqtt.phonelink.PhoneLinkEventBus
import de.faserf.hamqtt.phonelink.PhoneLinkRpcDispatcher
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.inbox.UnifiedNotificationInbox
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Consolidates Phone Link RPC/events, Handoff/Clipboard, and per-device Hermes alerts/commands
 * onto the single [HaMqttBridgeService] MQTT connection with AES-256-GCM payload encryption.
 */
class HaMqttUnifiedControlHelper(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val mqtt: MqttClientManager,
    private val scope: CoroutineScope,
) {
    private val phoneLinkConfig by lazy { PhoneLinkConfigStore(context) }
    private var eventForwardJob: Job? = null

    fun cryptoToken(): String =
        configStore.current.mediaHubToken.ifBlank { phoneLinkConfig.hubToken }.trim()

    fun registerHandlers() {
        val cfg = configStore.current
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        mqtt.registerHandler("$base/link/rpc_req") { topic, payload ->
            scope.launch(Dispatchers.IO) { handlePhoneLinkRpc(topic, payload, "$base/link/rpc_res") }
        }
        mqtt.registerHandler("$base/handoff/in") { topic, payload ->
            decryptOrReject(topic, payload)?.let { json ->
                onIncomingControlEvent?.invoke("handoff", json)
            }
        }
        mqtt.registerHandler("$base/clipboard") { topic, payload ->
            decryptOrReject(topic, payload)?.let { json ->
                onIncomingControlEvent?.invoke("clipboard_sync", json)
            }
        }
        mqtt.registerHandler("$base/hermes/alert") { topic, payload ->
            decryptOrReject(topic, payload)?.let { json -> handleHermesAlert(json) }
        }
        mqtt.registerHandler("$base/hermes/cmd") { topic, payload ->
            decryptOrReject(topic, payload)?.let { json -> handleHermesCommand(json) }
        }
    }

    fun startEventForwarder() {
        if (eventForwardJob?.isActive == true) return
        eventForwardJob = scope.launch(Dispatchers.IO) {
            PhoneLinkEventBus.events.collect { evt ->
                if (evt.type == "screen_frame" || !mqtt.isConnected()) return@collect
                val cfg = configStore.current
                val topic = "${HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)}/link/event"
                val body = JSONObject()
                    .put("type", evt.type)
                    .put("device_id", cfg.deviceId)
                    .put("data", evt.data)
                    .toString()
                publishEncrypted(topic, body, qos = 1)
            }
        }
    }

    fun stop() {
        eventForwardJob?.cancel()
        eventForwardJob = null
    }

    fun publishEncrypted(topic: String, plaintextJson: String, qos: Int = 1): Boolean {
        val tok = cryptoToken()
        if (tok.isBlank()) {
            FaserfLogger.w(TAG, "Skipping encrypted MQTT publish to $topic: hub token missing")
            return false
        }
        val env = MqttPayloadCrypto.encryptEnvelope(tok, topic, plaintextJson)
        return mqtt.publish(topic, env, qos = qos, retained = false)
    }

    private fun decryptOrReject(topic: String, raw: String): String? {
        val tok = cryptoToken()
        if (tok.isBlank()) {
            FaserfLogger.w(TAG, "Rejected encrypted MQTT message on $topic: hub token missing")
            return null
        }
        if (!MqttPayloadCrypto.isEncryptedEnvelope(raw)) {
            FaserfLogger.w(TAG, "Rejected unencrypted payload on sensitive MQTT topic $topic")
            return null
        }
        return MqttPayloadCrypto.decryptEnvelope(tok, topic, raw).also {
            if (it == null) FaserfLogger.w(TAG, "Rejected invalid/replayed MQTT envelope on $topic")
        }
    }

    private fun handlePhoneLinkRpc(reqTopic: String, raw: String, resTopic: String) {
        val plaintext = decryptOrReject(reqTopic, raw) ?: return
        val req = runCatching { JSONObject(plaintext) }.getOrNull() ?: return
        val reqId = req.optString("id")
        val method = req.optString("method")
        if (method.isBlank()) return
        val params = req.optJSONObject("params") ?: JSONObject()
        val result = PhoneLinkRpcDispatcher.dispatch(context, method, params, phoneLinkConfig)
        if (reqId.isNotBlank()) {
            val res = JSONObject()
                .put("jsonrpc", "2.0")
                .put("id", reqId)
                .put("result", result)
                .toString()
            publishEncrypted(resTopic, res, qos = 1)
        }
    }

    private fun handleHermesAlert(rawJson: String) {
        runCatching {
            val obj = JSONObject(rawJson)
            val env = NotificationEnvelope.fromJson(obj)
            LauncherNotificationHub.ensureInitialized(context)
            LauncherNotificationHub.upsert(env, origin = "mqtt")
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed to ingest encrypted Hermes alert: ${err.message}")
        }
    }

    private fun handleHermesCommand(rawJson: String) {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return
        when (obj.optString("action").lowercase()) {
            "wake_burst" -> mqtt.requestWakeBurst(obj.optLong("duration_ms", MqttClientManager.DEFAULT_WAKE_BURST_MS))
            "ping" -> {
                val cfg = configStore.current
                val topic = "${HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)}/link/event"
                publishEncrypted(topic, JSONObject().put("type", "pong").put("ts", System.currentTimeMillis()).toString())
            }
            "handoff" -> onIncomingControlEvent?.invoke("handoff", obj.optJSONObject("payload")?.toString() ?: rawJson)
            "clipboard" -> onIncomingControlEvent?.invoke("clipboard_sync", obj.optJSONObject("payload")?.toString() ?: rawJson)
            else -> FaserfLogger.d(TAG, "Ignored unknown Hermes MQTT cmd action=${obj.optString("action")}")
        }
    }

    companion object {
        private const val TAG = "MqttUnifiedControl"
        @Volatile var onIncomingControlEvent: ((eventType: String, payloadJson: String) -> Unit)? = null
        @Volatile var unifiedPushRegisteredProvider: ((Context) -> Boolean)? = null
    }
}
