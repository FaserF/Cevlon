// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import android.net.Uri
import de.faserf.automation.ActionStepResult
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaMqttDiscovery
import de.faserf.common.MqttClientManager
import org.json.JSONObject

/**
 * Safely executes `ActionSpec.LauncherSurfaceOrAmbilight`.
 * Only explicit UI navigation targets may call `startActivity` (`BAL_ALLOW_HOME_APP`).
 * Headless settings/power targets (`webhook_saver`, `companion_ws`, `oled_blackout`,
 * `ambilight`, `tv_popups`, etc.) apply silently in the background without ever yanking
 * the user back to the launcher home screen.
 */
object AutomationHeadlessSurfaceExecutor {
    const val ACTION_HEADLESS_SURFACE_SETTING = "de.faserf.launcher.ACTION_HEADLESS_SURFACE_SETTING"

    val UI_SURFACE_TARGETS: Set<String> = setOf(
        "home",
        "media",
        "cinema",
        "music",
        "video",
        "shorts",
        "routines",
        "hermes",
        "tv_remote",
        "settings",
        "updates",
        "agents",
    )

    fun isUiSurfaceTarget(target: String): Boolean =
        target.trim().lowercase() in UI_SURFACE_TARGETS

    fun executeSurfaceOrSetting(
        ctx: Context,
        target: String,
        value: String,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult {
        val cleanTarget = target.trim().lowercase()
        if (cleanTarget.isEmpty()) {
            return ActionStepResult("surface:empty", false, "Empty surface target")
        }
        if (isUiSurfaceTarget(cleanTarget)) {
            return runCatching {
                val intent = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("faserf-app://$cleanTarget?value=${Uri.encode(value)}"),
                )
                    .setPackage(ctx.packageName)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(intent)
                ActionStepResult("surface:$cleanTarget", true, value)
            }.getOrElse { ActionStepResult("surface:$cleanTarget", false, it.message.orEmpty()) }
        }
        return applyHeadlessSetting(ctx, cleanTarget, value, configStore, mqttClient)
    }

    private fun applyHeadlessSetting(
        ctx: Context,
        target: String,
        value: String,
        configStore: EcosystemConfigStore?,
        mqttClient: MqttClientManager?,
    ): ActionStepResult = runCatching {
        val bcast = Intent(ACTION_HEADLESS_SURFACE_SETTING)
            .setPackage(ctx.packageName)
            .putExtra("target", target)
            .putExtra("value", value)
        ctx.sendBroadcast(bcast)

        val cfg = configStore?.current
        if (cfg != null && mqttClient != null && cfg.mqttConfigured) {
            val base = HaMqttDiscovery.baseTopic(cfg.topicPrefix, cfg.deviceId)
            val payload = JSONObject()
                .put("target", target)
                .put("value", value)
                .put("ts", System.currentTimeMillis())
                .toString()
            mqttClient.publish("$base/automation/surface", payload, qos = 0, retained = false)
        }
        ActionStepResult("headless:$target", true, value)
    }.getOrElse { ActionStepResult("headless:$target", false, it.message.orEmpty()) }
}
