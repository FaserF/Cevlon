// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import de.faserf.desktop.wellbeing.DesktopWellbeingCoordinator
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.SyncState
import de.faserf.notify.wellbeing.WellbeingKind
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

private const val TAG = "DesktopLifecycleWiring"
private val SYNC_JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

internal fun createDesktopWellbeingCoordinator(
    controller: DesktopAppController,
): DesktopWellbeingCoordinator = DesktopWellbeingCoordinator(
    hubUrlProvider = {
        val prefs = controller.state.value.preferences
        prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl }
    },
    hubTokenProvider = { controller.getSecret("launcher_bearer_token") },
    onEscalationOverlay = { env -> controller.recordNotification(env) },
)

internal fun DesktopAppController.startWave4Services() {
    wellbeing.start()
    autoBackup.start(
        scope = controllerScope,
        prefsProvider = { _state.value.preferences },
        tokenProvider = { getSecret("launcher_bearer_token") },
    )
    val cachedRev = offlineSyncVault.readSnapshot().optLong("revision", 0L)
    if (cachedRev > 0L) {
        DesktopLog.d(TAG) { "Loaded offline sync vault snapshot rev=$cachedRev" }
    }
    syncOfflineVault()
}

internal fun DesktopAppController.stopWave4Services() {
    autoBackup.stop()
    wellbeing.stop()
    DesktopNextMediaPreloader.reset()
}

internal fun DesktopAppController.syncOfflineVault() {
    val prefs = _state.value.preferences
    val base = prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl }.trim().trimEnd('/')
    if (base.isEmpty()) return
    controllerScope.launch {
        val token = getSecret("launcher_bearer_token").trim()
        if (token.isEmpty()) return@launch
        val res = offlineSyncVault.fullSync(
            fetchServerRevision = {
                getJson("$base/api/v1/sync/revision", token)?.optLong("revision", 0L) ?: 0L
            },
            pushOutbox = { ops -> pushOutboxOps("$base/api/v1/sync/outbox", token, ops) },
            fetchSnapshot = { getJson("$base/api/v1/sync/snapshot", token) ?: JSONObject() },
        )
        DesktopLog.d(TAG) { "Offline sync vault status=${res.status} rev=${res.revision} flushed=${res.flushedOps}" }
    }
}

private fun DesktopAppController.getJson(url: String, token: String): JSONObject? = runCatching {
    val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
    okHttpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) null
        else resp.body?.string()?.takeIf(String::isNotBlank)?.let(::JSONObject)
    }
}.getOrNull()

private fun DesktopAppController.pushOutboxOps(url: String, token: String, ops: JSONArray): List<String> = runCatching {
    val body = JSONObject().put("ops", ops).toString().toRequestBody(SYNC_JSON_MEDIA_TYPE)
    val req = Request.Builder().url(url).header("Authorization", "Bearer $token").post(body).build()
    okHttpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) return@use emptyList()
        val arr = resp.body?.string()?.takeIf(String::isNotBlank)?.let(::JSONObject)?.optJSONArray("acked")
            ?: return@use emptyList()
        (0 until arr.length()).mapNotNull { arr.optString(it).takeIf(String::isNotBlank) }
    }
}.getOrDefault(emptyList())

internal fun DesktopAppController.stepNextMediaPreload(current: ActivePlaybackState, pos: Double, dur: Double) {
    if (dur <= 0.0) return
    val nextTitle: String?
    val nextUrl: String?
    if (current.isAudioOnly) {
        val ms = musicController.state.value
        val nextTrack = if (ms.queue.size > 1) ms.queue.getOrNull((ms.queueIndex + 1) % ms.queue.size) else null
        nextTitle = nextTrack?.title
        nextUrl = nextTrack?.streamUrl
    } else {
        val nextVideo = videoController.state.value.queue.firstOrNull()
        nextTitle = nextVideo?.title
        nextUrl = null
    }
    val upNext = DesktopNextMediaPreloader.compute(
        positionSec = pos,
        durationSec = dur,
        hasNext = !nextTitle.isNullOrBlank(),
    )
    if (upNext.shouldPreload && !nextUrl.isNullOrBlank()) {
        DesktopNextMediaPreloader.warmUrl(nextUrl)
    }
    if (upNext.shouldShowUpNext && !nextTitle.isNullOrBlank()) {
        _state.update { s ->
            val pb = s.playback ?: return@update s
            s.copy(playback = pb.copy(nextEpisodeTitle = nextTitle, nextEpisodeCountdownSec = upNext.countdownSec))
        }
    }
}

fun DesktopAppController.toggleNotificationCenter(visible: Boolean) {
    _state.update { it.copy(showNotificationCenter = visible) }
}

fun DesktopAppController.recordNotification(envelope: NotificationEnvelope) {
    _state.update { s ->
        val filtered = s.notifications.filterNot { it.effectiveId == envelope.effectiveId }
        s.copy(notifications = (listOf(envelope) + filtered).take(100))
    }
}

fun DesktopAppController.dismissNotification(id: String) {
    val now = System.currentTimeMillis()
    _state.update { s ->
        s.copy(
            notifications = s.notifications.map { env ->
                if (env.effectiveId == id) env.copy(syncState = SyncState.DISMISSED_USER, dismissedAtMs = now) else env
            },
        )
    }
    offlineSyncVault.enqueueOutboxOp("notification_dismiss", JSONObject().put("id", id))
}

fun DesktopAppController.restoreNotification(id: String) {
    _state.update { s ->
        s.copy(
            notifications = s.notifications.map { env ->
                if (env.effectiveId == id) env.copy(syncState = SyncState.ACTIVE, dismissedAtMs = 0L) else env
            },
        )
    }
    offlineSyncVault.enqueueOutboxOp("notification_restore", JSONObject().put("id", id))
}

fun DesktopAppController.resumeSnoozedTopic(topic: String) {
    _state.update { s -> s.copy(snoozedTopics = s.snoozedTopics.filterNot { it.first == topic }) }
    offlineSyncVault.enqueueOutboxOp("notification_resume_snooze", JSONObject().put("topic", topic))
}

fun DesktopAppController.resolveNotificationReflex(id: String, approved: Boolean) {
    dismissNotification(id)
    offlineSyncVault.enqueueOutboxOp(
        if (approved) "notification_reflex_approve" else "notification_reflex_deny",
        JSONObject().put("id", id),
    )
    showToast(if (approved) "Approved action" else "Denied action")
}

fun DesktopAppController.sendNotificationDraft(id: String, draft: String) {
    dismissNotification(id)
    offlineSyncVault.enqueueOutboxOp("notification_send_draft", JSONObject().put("id", id).put("draft", draft))
    showToast("Reply queued")
}

internal fun resolveWellbeingKind(envelope: NotificationEnvelope): WellbeingKind? {
    val raw = envelope.id.removePrefix("wellbeing_")
    return WellbeingKind.entries.firstOrNull { it.wireName.equals(raw, ignoreCase = true) }
}
