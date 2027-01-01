// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.dnd

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import de.faserf.hamqtt.AutomationRuntimeBridge
import de.faserf.notify.focus.FocusDndStatus
import org.json.JSONObject

/**
 * Keeps Home Assistant MQTT discovery, command handling, and retained Focus/DND
 * state isolated from [de.faserf.hamqtt.HaMqttBridgeService] (`<= 500` lines).
 */
internal object HaMqttDndBridge {
    fun publishDiscovery(
        cfg: FaserfRuntimeConfig,
        dev: JSONObject,
        avail: String,
        mqtt: MqttClientManager,
    ) {
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val switchTopic = HaMqttDiscovery.configTopic("switch", "${cfg.deviceId}_dnd_mode", cfg.discoveryPrefix)
        val switchBody = HaMqttDiscovery.entityConfig(cfg.deviceId, "dnd_mode", "Do Not Disturb", dev, avail) {
            put("state_topic", "$base/switch/dnd/state")
            put("command_topic", "$base/switch/dnd/set")
            put("payload_on", "ON")
            put("payload_off", "OFF")
            put("icon", "mdi:minus-circle-outline")
        }
        mqtt.publish(switchTopic, switchBody.toString(), retained = true)

        val sensorTopic = HaMqttDiscovery.configTopic("binary_sensor", "${cfg.deviceId}_dnd_active", cfg.discoveryPrefix)
        val sensorBody = HaMqttDiscovery.entityConfig(cfg.deviceId, "dnd_active", "Do Not Disturb Active", dev, avail) {
            put("state_topic", "$base/binary_sensor/dnd/state")
            put("json_attributes_topic", "$base/binary_sensor/dnd/attributes")
            put("payload_on", "ON")
            put("payload_off", "OFF")
            put("icon", "mdi:moon-waning-crescent")
        }
        mqtt.publish(sensorTopic, sensorBody.toString(), retained = true)
    }

    fun register(context: Context, configStore: EcosystemConfigStore, mqtt: MqttClientManager) {
        CevlonDndCoordinator.init(context, configStore)
        val cfg = configStore.current
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        mqtt.registerHandler("$base/switch/dnd/set") { _, payload ->
            val raw = payload.trim()
            if (raw.startsWith("{")) {
                val obj = runCatching { JSONObject(raw) }.getOrNull()
                val action = obj?.optString("action").orEmpty()
                if (action.isNotBlank()) CevlonDndCoordinator.applyOverride(action, originDeviceId = "home_assistant")
            } else when (raw.uppercase()) {
                "ON", "TRUE", "1" -> CevlonDndCoordinator.applyOverride("on", originDeviceId = "home_assistant")
                "OFF", "FALSE", "0" -> CevlonDndCoordinator.applyOverride("off", originDeviceId = "home_assistant")
                "CLEAR" -> CevlonDndCoordinator.applyOverride("clear", originDeviceId = "home_assistant")
            }
            publishState(configStore.current, mqtt, CevlonDndCoordinator.status.value)
        }
        CevlonDndCoordinator.setListeners(
            onStatusChanged = { st ->
                publishState(configStore.current, mqtt, st)
                AutomationRuntimeBridge.dispatchHaEntityState("binary_sensor.cevlon_dnd", if (st.active) "on" else "off")
            },
            onFocusEndedFlush = {
                de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(context).flushScheduledSummary(context, "focus_end")
            },
            onScheduledSummaryDue = { slot ->
                de.faserf.hamqtt.digest.NotificationDigestCoordinator.get(context).flushScheduledSummary(context, slot)
            },
        )
        publishState(cfg, mqtt, CevlonDndCoordinator.status.value)
    }

    fun publishState(cfg: FaserfRuntimeConfig, mqtt: MqttClientManager, st: FocusDndStatus) {
        val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
        val stateVal = if (st.active) "ON" else "OFF"
        mqtt.publish("$base/switch/dnd/state", stateVal, retained = true)
        mqtt.publish("$base/binary_sensor/dnd/state", stateVal, retained = true)
        val attrs = JSONObject()
            .put("focus_mode", st.focusMode.wireId)
            .put("reason", st.reason)
            .put("next_transition_at", st.nextTransitionAtIso)
            .put("holiday_today", st.holidayToday)
            .put("holiday_tomorrow", st.holidayTomorrow)
            .put("in_wind_down", st.inWindDown)
            .put("calm_home", st.calmHomeActive)
            .put("source_device", st.sourceDeviceName)
        mqtt.publish("$base/binary_sensor/dnd/attributes", attrs.toString(), retained = true)
    }
}
