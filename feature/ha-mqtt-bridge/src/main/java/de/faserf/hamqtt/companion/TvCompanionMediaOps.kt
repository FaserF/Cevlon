// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import android.content.Context
import android.graphics.Bitmap
import android.media.AudioManager
import android.view.KeyEvent
import de.faserf.hamqtt.InternalMediaCommandBridge
import de.faserf.hamqtt.LauncherNotificationListenerService
import de.faserf.hamqtt.LoopbackAdbClient
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/**
 * Adaptive media transport and artwork helper for `TvCompanionServer`.
 * Handles rich remote commands (`play_pause`, `seek_delta`, `seek`, `playback_speed`,
 * `volume_*`, `open_active_app`) with MediaSession-first execution and ADB key fallback.
 */
class TvCompanionMediaOps(
    private val context: Context,
    private val audio: AudioManager,
    private val adb: LoopbackAdbClient,
    private val adbHost: () -> String,
    private val adbPort: () -> Int,
) {
    suspend fun handleMediaCommand(obj: JSONObject): JSONObject {
        val action = obj.optString("action").ifBlank { obj.optString("command") }.trim().lowercase()
        val host = adbHost()
        val port = adbPort()
        return when (action) {
            "play", "pause", "stop", "next", "previous", "prev", "play_pause" -> {
                val mapped = if (action == "prev") "previous" else action
                if (InternalMediaCommandBridge.dispatch(mapped)) {
                    ok(action, "internal_player")
                } else if (LauncherNotificationListenerService.sendTransportCommand(context, mapped)) {
                    ok(action, "media_session")
                } else {
                    val code = when (mapped) {
                        "play" -> KeyEvent.KEYCODE_MEDIA_PLAY
                        "pause" -> KeyEvent.KEYCODE_MEDIA_PAUSE
                        "stop" -> KeyEvent.KEYCODE_MEDIA_STOP
                        "next" -> KeyEvent.KEYCODE_MEDIA_NEXT
                        "previous" -> KeyEvent.KEYCODE_MEDIA_PREVIOUS
                        else -> KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE
                    }
                    sendAdbKey(code, host, port, action)
                }
            }
            "seek_delta" -> {
                val deltaMs = obj.optLong("delta_ms", 0L)
                if (deltaMs == 0L) return ok(action, "noop")
                if (InternalMediaCommandBridge.dispatch("seek_delta", deltaMs = deltaMs)) {
                    ok(action, "internal_player").put("delta_ms", deltaMs)
                } else if (LauncherNotificationListenerService.seekByDelta(context, deltaMs)) {
                    ok(action, "media_session").put("delta_ms", deltaMs)
                } else {
                    val code = if (deltaMs > 0L) KeyEvent.KEYCODE_MEDIA_FAST_FORWARD else KeyEvent.KEYCODE_MEDIA_REWIND
                    val res = adb.sendKeyEvent(code, host, port)
                    if (res.isSuccess) ok(action, "adb_media_key").put("delta_ms", deltaMs)
                    else {
                        val dpad = if (deltaMs > 0L) KeyEvent.KEYCODE_DPAD_RIGHT else KeyEvent.KEYCODE_DPAD_LEFT
                        sendAdbKey(dpad, host, port, action).put("delta_ms", deltaMs)
                    }
                }
            }
            "seek" -> {
                val posMs = obj.optLong("position_ms", 0L).coerceAtLeast(0L)
                if (InternalMediaCommandBridge.dispatch("seek", positionMs = posMs)) {
                    ok(action, "internal_player").put("position_ms", posMs)
                } else if (LauncherNotificationListenerService.sendTransportCommand(context, "seek", posMs)) {
                    ok(action, "media_session").put("position_ms", posMs)
                } else {
                    JSONObject().put("ok", false).put("action", action).put("error", "No seekable MediaSession")
                }
            }
            "playback_speed" -> {
                val speed = obj.optDouble("speed", 1.0).toFloat().coerceIn(0.5f, 3.0f)
                if (InternalMediaCommandBridge.dispatch("playback_speed", speed = speed)) {
                    ok(action, "internal_player").put("speed", speed.toDouble())
                } else if (LauncherNotificationListenerService.setPlaybackSpeed(context, speed)) {
                    ok(action, "media_session").put("speed", speed.toDouble())
                } else {
                    JSONObject().put("ok", false).put("action", action).put("error", "Speed control unsupported")
                }
            }
            "volume_up" -> {
                if (!VolumeInputDebouncer.shouldAllow("VOLUME_UP")) return ok(action, "debounced")
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
                ok(action, "native")
            }
            "volume_down" -> {
                if (!VolumeInputDebouncer.shouldAllow("VOLUME_DOWN")) return ok(action, "debounced")
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
                ok(action, "native")
            }
            "mute", "volume_mute" -> {
                if (!VolumeInputDebouncer.shouldAllow("MUTE")) return ok(action, "debounced")
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
                ok(action, "native")
            }
            "set_volume", "volume_set" -> {
                val pct = if (obj.has("volume_percent")) {
                    obj.optInt("volume_percent", 50).coerceIn(0, 100)
                } else {
                    (obj.optDouble("volume", 0.5).coerceIn(0.0, 1.0) * 100.0).toInt()
                }
                val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                val target = kotlin.math.round((pct / 100.0) * max).toInt().coerceIn(0, max)
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
                ok(action, "native").put("volume_percent", pct)
            }
            "open_active_app" -> {
                val opened = LauncherNotificationListenerService.openActiveApp(context)
                JSONObject().put("ok", opened).put("action", action).put("via", "activity_manager")
            }
            else -> JSONObject().put("ok", false).put("action", action).put("error", "Unknown media action '$action'")
        }
    }

    private suspend fun sendAdbKey(keyCode: Int, host: String, port: Int, action: String): JSONObject {
        val res = adb.sendKeyEvent(keyCode, host, port)
        return if (res.isSuccess) ok(action, "adb")
        else JSONObject().put("ok", false).put("action", action).put("error", res.exceptionOrNull()?.message ?: "Key failed")
    }

    private fun ok(action: String, via: String): JSONObject =
        JSONObject().put("ok", true).put("action", action).put("via", via)

    companion object {
        fun resolveCurrentArtworkBytes(): ByteArray? {
            val bmp = LauncherNotificationListenerService.media.value.artworkBitmap ?: return null
            if (bmp.isRecycled || bmp.width <= 0 || bmp.height <= 0) return null
            return runCatching {
                ByteArrayOutputStream().use { out ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 82, out)
                    out.toByteArray()
                }
            }.getOrNull()?.takeIf { it.isNotEmpty() }
        }
    }
}
