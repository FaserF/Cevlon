// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import de.faserf.notify.EscalationSpec
import de.faserf.notify.EscalationTier
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.escalation.EscalationEngine
import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine
import de.faserf.notify.wellbeing.WellbeingReminderState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.time.LocalDate
import java.util.concurrent.TimeUnit

data class HubWellbeingHaContext(
    val isDarkOutside: Boolean? = null,
    val sunsetMinuteOfDay: Int? = null,
    val presenceHome: Boolean = true,
    val cinemaMode: Boolean = false,
    val inMeeting: Boolean = false,
    val suggestVentilation: Boolean = false,
    val haConnected: Boolean = false,
)

/**
 * Single unified Wellbeing & Reminder sync engine backed by `WellbeingReminderEngine`
 * and Hub `/api/v1/wellbeing/` v2 REST + SSE endpoints.
 */
class WellbeingReminderSync(
    private val baseUrlProvider: () -> String,
    private val authTokenProvider: () -> String,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val persistJson: ((String) -> Unit)? = null,
    private val loadJson: (() -> String?)? = null,
    private val isTv: Boolean = false,
    private val onRemoteDismissed: (() -> Unit)? = null,
) {
    private val platformWire: String = if (isTv) "tv" else "phone"
    private var lastInteractiveMs: Long = 0L

    private val _remoteConfig = MutableStateFlow<JSONObject?>(null)
    val remoteConfig: StateFlow<JSONObject?> = _remoteConfig.asStateFlow()
    private val _effectiveConfig = MutableStateFlow<JSONObject?>(null)
    val effectiveConfig: StateFlow<JSONObject?> = _effectiveConfig.asStateFlow()
    private val _haContext = MutableStateFlow(HubWellbeingHaContext())
    val haContext: StateFlow<HubWellbeingHaContext> = _haContext.asStateFlow()
    private val _todayScreenMinutes = MutableStateFlow(0)
    val todayScreenMinutes: StateFlow<Int> = _todayScreenMinutes.asStateFlow()
    private val _todaySummaryText = MutableStateFlow("")
    val todaySummaryText: StateFlow<String> = _todaySummaryText.asStateFlow()

    private val states = linkedMapOf(
        WellbeingKind.STAND_UP to WellbeingReminderState(WellbeingKind.STAND_UP, enabled = false, intervalMinutes = if (isTv) 120 else 60),
        WellbeingKind.EYE_CARE_20_20_20 to WellbeingReminderState(WellbeingKind.EYE_CARE_20_20_20, enabled = false, intervalMinutes = if (isTv) 90 else 30),
        WellbeingKind.HYDRATION_STRETCH to WellbeingReminderState(WellbeingKind.HYDRATION_STRETCH, enabled = false, intervalMinutes = if (isTv) 120 else 90),
        WellbeingKind.SHORTS_LIMIT to WellbeingReminderState(WellbeingKind.SHORTS_LIMIT, enabled = false, intervalMinutes = 30),
    )

    init {
        loadPersistedState()
    }

    fun tvEdgeDotEnabled(): Boolean =
        _effectiveConfig.value?.optBoolean("tv_edge_dot_enabled", false) ?: false

    fun resetActiveSession(nowMs: Long = System.currentTimeMillis()) {
        synchronized(states) {
            for ((kind, current) in states.toMap()) {
                states[kind] = current.copy(elapsedMinutes = 0, lastPromptMs = 0L, awaitingNaturalBreakSinceMs = 0L)
            }
            lastInteractiveMs = nowMs
        }
        persistState()
    }

    fun evaluateTick(
        deltaMinutes: Int,
        nowMs: Long,
        suppression: PresenceSuppression,
        isGerman: Boolean,
        canTrigger: () -> Boolean = { true },
    ): List<NotificationEnvelope> {
        val effSuppression = suppression.copy(
            dayKey = suppression.dayKey.ifBlank { LocalDate.now().toString() },
            waitForNaturalBreak = isTv,
        )
        val dueStates = mutableListOf<WellbeingReminderState>()
        val dueSnapshots = mutableListOf<Pair<WellbeingKind, WellbeingReminderState>>()
        var changed = false
        synchronized(states) {
            lastInteractiveMs = nowMs
            for ((kind, current) in states.toMap()) {
                val res = WellbeingReminderEngine.evaluateTick(current, deltaMinutes, nowMs, effSuppression, isGerman)
                if (res.triggeredEnvelope != null) {
                    dueSnapshots.add(kind to res.state)
                } else if (res.state != current) {
                    states[kind] = res.state
                    changed = true
                }
            }
            if (dueSnapshots.isNotEmpty()) {
                if (canTrigger()) {
                    for ((kind, nextState) in dueSnapshots) {
                        states[kind] = nextState
                        dueStates.add(nextState)
                        changed = true
                    }
                } else {
                    for ((kind, nextState) in dueSnapshots) {
                        val current = states[kind] ?: continue
                        val deferred = current.copy(elapsedMinutes = nextState.elapsedMinutes)
                        if (deferred != current) {
                            states[kind] = deferred
                            changed = true
                        }
                    }
                }
            }
        }
        if (changed) persistState()
        if (dueStates.isEmpty()) return emptyList()
        return listOf(WellbeingReminderEngine.buildUnifiedReminderEnvelope(dueStates, nowMs, isGerman))
    }

    fun acknowledgeMany(
        kinds: List<WellbeingKind>,
        minCooldownMinutes: Int = 0,
        nowMs: Long = System.currentTimeMillis(),
    ): List<WellbeingReminderState> {
        val out = synchronized(states) {
            kinds.distinct().mapNotNull { kind ->
                val cur = states[kind] ?: return@mapNotNull null
                WellbeingReminderEngine.acknowledgeBreak(cur, nowMs, minCooldownMinutes = minCooldownMinutes).also { states[kind] = it }
            }
        }
        if (out.isNotEmpty()) persistState()
        return out
    }

    fun snoozeMany(
        kinds: List<WellbeingKind>,
        snoozeMinutes: Int = 15,
        nowMs: Long = System.currentTimeMillis(),
    ): List<WellbeingReminderState> {
        val out = synchronized(states) {
            kinds.distinct().mapNotNull { kind ->
                val cur = states[kind] ?: return@mapNotNull null
                WellbeingReminderEngine.snoozeReminder(cur, nowMs, snoozeMinutes).also { states[kind] = it }
            }
        }
        if (out.isNotEmpty()) persistState()
        return out
    }

    fun acknowledge(kind: WellbeingKind, minCooldownMinutes: Int = 0, nowMs: Long = System.currentTimeMillis()): WellbeingReminderState? =
        acknowledgeMany(listOf(kind), minCooldownMinutes, nowMs).firstOrNull()

    fun snooze(kind: WellbeingKind, snoozeMinutes: Int = 15, nowMs: Long = System.currentTimeMillis()): WellbeingReminderState? =
        snoozeMany(listOf(kind), snoozeMinutes, nowMs).firstOrNull()

    fun applyRemoteSnapshotJson(snapshot: JSONObject, isAckOrSnoozeEvent: Boolean = false) {
        snapshot.optJSONObject("config")?.let { _remoteConfig.value = it }
        val eff = snapshot.optJSONObject("effective_config") ?: snapshot.optJSONObject("config")
        if (eff != null) _effectiveConfig.value = eff
        snapshot.optJSONObject("ha_context")?.let { hc ->
            _haContext.value = HubWellbeingHaContext(
                isDarkOutside = if (hc.has("is_dark_outside")) hc.optBoolean("is_dark_outside") else null,
                sunsetMinuteOfDay = if (hc.has("sunset_min") && !hc.isNull("sunset_min")) hc.optInt("sunset_min") else null,
                presenceHome = hc.optBoolean("presence_home", true),
                cinemaMode = hc.optBoolean("cinema_mode", false),
                inMeeting = hc.optBoolean("in_meeting", false),
                suggestVentilation = hc.optBoolean("suggest_ventilation", false),
                haConnected = hc.optBoolean("ha_connected", false),
            )
        }
        _todayScreenMinutes.value = snapshot.optDouble("total_screen_minutes", 0.0).toInt()
        snapshot.optJSONObject("by_platform")?.let { bp ->
            val parts = listOf("phone", "tv", "desktop", "web")
                .mapNotNull { p -> bp.optDouble(p, 0.0).toInt().takeIf { it > 0 }?.let { "$p: ${it}m" } }
            _todaySummaryText.value = parts.joinToString(" · ")
        }
        val remObj = snapshot.optJSONObject("reminders")
        val effRemCfg = eff?.optJSONObject("reminders")
        val masterEnabled = eff?.optBoolean("enabled", false) ?: false
        synchronized(states) {
            for ((kind, cur) in states.toMap()) {
                val rSnap = remObj?.optJSONObject(kind.wireName)
                val rCfg = effRemCfg?.optJSONObject(kind.wireName)
                val maxTierWire = rCfg?.optString("max_tier").orEmpty().uppercase()
                val maxTier = runCatching { EscalationTier.valueOf(maxTierWire) }.getOrNull()
                val snoozedUntilMs = rSnap?.optDouble("snoozed_until", 0.0)?.let { (it * 1000.0).toLong() }
                val ackedAtMs = rSnap?.optDouble("last_ack_at", 0.0)?.let { (it * 1000.0).toLong() }
                states[kind] = WellbeingReminderEngine.applyRemoteSync(
                    state = cur,
                    remoteEnabled = rCfg?.let { masterEnabled && it.optBoolean("enabled", false) },
                    remoteIntervalMin = rCfg?.optInt("interval_min")?.takeIf { it >= 1 },
                    remoteSnoozeMin = rCfg?.optInt("snooze_min")?.takeIf { it >= 1 },
                    remoteDailyCap = rCfg?.optInt("daily_cap")?.takeIf { it >= 0 },
                    remoteMaxTier = maxTier,
                    remoteEscalateOptIn = rCfg?.optBoolean("escalate_opt_in"),
                    remoteSnoozedUntilMs = snoozedUntilMs,
                    remoteAckedAtMs = ackedAtMs,
                    remoteActiveMinutes = rSnap?.optDouble("active_minutes")?.toInt(),
                )
            }
        }
        persistState()
        if (isAckOrSnoozeEvent) onRemoteDismissed?.invoke()
    }

    fun snapshotJson(): JSONObject = synchronized(states) {
        val arr = JSONArray()
        for (st in states.values) {
            arr.put(
                JSONObject()
                    .put("kind", st.kind.wireName)
                    .put("enabled", st.enabled)
                    .put("interval_min", st.intervalMinutes)
                    .put("elapsed_min", st.elapsedMinutes)
                    .put("snooze_min", st.snoozeMinutes)
                    .put("daily_cap", st.dailyCap)
                    .put("reminders_sent_today", st.remindersSentToday)
                    .put("day_key", st.dayKey)
                    .put("max_tier", st.maxTier.name)
                    .put("escalate_opt_in", st.escalateOptIn)
                    .put("last_break_ms", st.lastBreakMs)
                    .put("snooze_until_ms", st.snoozeUntilMs)
                    .put("last_prompt_ms", st.lastPromptMs)
                    .put("consecutive_done_count", st.consecutiveDoneCount)
                    .put("cooldown_until_ms", st.cooldownUntilMs)
                    .put("escalation", st.escalation.toJson()),
            )
        }
        JSONObject()
            .put("schema_version", 2)
            .put("last_interactive_ms", lastInteractiveMs)
            .put("reminders", arr)
    }

    private fun persistState() {
        persistJson?.let { writer -> runCatching { writer(snapshotJson().toString()) } }
    }

    private fun loadPersistedState() {
        val raw = loadJson?.invoke()?.takeIf(String::isNotBlank) ?: return
        runCatching {
            val root = JSONObject(raw)
            val isLegacyV1 = root.optInt("schema_version", 1) < 2
            val arr = root.optJSONArray("reminders") ?: return
            val persistedLastMs = root.optLong("last_interactive_ms", 0L).coerceAtLeast(0L)
            val standbyElapsed = persistedLastMs > 0L && (System.currentTimeMillis() - persistedLastMs) >= IDLE_RESET_MS
            synchronized(states) {
                lastInteractiveMs = if (standbyElapsed) 0L else persistedLastMs
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val kind = WellbeingKind.fromWire(obj.optString("kind")) ?: continue
                    val base = states[kind] ?: continue
                    val escObj = obj.optJSONObject("escalation")
                    val esc = if (escObj != null) EscalationSpec.fromJson(escObj) else EscalationEngine.initial(kind.defaultPreset)
                    val savedInterval = obj.optInt("interval_min", base.intervalMinutes).coerceAtLeast(1)
                    // Preserve user-configured intervals on v2; migrate legacy TV 20m spam once.
                    val interval = if (isLegacyV1 && isTv && kind == WellbeingKind.EYE_CARE_20_20_20 && savedInterval <= 30) 90 else savedInterval
                    val enabled = if (isLegacyV1 && isTv && kind == WellbeingKind.EYE_CARE_20_20_20 && savedInterval <= 30) false else obj.optBoolean("enabled", base.enabled)
                    val maxTier = runCatching { EscalationTier.valueOf(obj.optString("max_tier", "STANDARD").uppercase()) }.getOrDefault(EscalationTier.STANDARD)
                    states[kind] = base.copy(
                        enabled = enabled,
                        intervalMinutes = interval,
                        elapsedMinutes = if (standbyElapsed) 0 else obj.optInt("elapsed_min", 0).coerceAtLeast(0),
                        snoozeMinutes = obj.optInt("snooze_min", 15).coerceIn(5, 30),
                        dailyCap = obj.optInt("daily_cap", 4).coerceIn(0, 24),
                        remindersSentToday = obj.optInt("reminders_sent_today", 0).coerceAtLeast(0),
                        dayKey = obj.optString("day_key", ""),
                        maxTier = maxTier,
                        escalateOptIn = obj.optBoolean("escalate_opt_in", false),
                        lastBreakMs = obj.optLong("last_break_ms", 0L).coerceAtLeast(0L),
                        snoozeUntilMs = obj.optLong("snooze_until_ms", 0L).coerceAtLeast(0L),
                        lastPromptMs = if (standbyElapsed) 0L else obj.optLong("last_prompt_ms", 0L).coerceAtLeast(0L),
                        consecutiveDoneCount = obj.optInt("consecutive_done_count", 0).coerceAtLeast(0),
                        cooldownUntilMs = obj.optLong("cooldown_until_ms", 0L).coerceAtLeast(0L),
                        escalation = esc,
                    )
                }
            }
        }
    }

    suspend fun fetchRemoteState(): JSONObject? = requestJson("GET", "/api/v1/wellbeing/state?platform=$platformWire")?.also { applyRemoteSnapshotJson(it) }

    suspend fun sendHeartbeat(deviceId: String, activeMinutesDelta: Double, shortsMinutesDelta: Double = 0.0, suppressionCtx: JSONObject? = null): JSONObject? {
        val body = JSONObject().put("device_id", deviceId).put("platform", platformWire)
            .put("active_minutes_delta", activeMinutesDelta).put("shorts_minutes_delta", shortsMinutesDelta)
        if (suppressionCtx != null) body.put("suppression_context", suppressionCtx)
        return requestJson("POST", "/api/v1/wellbeing/heartbeat", body)?.also { applyRemoteSnapshotJson(it) }
    }

    suspend fun pushAcknowledge(kind: WellbeingKind, deviceId: String): JSONObject? =
        requestJson("POST", "/api/v1/wellbeing/ack", JSONObject().put("reminder_type", kind.wireName).put("device_id", deviceId).put("platform", platformWire))?.also { applyRemoteSnapshotJson(it) }

    suspend fun pushSnooze(kind: WellbeingKind, deviceId: String, minutes: Int = 15): JSONObject? =
        requestJson("POST", "/api/v1/wellbeing/snooze", JSONObject().put("reminder_type", kind.wireName).put("device_id", deviceId).put("platform", platformWire).put("minutes", minutes))?.also { applyRemoteSnapshotJson(it) }

    suspend fun patchConfig(patch: JSONObject): JSONObject? =
        requestJson("PATCH", "/api/v1/wellbeing/config", patch)?.also { applyRemoteSnapshotJson(it) }

    suspend fun applyPreset(preset: String): JSONObject? =
        requestJson("POST", "/api/v1/wellbeing/preset", JSONObject().put("preset", preset))?.also { applyRemoteSnapshotJson(it) }

    suspend fun toggleCinemaPause(active: Boolean? = null, minutes: Int = 120): JSONObject? {
        val body = JSONObject().put("minutes", minutes)
        if (active != null) body.put("active", active)
        return requestJson("POST", "/api/v1/wellbeing/cinema-pause", body)?.also { applyRemoteSnapshotJson(it) }
    }

    suspend fun resetAnalytics(): JSONObject? = requestJson("POST", "/api/v1/wellbeing/analytics/reset", JSONObject())

    suspend fun streamEventsOnce() = withContext(Dispatchers.IO) {
        val base = baseUrlProvider().trim().trimEnd('/')
        if (base.isEmpty()) return@withContext
        val sseClient = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val reqBuilder = Request.Builder().url("$base/api/v1/wellbeing/stream").header("Accept", "text/event-stream")
        val token = authTokenProvider().trim()
        if (token.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $token")
        runCatching {
            sseClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use
                val reader = BufferedReader(InputStreamReader(resp.body?.byteStream() ?: return@use, Charsets.UTF_8))
                var eventName = ""
                val dataBuf = StringBuilder()
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("event:") -> eventName = line.removePrefix("event:").trim()
                        line.startsWith("data:") -> dataBuf.append(line.removePrefix("data:").trim())
                        line.isBlank() && dataBuf.isNotEmpty() -> {
                            runCatching {
                                val obj = JSONObject(dataBuf.toString())
                                val isDismiss = eventName == "wellbeing.ack" || eventName == "wellbeing.snooze"
                                applyRemoteSnapshotJson(obj, isAckOrSnoozeEvent = isDismiss)
                            }
                            eventName = ""
                            dataBuf.setLength(0)
                        }
                    }
                }
            }
        }
    }

    private suspend fun requestJson(method: String, path: String, body: JSONObject? = null): JSONObject? =
        withContext(Dispatchers.IO) {
            val base = baseUrlProvider().trim().trimEnd('/')
            if (base.isEmpty()) return@withContext null
            val reqBuilder = Request.Builder().url("$base$path")
            val token = authTokenProvider().trim()
            if (token.isNotEmpty()) reqBuilder.header("Authorization", "Bearer $token")
            val reqBody = (body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA_TYPE)
            when (method) {
                "POST" -> reqBuilder.post(reqBody)
                "PATCH" -> reqBuilder.patch(reqBody)
                else -> reqBuilder.get()
            }
            runCatching {
                http.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) null else resp.body?.string()?.takeIf(String::isNotBlank)?.let(::JSONObject)
                }
            }.getOrNull()
        }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        const val IDLE_RESET_MS = 8L * 60_000L
    }
}
