// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import app.flick.tv.R
import app.flick.tv.TvRemoteSessionCoordinator
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.model.CastCommand
import de.faserf.common.FaserfLogger
import de.faserf.ecosystem.ha.HaLiveStateRepository
import de.faserf.hamqtt.HaMqttBridgeService
import de.faserf.hamqtt.InternalMediaCommandBridge
import de.faserf.hamqtt.LauncherNotificationListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject

/**
 * Multi-transport remote command dispatcher:
 * 1. MQTT (`HaMqttBridgeService.publishToTarget`) when connected and not pure HA `media_player.*`.
 * 2. Direct peer/Cast/DLNA protocol or Hub Server REST (`/api/v1/handoff/control`).
 * 3. Home Assistant REST (`media_player.*` / `remote.*`) via [HaLiveStateRepository.callService].
 * Shows a single concise toast when every transport fails.
 */
internal class RemoteControlDispatcher(
    private val context: Context,
    private val serverClient: ServerHandoffClient,
    private val dispatcher: UniversalHandoffDispatcher,
    private val googleCastBridge: GoogleCastNsdBridge,
    private val dlnaBridge: DlnaAndroidBridge,
    private val haLiveRepo: HaLiveStateRepository,
    private val targetsProvider: () -> List<HandoffTarget>,
    private val scope: CoroutineScope,
) {
    private val mainHandler = Handler(Looper.getMainLooper())

    fun dispatch(
        targetId: String,
        action: String,
        key: String? = null,
        deltaMs: Long? = null,
        volumeStep: Int? = null,
        speed: Float? = null,
    ) {
        val cleanId = targetId.trim()
        scope.launch(Dispatchers.IO) {
            val ok = dispatchSuspend(cleanId, action, key, deltaMs, volumeStep, speed)
            if (!ok) {
                FaserfLogger.w(TAG, "All transports failed for target=$cleanId action=$action key=$key")
                mainHandler.post {
                    Toast.makeText(context, context.getString(R.string.remote_device_unreachable), Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    suspend fun dispatchSuspend(
        targetId: String,
        action: String,
        key: String? = null,
        deltaMs: Long? = null,
        volumeStep: Int? = null,
        speed: Float? = null,
    ): Boolean {
        val isHaOnly = targetId.startsWith("media_player.")
        // Tier 1: MQTT (when connected and target is not purely a Home Assistant entity)
        if (!isHaOnly) {
            val mqttOk = if (!key.isNullOrBlank()) {
                TvRemoteSessionCoordinator.sendRemoteKey(key, targetDeviceId = targetId.ifBlank { null })
            } else {
                TvRemoteSessionCoordinator.sendMediaCommand(
                    action = action,
                    deltaMs = deltaMs,
                    speed = speed,
                    targetDeviceId = targetId.ifBlank { null },
                )
            }
            if (mqttOk) return true
        }

        // Tier 2: Direct LAN peer/Cast/DLNA or Cevlon Hub REST relay
        val matched = targetsProvider().firstOrNull { it.id == targetId || it.haEntityId == targetId }
        if (targetId.isNotBlank() && matched != null && key.isNullOrBlank()) {
            val directOk = runCatching { dispatchDirectTarget(matched, action, deltaMs) }.getOrDefault(false)
            if (directOk) return true
        }
        if (targetId.isNotBlank()) {
            val hubOk = runCatching {
                serverClient.sendControl(
                    targetId = targetId,
                    action = action,
                    key = key,
                    deltaMs = deltaMs,
                    speed = speed,
                    volumeStep = volumeStep,
                )
            }.getOrDefault(false)
            if (hubOk) return true
        }

        // Tier 3: Home Assistant REST API fallback
        val haEntityId = matched?.haEntityId?.takeIf { it.isNotBlank() } ?: targetId.takeIf { isHaOnly }
        if (!haEntityId.isNullOrBlank()) {
            return dispatchHomeAssistant(haEntityId, action, key)
        }
        return false
    }

    private suspend fun dispatchDirectTarget(target: HandoffTarget, action: String, deltaMs: Long?): Boolean {
        val act = action.lowercase()
        return when (target.protocol) {
            HandoffProtocol.FASERF_PEER -> {
                val cmd = when (act) {
                    "play" -> CastCommand.Play
                    "pause" -> CastCommand.Pause
                    "next" -> CastCommand.QueueNext
                    "previous", "prev" -> CastCommand.QueuePrev
                    // Let relative seek_delta & play_pause fall through to Hub/HA rather than seeking to 0 or forcing pause.
                    else -> return false
                }
                dispatcher.getOrCreateSender(target.id).sendCommand(cmd).isSuccess
            }
            HandoffProtocol.DLNA_UPNP -> when (act) {
                "play" -> dlnaBridge.play(target.id).ok
                "pause" -> dlnaBridge.pause(target.id).ok
                else -> false
            }
            HandoffProtocol.GOOGLE_CAST -> {
                val s = googleCastBridge.activeSession ?: return false
                when (act) {
                    "play" -> { s.play(); true }
                    "pause" -> { s.pause(); true }
                    else -> false
                }
            }
            else -> false
        }
    }

    private suspend fun dispatchHomeAssistant(entityId: String, action: String, key: String?): Boolean {
        if (!key.isNullOrBlank()) {
            val slug = entityId.substringAfter('.')
            return runCatching {
                haLiveRepo.callService("remote", "send_command", "remote.$slug", mapOf("command" to listOf(key)))
            }.getOrDefault(false)
        }
        val act = action.lowercase()
        val (service, extra) = when (act) {
            "play_pause", "toggle_play" -> "media_play_pause" to emptyMap<String, Any>()
            "play" -> "media_play" to emptyMap()
            "pause" -> "media_pause" to emptyMap()
            "stop" -> "media_stop" to emptyMap()
            "next" -> "media_next_track" to emptyMap()
            "previous", "prev" -> "media_previous_track" to emptyMap()
            "volume_up" -> "volume_up" to emptyMap()
            "volume_down" -> "volume_down" to emptyMap()
            "mute", "volume_mute" -> "volume_mute" to mapOf("is_volume_muted" to true)
            else -> return false
        }
        return runCatching {
            haLiveRepo.callService("media_player", service, entityId, extra)
        }.getOrDefault(false)
    }

    fun handleIncomingRemoteControl(event: ServerHandoffEvent.RemoteControlReceived, localDeviceId: String) {
        if (event.targetDeviceId.isNotBlank() && localDeviceId.isNotBlank() &&
            !event.targetDeviceId.equals(localDeviceId, ignoreCase = true)
        ) {
            return
        }
        if (!event.key.isNullOrBlank()) {
            val raw = JSONObject().put("key", event.key).put("source", "hub_ws").toString()
            HaMqttBridgeService.dispatchLocalRemoteCommand(raw)
            return
        }
        if (event.action.isNotBlank()) {
            val obj = JSONObject().put("action", event.action).put("source", "hub_ws")
            event.deltaMs?.let { obj.put("delta_ms", it) }
            event.positionMs?.let { obj.put("position_ms", it) }
            event.speed?.let { obj.put("speed", it.toDouble()) }
            event.volumeStep?.let { obj.put("volume_step", it) }
            if (!HaMqttBridgeService.dispatchLocalMediaCommand(obj.toString())) {
                dispatchHeadlessFallback(event)
            }
        }
    }

    private fun dispatchHeadlessFallback(event: ServerHandoffEvent.RemoteControlReceived) {
        val action = event.action.lowercase()
        val posMs = event.positionMs ?: 0L
        val deltaMs = event.deltaMs ?: 0L
        val spd = event.speed?.toFloat() ?: 1.0f
        when (action) {
            "play_pause", "toggle_play", "play", "pause", "next", "previous", "stop" -> {
                val cmd = if (action == "toggle_play") "play_pause" else action
                if (!InternalMediaCommandBridge.dispatch(cmd, posMs, deltaMs, spd)) {
                    LauncherNotificationListenerService.sendTransportCommand(context, cmd)
                }
            }
            "seek_delta" -> event.deltaMs?.let {
                if (!InternalMediaCommandBridge.dispatch("seek_delta", deltaMs = it)) {
                    LauncherNotificationListenerService.seekByDelta(context, it)
                }
            }
            "seek" -> event.positionMs?.let {
                if (!InternalMediaCommandBridge.dispatch("seek", positionMs = it)) {
                    LauncherNotificationListenerService.sendTransportCommand(context, "seek", it)
                }
            }
            "playback_speed" -> event.speed?.let {
                val f = it.toFloat()
                if (!InternalMediaCommandBridge.dispatch("playback_speed", speed = f)) {
                    LauncherNotificationListenerService.setPlaybackSpeed(context, f)
                }
            }
            "open_active_app" -> LauncherNotificationListenerService.openActiveApp(context)
            "volume_up", "volume_down", "mute" -> {
                val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
                val dir = when (action) {
                    "volume_up" -> android.media.AudioManager.ADJUST_RAISE
                    "volume_down" -> android.media.AudioManager.ADJUST_LOWER
                    else -> android.media.AudioManager.ADJUST_TOGGLE_MUTE
                }
                runCatching { am.adjustStreamVolume(android.media.AudioManager.STREAM_MUSIC, dir, android.media.AudioManager.FLAG_SHOW_UI) }
            }
        }
    }

    companion object {
        private const val TAG = "RemoteControlDisp"
    }
}
