// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.view.KeyEvent
import de.faserf.common.EcosystemConfigStore
import org.json.JSONObject

/**
 * Handles incoming MQTT `remote/command` payloads for [HaMqttBridgeService].
 */
internal class HaMqttRemoteCommandHandler(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
    private val adb: LoopbackAdbClient,
    private val onMediaCommand: (String) -> Unit,
    private val onLaunchPackage: (String) -> Unit,
) {
    suspend fun handle(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: JSONObject().put("command", raw)
        val cfg = configStore.current
        val cmdRaw = obj.optString("command").ifBlank { obj.optString("action") }.ifBlank { obj.optString("key") }.trim().uppercase()
        val numericCode = obj.optInt("code", -1).takeIf { it > 0 } ?: obj.optInt("keycode", -1).takeIf { it > 0 }
        when {
            cmdRaw == "BACK" -> if (LauncherAccessibilityService.instance?.performGlobalKey("back") != true) adb.sendKeyEvent(KeyEvent.KEYCODE_BACK, cfg.localAdbHost, cfg.localAdbPort)
            cmdRaw == "HOME" -> if (LauncherAccessibilityService.instance?.performGlobalKey("home") != true) adb.sendKeyEvent(KeyEvent.KEYCODE_HOME, cfg.localAdbHost, cfg.localAdbPort)
            cmdRaw in KEY_MAP -> adb.sendKeyEvent(KEY_MAP.getValue(cmdRaw), cfg.localAdbHost, cfg.localAdbPort)
            cmdRaw in MEDIA_MAP -> onMediaCommand(MEDIA_MAP.getValue(cmdRaw))
            cmdRaw == "INPUT_TEXT" -> obj.optString("text").let { t -> if (LauncherAccessibilityService.instance?.injectText(t) != true) adb.inputText(t, cfg.localAdbHost, cfg.localAdbPort) }
            cmdRaw == "LAUNCH_APP" -> onLaunchPackage(obj.optString("package"))
            cmdRaw == "OPEN_URL" -> obj.optString("url").takeIf { it.startsWith("http") || it.startsWith("market://") }?.let { u ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            cmdRaw == "SHELL" -> obj.optString("cmd").takeIf { it.isNotBlank() }?.let { adb.shell(it, cfg.localAdbHost, cfg.localAdbPort) }
            cmdRaw == "KEYCODE" || numericCode != null -> numericCode?.let { code ->
                val mediaCmd = when (code) {
                    KeyEvent.KEYCODE_VOLUME_UP -> MEDIA_MAP.getValue("VOLUME_UP")
                    KeyEvent.KEYCODE_VOLUME_DOWN -> MEDIA_MAP.getValue("VOLUME_DOWN")
                    KeyEvent.KEYCODE_VOLUME_MUTE -> MEDIA_MAP.getValue("MUTE")
                    else -> null
                }
                if (mediaCmd != null) onMediaCommand(mediaCmd)
                else adb.sendKeyEvent(code, cfg.localAdbHost, cfg.localAdbPort)
            }
        }
    }

    private companion object {
        val KEY_MAP = mapOf(
            "TURN_ON" to KeyEvent.KEYCODE_WAKEUP, "WAKE" to KeyEvent.KEYCODE_WAKEUP,
            "TURN_OFF" to KeyEvent.KEYCODE_SLEEP, "SLEEP" to KeyEvent.KEYCODE_SLEEP,
            "DPAD_UP" to KeyEvent.KEYCODE_DPAD_UP, "DPAD_DOWN" to KeyEvent.KEYCODE_DPAD_DOWN,
            "DPAD_LEFT" to KeyEvent.KEYCODE_DPAD_LEFT, "DPAD_RIGHT" to KeyEvent.KEYCODE_DPAD_RIGHT,
            "DPAD_CENTER" to KeyEvent.KEYCODE_DPAD_CENTER, "OK" to KeyEvent.KEYCODE_DPAD_CENTER,
            "ENTER" to KeyEvent.KEYCODE_DPAD_CENTER, "MENU" to KeyEvent.KEYCODE_MENU,
        )
        val MEDIA_MAP = mapOf(
            "VOLUME_UP" to """{"action":"volume_up"}""", "VOLUME_DOWN" to """{"action":"volume_down"}""",
            "MUTE" to """{"action":"mute"}""", "VOLUME_MUTE" to """{"action":"mute"}""",
            "MEDIA_PLAY_PAUSE" to """{"action":"play_pause"}""", "PLAY_PAUSE" to """{"action":"play_pause"}""",
            "MEDIA_NEXT" to """{"action":"next"}""", "NEXT" to """{"action":"next"}""",
            "MEDIA_PREVIOUS" to """{"action":"previous"}""", "PREVIOUS" to """{"action":"previous"}""",
            "PREV" to """{"action":"previous"}""",
            "MEDIA_REWIND" to """{"action":"seek_delta","delta_ms":-10000}""", "REWIND" to """{"action":"seek_delta","delta_ms":-10000}""",
            "MEDIA_FAST_FORWARD" to """{"action":"seek_delta","delta_ms":10000}""", "FAST_FORWARD" to """{"action":"seek_delta","delta_ms":10000}""",
        )
    }
}
