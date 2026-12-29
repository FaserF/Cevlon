// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.HandoffDeviceCategory
import de.faserf.cast.handoff.HandoffProtocol
import de.faserf.cast.handoff.HandoffTarget
import de.faserf.cast.handoff.LiveActivityRecord
import de.faserf.cast.handoff.TogetherRoomState
import de.faserf.cast.handoff.UniversalHandoffPayload
import org.json.JSONArray
import org.json.JSONObject

/** Events decoded from `/api/ws/playback` matching the server-hub contract (#8). */
sealed interface ServerHandoffEvent {
    data class HandoffReceived(val raw: JSONObject) : ServerHandoffEvent
    data class ApprovalRequired(val approval: PendingWanApproval) : ServerHandoffEvent
    data class HandoffAck(
        val handoffId: String,
        val ok: Boolean,
        val message: String,
        val sourceDevice: String = "",
        val targetDevice: String = "",
    ) : ServerHandoffEvent
    data class PullRequest(
        val requesterDeviceId: String,
        val requesterName: String,
        val sourceDeviceId: String = "",
    ) : ServerHandoffEvent
    data class ActivitySnapshot(val entries: List<ContinuityEntry>) : ServerHandoffEvent
    data class LiveActivitiesUpdated(val activities: List<LiveActivityRecord>) : ServerHandoffEvent
    data class ClipboardSynced(val entry: ClipboardEntry) : ServerHandoffEvent
    data class ProximitySuggested(val suggestion: ProximitySuggestion) : ServerHandoffEvent
    data class TogetherSynced(val state: TogetherRoomState) : ServerHandoffEvent
    data class RemoteControlReceived(
        val targetDeviceId: String,
        val action: String,
        val key: String? = null,
        val deltaMs: Long? = null,
        val positionMs: Long? = null,
        val speed: Float? = null,
        val volumeStep: Int? = null,
    ) : ServerHandoffEvent
}

internal object ServerHandoffJsonParser {
    fun parseWsEvent(raw: String): ServerHandoffEvent? {
        val json = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val type = json.optString("type").ifBlank { json.optString("event") }.lowercase()
        val data = json.optJSONObject("data") ?: json.optJSONObject("payload") ?: json
        return when (type) {
            "handoff" -> ServerHandoffEvent.HandoffReceived(json.optJSONObject("handoff") ?: data)
            "handoff_approval_required" -> {
                val h = json.optJSONObject("handoff") ?: data
                val payloadObj = h.optJSONObject("payload")
                ServerHandoffEvent.ApprovalRequired(
                    PendingWanApproval(
                        handoffId = h.optString("handoff_id", h.optString("id")),
                        sourceDeviceName = h.optString("source_device", h.optString("source_device_name", h.optString("from_name", "Remote device"))),
                        title = payloadObj?.optString("title")?.takeIf { it.isNotBlank() }
                            ?: h.optString("title", "Incoming handoff"),
                        kind = payloadObj?.optString("kind")?.takeIf { it.isNotBlank() }
                            ?: h.optString("kind", "media"),
                        trustZone = h.optString("trust_zone", "remote_wan"),
                        remoteAddress = h.optString("remote_address"),
                    ),
                )
            }
            "handoff_ack" -> {
                val ackObj = json.optJSONObject("ack") ?: data
                ServerHandoffEvent.HandoffAck(
                    handoffId = json.optString("handoff_id", ackObj.optString("handoff_id", ackObj.optString("id"))),
                    ok = json.optString("status", ackObj.optString("status")) != "rejected" &&
                        json.optBoolean("ok", ackObj.optBoolean("ok", true)),
                    message = json.optString("message", ackObj.optString("message", ackObj.optString("status"))),
                    sourceDevice = json.optString("source_device", ackObj.optString("source_device")),
                    targetDevice = json.optString("target_device", ackObj.optString("target_device")),
                )
            }
            "pull_request" -> {
                val reqObj = json.optJSONObject("request") ?: data
                ServerHandoffEvent.PullRequest(
                    requesterDeviceId = reqObj.optString("requester_device_id", reqObj.optString("from_device_id", json.optString("requester_device_id"))),
                    requesterName = reqObj.optString("requester_device_name", reqObj.optString("from_name", json.optString("requester_device_name", "Peer"))),
                    sourceDeviceId = reqObj.optString("source_device_id", json.optString("source_device_id")),
                )
            }
            "activity_snapshot" -> ServerHandoffEvent.ActivitySnapshot(
                parseContinuityList(json.optJSONArray("devices") ?: data.optJSONArray("activities") ?: data.optJSONArray("items")),
            )
            "live_activities" -> ServerHandoffEvent.LiveActivitiesUpdated(
                parseLiveActivities(json.optJSONArray("activities") ?: data.optJSONArray("items")),
            )
            "clipboard_sync" -> parseClipboardEntry(json.optJSONObject("entry") ?: data)?.let { ServerHandoffEvent.ClipboardSynced(it) }
            "proximity_suggestion" -> {
                val s = json.optJSONObject("suggestion") ?: data
                ServerHandoffEvent.ProximitySuggested(
                    ProximitySuggestion(
                        id = s.optString("id", "prox-${System.currentTimeMillis()}"),
                        room = s.optString("room"),
                        targetId = s.optString("target_id", s.optString("primary_target_id")),
                        targetName = s.optString("target_name", s.optString("room", "Nearby device")),
                        reason = s.optString("reason", "Detected nearby"),
                        autoSwitchEnabled = s.optBoolean("auto_switch", false),
                        confidence = s.optDouble("confidence", 0.8).toFloat(),
                    ),
                )
            }
            "together_sync" -> parseTogetherState(json.optJSONObject("room") ?: data)?.let { ServerHandoffEvent.TogetherSynced(it) }
            "remote_control" -> ServerHandoffEvent.RemoteControlReceived(
                targetDeviceId = data.optString("target_device", data.optString("target_id")).trim(),
                action = data.optString("action").trim(),
                key = data.optString("key").trim().takeIf { it.isNotEmpty() },
                deltaMs = if (data.has("delta_ms") && !data.isNull("delta_ms")) data.optLong("delta_ms") else null,
                positionMs = if (data.has("position_ms") && !data.isNull("position_ms")) data.optLong("position_ms") else null,
                speed = if (data.has("speed") && !data.isNull("speed")) data.optDouble("speed").toFloat() else null,
                volumeStep = if (data.has("volume_step") && !data.isNull("volume_step")) data.optInt("volume_step") else null,
            )
            else -> null
        }
    }

    /**
     * Decodes a `handoff` WebSocket frame into `(handoffId, sourceDeviceId, targetDeviceId, payload)`.
     */
    fun parseIncomingHandoffPayload(raw: JSONObject): IncomingHandoffFrame {
        val nested = raw.optJSONObject("payload") ?: raw
        val handoffId = raw.optString("handoff_id", raw.optString("id"))
        val sourceDeviceId = raw.optString("source_device", raw.optString("source_device_id"))
        val targetDeviceId = raw.optString("target_device", raw.optString("target_id"))
        val kindRaw = nested.optString("kind").ifBlank { raw.optString("kind") }.lowercase()
        val appId = nested.optString("virtual_app_id").ifBlank { raw.optString("virtual_app_id") }
        val resolvedKind = when (kindRaw) {
            "video_cinema", "cinema_video", "cinema", "movie", "episode" -> HandoffContentKind.CINEMA_VIDEO
            "video_youtube", "youtube", "video" -> HandoffContentKind.VIDEO_YOUTUBE
            "live_tv" -> HandoffContentKind.LIVE_TV
            "web_url" -> HandoffContentKind.WEB_URL
            else -> HandoffContentKind.MUSIC_AUDIO
        }
        val trackIdsArr = nested.optJSONArray("track_ids")
        val trackIds = buildList {
            if (trackIdsArr != null) {
                for (i in 0 until trackIdsArr.length()) {
                    trackIdsArr.optString(i).takeIf { it.isNotBlank() }?.let(::add)
                }
            }
        }
        val payload = UniversalHandoffPayload(
            kind = resolvedKind,
            title = nested.optString("title").ifBlank { raw.optString("title") },
            subtitle = nested.optString("subtitle").ifBlank { nested.optString("artist") },
            streamUrl = nested.optString("stream_url"),
            itemId = nested.optString("item_id").takeIf { it.isNotBlank() },
            videoId = nested.optString("video_id").takeIf { it.isNotBlank() },
            artworkUrl = nested.optString("artwork_url"),
            positionMs = nested.optLong("position_ms", raw.optLong("position_ms", 0L)).coerceAtLeast(0L),
            durationMs = nested.optLong("duration_ms", 0L).coerceAtLeast(0L),
            isPlaying = nested.optBoolean("is_playing", true),
            trackIds = trackIds,
            startIndex = nested.optInt("start_index", 0).coerceAtLeast(0),
            shuffle = nested.optBoolean("shuffle", false),
            repeatMode = nested.optString("repeat_mode").takeIf { it.isNotBlank() },
            provider = nested.optString("provider").takeIf { it.isNotBlank() },
            tracksMetaJson = nested.optString("tracks_meta_json").takeIf { it.isNotBlank() },
            togetherRoomId = nested.optString("together_room_id").takeIf { it.isNotBlank() },
            webUrl = nested.optString("web_url").takeIf { it.isNotBlank() },
            pullFromDeviceId = sourceDeviceId.takeIf { it.isNotBlank() },
        )
        val isVirtualApp = appId.isNotBlank() && (kindRaw.isBlank() || kindRaw == "virtual_app")
        return IncomingHandoffFrame(
            handoffId = handoffId,
            sourceDeviceId = sourceDeviceId,
            targetDeviceId = targetDeviceId,
            isVirtualApp = isVirtualApp,
            virtualAppId = appId,
            virtualAppRoute = nested.optString("virtual_app_route").takeIf { it.isNotBlank() },
            virtualAppStateJson = nested.optString("virtual_app_state_json").takeIf { it.isNotBlank() },
            sourceDeviceName = raw.optString("source_device_name"),
            payload = payload,
        )
    }

    data class IncomingHandoffFrame(
        val handoffId: String,
        val sourceDeviceId: String,
        val targetDeviceId: String,
        val isVirtualApp: Boolean,
        val virtualAppId: String,
        val virtualAppRoute: String?,
        val virtualAppStateJson: String?,
        val sourceDeviceName: String,
        val payload: de.faserf.cast.handoff.UniversalHandoffPayload,
    )

    fun parseTargets(array: JSONArray?): List<HandoffTarget> {
        if (array == null) return emptyList()
        val out = mutableListOf<HandoffTarget>()
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val groupName = o.optString("name")
            val groupRoom = o.optString("room").ifBlank { o.optString("room_name") }.takeIf { it.isNotBlank() }
            val groupModel = o.optString("model", o.optString("model_name")).takeIf { it.isNotBlank() }
            val groupCat = parseCategory(o.optString("device_type", o.optString("category")))
            val groupActive = o.optString("active_state").equals("playing", ignoreCase = true) || o.optBoolean("is_active_output", false)
            val routes = o.optJSONArray("routes")
            if (routes != null && routes.length() > 0) {
                for (r in 0 until routes.length()) {
                    val route = routes.optJSONObject(r) ?: continue
                    val targetId = route.optString("target_id")
                    if (targetId.isBlank()) continue
                    val proto = parseProtocol(route.optString("protocol", o.optString("preferred_protocol")))
                    out.add(
                        HandoffTarget(
                            id = targetId,
                            name = groupName.ifBlank { targetId },
                            protocol = proto,
                            category = groupCat,
                            host = route.optString("host").ifBlank { o.optString("host") }.takeIf { it.isNotBlank() },
                            port = route.optInt("port", 0).takeIf { it > 0 },
                            supportsAudio = route.optBoolean("supports_audio", o.optBoolean("supports_audio", true)),
                            supportsVideo = route.optBoolean("supports_video", o.optBoolean("supports_video", groupCat != HandoffDeviceCategory.SPEAKER && groupCat != HandoffDeviceCategory.SPEAKER_GROUP)),
                            haEntityId = route.optString("entity_id", route.optString("ha_entity_id")).takeIf { it.isNotBlank() },
                            modelName = groupModel,
                            isPaired = !route.optBoolean("requires_pairing", false),
                            isActiveOutput = groupActive,
                            roomName = groupRoom,
                            isOnline = route.optBoolean("online", o.optBoolean("online", true)),
                        ),
                    )
                }
                continue
            }
            val id = o.optString("preferred_target_id").ifBlank { o.optString("target_id") }.ifBlank { o.optString("id") }
            if (id.isBlank()) continue
            val proto = parseProtocol(o.optString("preferred_protocol", o.optString("protocol")))
            out.add(
                HandoffTarget(
                    id = id,
                    name = groupName.ifBlank { id },
                    protocol = proto,
                    category = groupCat,
                    host = o.optString("host").takeIf { it.isNotBlank() },
                    port = o.optInt("port", 0).takeIf { it > 0 },
                    supportsAudio = o.optBoolean("supports_audio", true),
                    supportsVideo = o.optBoolean("supports_video", groupCat != HandoffDeviceCategory.SPEAKER && groupCat != HandoffDeviceCategory.SPEAKER_GROUP),
                    haEntityId = o.optString("entity_id", o.optString("ha_entity_id")).takeIf { it.isNotBlank() },
                    modelName = groupModel,
                    isPaired = o.optBoolean("is_paired", proto == HandoffProtocol.SERVER_RELAY),
                    isActiveOutput = groupActive,
                    roomName = groupRoom,
                    isOnline = o.optBoolean("online", o.optBoolean("is_online", true)),
                ),
            )
        }
        return out
    }

    fun parseClipboardEntry(o: JSONObject): ClipboardEntry? {
        val text = o.optString("content").ifBlank { o.optString("text") }
        val fileUrl = o.optString("download_url").ifBlank { o.optString("file_url") }.takeIf { it.isNotBlank() }
        if (text.isBlank() && fileUrl == null) return null
        return ClipboardEntry(
            entryId = o.optString("entry_id", o.optString("id", "cb-${System.currentTimeMillis()}")),
            text = text,
            kind = o.optString("kind", if (fileUrl != null) "file" else "text"),
            sourceDevice = o.optString("source_device_id", o.optString("source_device", o.optString("device_name"))),
            timestampMs = o.optLong("created_ts_ms", o.optLong("timestamp_ms", System.currentTimeMillis())),
            fileUrl = fileUrl,
            fileName = o.optString("file_name").takeIf { it.isNotBlank() },
        )
    }

    fun parseClipboardList(arr: JSONArray?): List<ClipboardEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                parseClipboardEntry(o)?.let(::add)
            }
        }
    }

    fun parseLiveActivities(arr: JSONArray?): List<LiveActivityRecord> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val stateRaw = o.optString("state", "").trim().lowercase()
                val active = o.optBoolean("active", true) &&
                    stateRaw !in setOf("idle", "stopped", "dismissed", "off", "standby")
                val title = o.optString("title").trim()
                if (!active || title.isEmpty()) continue
                val deviceId = o.optString("device_id").ifBlank { o.optString("source_device_id") }.trim()
                if (deviceId.isEmpty()) continue
                val rawDeviceName = o.optString("device_name").trim()
                val deviceName = rawDeviceName.takeIf { it.isNotBlank() && !it.equals("Device", ignoreCase = true) }.orEmpty()
                val isPlaying = if (o.has("is_playing") && !o.isNull("is_playing")) {
                    o.optBoolean("is_playing", false)
                } else {
                    stateRaw == "playing"
                }
                val kind = runCatching {
                    HandoffContentKind.valueOf(o.optString("kind", "MUSIC_AUDIO").uppercase())
                }.getOrDefault(HandoffContentKind.MUSIC_AUDIO)
                val updatedAtMs = o.optLong("updated_ts_ms", o.optLong("updated_at_ms", 0L))
                add(
                    LiveActivityRecord(
                        activityId = o.optString("activity_id", o.optString("id", "act-$i")),
                        deviceId = deviceId,
                        deviceName = deviceName,
                        kind = kind,
                        title = title,
                        subtitle = o.optString("subtitle"),
                        artworkUrl = o.optString("artwork_url").takeIf { it.isNotBlank() },
                        roomName = o.optString("room").takeIf { it.isNotBlank() },
                        isPlaying = isPlaying,
                        positionMs = o.optLong("position_ms", 0L).coerceAtLeast(0L),
                        durationMs = o.optLong("duration_ms", 0L).coerceAtLeast(0L),
                        updatedAtMs = updatedAtMs,
                        canPull = o.optBoolean("can_pull", true),
                        deviceType = o.optString("device_type").trim().lowercase(),
                        appId = o.optString("app_id").trim(),
                        appLabel = o.optString("app_label").trim(),
                        active = true,
                    ),
                )
            }
        }
    }

    fun parseContinuityList(arr: JSONArray?): List<ContinuityEntry> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    ContinuityEntry(
                        deviceId = o.optString("device_id"),
                        deviceName = o.optString("device_name", "Device"),
                        appId = o.optString("active_app", o.optString("app_id", "home")),
                        title = o.optString("title", o.optString("active_app", "Active")),
                        stateJson = o.optString("active_state").takeIf { it.isNotBlank() },
                        roomName = o.optString("room").takeIf { it.isNotBlank() },
                        updatedAtMs = o.optLong("updated_at_ms", System.currentTimeMillis()),
                    ),
                )
            }
        }
    }

    fun parseTogetherState(o: JSONObject): TogetherRoomState? {
        val roomId = o.optString("room_id", o.optString("id")).ifBlank { return null }
        val participantsArr = o.optJSONArray("participants")
        val participants = buildList {
            if (participantsArr != null) {
                for (i in 0 until participantsArr.length()) {
                    add(participantsArr.optString(i))
                }
            }
        }
        return TogetherRoomState(
            roomId = roomId,
            mediaKind = o.optString("media_kind", "video"),
            itemId = o.optString("item_id"),
            hostDeviceId = o.optString("host_device_id"),
            title = o.optString("title"),
            positionMs = o.optLong("position_ms", 0L),
            isPlaying = o.optBoolean("is_playing", false),
            participants = participants,
            updatedAtMs = o.optLong("updated_at_ms", System.currentTimeMillis()),
            serverTimestampMs = o.optLong("server_timestamp_ms", System.currentTimeMillis()),
        )
    }

    private fun parseProtocol(raw: String): HandoffProtocol = when (raw.trim().lowercase()) {
        "faserf_peer", "peer" -> HandoffProtocol.FASERF_PEER
        "google_cast", "chromecast", "cast" -> HandoffProtocol.GOOGLE_CAST
        "matter_casting", "matter" -> HandoffProtocol.MATTER_CASTING
        "airplay_2", "airplay", "airplay2" -> HandoffProtocol.AIRPLAY_2
        "dlna_upnp", "dlna", "upnp" -> HandoffProtocol.DLNA_UPNP
        "home_assistant", "ha" -> HandoffProtocol.HOME_ASSISTANT
        else -> HandoffProtocol.SERVER_RELAY
    }

    private fun parseCategory(raw: String): HandoffDeviceCategory = when (raw.trim().lowercase()) {
        "speaker_group", "group" -> HandoffDeviceCategory.SPEAKER_GROUP
        "speaker", "audio" -> HandoffDeviceCategory.SPEAKER
        "desktop", "pc", "windows" -> HandoffDeviceCategory.DESKTOP
        "phone_tablet", "phone", "tablet", "mobile" -> HandoffDeviceCategory.PHONE_TABLET
        else -> HandoffDeviceCategory.TV_DISPLAY
    }
}
