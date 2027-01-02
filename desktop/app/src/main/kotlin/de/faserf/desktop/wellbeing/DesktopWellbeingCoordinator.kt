// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.wellbeing

import de.faserf.desktop.windows.LauncherWindowsSupport
import de.faserf.notify.NotificationEnvelope
import de.faserf.notify.NotificationSurfacePlatform
import de.faserf.notify.NotificationSurfacePolicy
import de.faserf.notify.eyecare.CircadianTargetState
import de.faserf.notify.eyecare.EyeCareConfig
import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine
import de.faserf.notify.wellbeing.WellbeingReminderState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.time.LocalDate
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * OS-aware Desktop Wellbeing & Eye Care Coordinator:
 * - Real Win32/Linux idle & fullscreen/game/presentation suppression via [DesktopOsActivityMonitor].
 * - Built-in Windows Night Light + Compose tint via [DesktopEyeCareDriver] (no Win32 gamma ramp).
 * - Single calm-first [WellbeingReminderEngine] across all 4 reminder kinds synced to Hub v2 REST/SSE.
 */
class DesktopWellbeingCoordinator(
    private val hubUrlProvider: () -> String = { "" },
    private val hubTokenProvider: () -> String = { "" },
    private val isUserIdleProvider: (() -> Boolean)? = null,
    private val deviceId: String = "windows-desktop",
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build(),
    private val onEscalationOverlay: (NotificationEnvelope) -> Unit = {},
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activityMonitor = DesktopOsActivityMonitor()
    val eyeCareDriver = DesktopEyeCareDriver()

    private var tickJob: Job? = null
    private var sseJob: Job? = null
    private var shutdownHook: Thread? = null

    private val states = linkedMapOf(
        WellbeingKind.STAND_UP to WellbeingReminderState(WellbeingKind.STAND_UP, enabled = false, intervalMinutes = 60),
        WellbeingKind.EYE_CARE_20_20_20 to WellbeingReminderState(WellbeingKind.EYE_CARE_20_20_20, enabled = false, intervalMinutes = 30),
        WellbeingKind.HYDRATION_STRETCH to WellbeingReminderState(WellbeingKind.HYDRATION_STRETCH, enabled = false, intervalMinutes = 90),
        WellbeingKind.SHORTS_LIMIT to WellbeingReminderState(WellbeingKind.SHORTS_LIMIT, enabled = false, intervalMinutes = 30),
    )

    private val _activePrompt = MutableStateFlow<NotificationEnvelope?>(null)
    val activePrompt: StateFlow<NotificationEnvelope?> = _activePrompt.asStateFlow()
    private val _remoteSnapshot = MutableStateFlow<JSONObject?>(null)
    val remoteSnapshot: StateFlow<JSONObject?> = _remoteSnapshot.asStateFlow()
    private val _eyeCareConfig = MutableStateFlow(EyeCareConfig())
    val eyeCareConfig: StateFlow<EyeCareConfig> = _eyeCareConfig.asStateFlow()

    val eyeCareTargetState: StateFlow<CircadianTargetState> get() = eyeCareDriver.targetState
    val eyeCareBackendStatus: StateFlow<DesktopEyeCareBackendStatus> get() = eyeCareDriver.status

    @Volatile
    private var sunsetMin: Int? = null
    @Volatile
    private var isDarkOutside: Boolean? = null
    @Volatile
    private var authBackoffUntilMs: Long = 0L
    @Volatile
    private var lastBackoffToken: String = ""

    internal fun canCallAuthenticatedHub(baseUrl: String, token: String, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (baseUrl.isBlank() || token.isBlank()) return false
        if (token != lastBackoffToken) {
            lastBackoffToken = token
            authBackoffUntilMs = 0L
        }
        return nowMs >= authBackoffUntilMs
    }

    internal fun recordHubAuthStatus(code: Int, token: String, nowMs: Long = System.currentTimeMillis()) {
        if (code == 401 || code == 403) {
            authBackoffUntilMs = nowMs + AUTH_BACKOFF_MS
            lastBackoffToken = token
        } else if (code in 200..299) {
            authBackoffUntilMs = 0L
        }
    }

    fun start(tickMinutes: Int = 1) {
        if (tickJob?.isActive == true) return
        if (shutdownHook == null) {
            shutdownHook = Thread({ eyeCareDriver.restoreOsNightLight() }, "cevlon-eyecare-restore")
            runCatching { Runtime.getRuntime().addShutdownHook(shutdownHook!!) }
        }
        tickJob = scope.launch {
            while (isActive) {
                evaluateTick(deltaMinutes = tickMinutes)
                delay(tickMinutes.coerceAtLeast(1) * 60_000L)
            }
        }
        sseJob = scope.launch {
            while (isActive) {
                fetchRemoteState()
                streamEventsOnce()
                delay(15_000L)
            }
        }
    }

    fun stop() {
        tickJob?.cancel()
        sseJob?.cancel()
        tickJob = null
        sseJob = null
        eyeCareDriver.restoreOsNightLight()
    }

    fun evaluateTick(
        deltaMinutes: Int = 1,
        nowMs: Long = System.currentTimeMillis(),
        cinemaPlaying: Boolean = false,
        inCall: Boolean = false,
    ): List<NotificationEnvelope> {
        val sample = activityMonitor.sample(nowMs)
        val idle = isUserIdleProvider?.invoke() ?: sample.isIdle
        val cfg = _eyeCareConfig.value
        val eyeState = eyeCareDriver.evaluateAndApply(cfg, sunsetMinuteOfDay = sunsetMin, isDarkOutside = isDarkOutside, nowMs = nowMs)
        val suppression = PresenceSuppression(
            cinema = cinemaPlaying || eyeState.cinemaPaused,
            inCall = inCall || sample.isPresentationOrDnd,
            away = idle,
            fullscreenGame = sample.isFullscreenOrGame,
            dayKey = LocalDate.now().toString(),
        )
        if (!idle) {
            scope.launch {
                val ctx = JSONObject().put("cinema_mode", suppression.cinema).put("fullscreen_game", suppression.fullscreenGame)
                postJson("/api/v1/wellbeing/heartbeat", JSONObject().put("device_id", deviceId).put("platform", "desktop").put("active_minutes_delta", deltaMinutes).put("suppression_context", ctx))
            }
        }
        val isGerman = Locale.getDefault().language.equals("de", ignoreCase = true)
        val fired = mutableListOf<NotificationEnvelope>()
        synchronized(states) {
            for ((kind, current) in states.toMap()) {
                val res = WellbeingReminderEngine.evaluateTick(current, deltaMinutes, nowMs, suppression, isGerman)
                states[kind] = res.state
                res.triggeredEnvelope?.let { env ->
                    fired.add(env)
                    dispatchReminder(env)
                }
            }
        }
        return fired
    }

    fun acknowledge(kind: WellbeingKind, nowMs: Long = System.currentTimeMillis()) {
        synchronized(states) { states[kind]?.let { states[kind] = WellbeingReminderEngine.acknowledgeBreak(it, nowMs) } }
        if (_activePrompt.value?.id?.contains(kind.wireName) == true) _activePrompt.value = null
        scope.launch {
            postJson("/api/v1/wellbeing/ack", JSONObject().put("reminder_type", kind.wireName).put("device_id", deviceId).put("platform", "desktop"))
        }
    }

    fun snooze(kind: WellbeingKind, minutes: Int = 15, nowMs: Long = System.currentTimeMillis()) {
        synchronized(states) { states[kind]?.let { states[kind] = WellbeingReminderEngine.snoozeReminder(it, nowMs, minutes) } }
        if (_activePrompt.value?.id?.contains(kind.wireName) == true) _activePrompt.value = null
        scope.launch {
            postJson("/api/v1/wellbeing/snooze", JSONObject().put("reminder_type", kind.wireName).put("device_id", deviceId).put("platform", "desktop").put("minutes", minutes))
        }
    }

    fun applyPreset(preset: String) {
        scope.launch { postJson("/api/v1/wellbeing/preset", JSONObject().put("preset", preset))?.let(::applySnapshot) }
    }

    fun toggleCinemaPause(active: Boolean? = null, minutes: Int = 120) {
        val body = JSONObject().put("minutes", minutes)
        if (active != null) body.put("active", active)
        scope.launch { postJson("/api/v1/wellbeing/cinema-pause", body)?.let(::applySnapshot) }
    }

    fun patchConfig(patch: JSONObject) {
        scope.launch { requestJson("PATCH", "/api/v1/wellbeing/config", patch)?.let(::applySnapshot) }
    }

    fun resetAnalytics() {
        scope.launch { postJson("/api/v1/wellbeing/analytics/reset", JSONObject()) }
    }

    fun fetchRemoteState() {
        requestJson("GET", "/api/v1/wellbeing/state?platform=desktop")?.let(::applySnapshot)
    }

    internal fun applySnapshot(snapshot: JSONObject, isAckOrSnooze: Boolean = false) {
        _remoteSnapshot.value = snapshot
        val eff = snapshot.optJSONObject("effective_config") ?: snapshot.optJSONObject("config") ?: return
        val circ = eff.optJSONObject("circadian")
        if (circ != null) {
            _eyeCareConfig.value = EyeCareConfig(
                enabled = eff.optBoolean("enabled", false) && circ.optBoolean("enabled", false),
                profile = circ.optString("profile", EyeCareConfig.PROFILE_CIRCADIAN_3STAGE),
                cinemaPauseUntilMs = circ.optLong("cinema_pause_until_ms", 0L),
                windDownEnabled = circ.optBoolean("wind_down_grayscale", false),
                readingComfortEnabled = circ.optBoolean("reading_comfort", false),
                scheduleMode = circ.optString("schedule_mode", EyeCareConfig.SCHEDULE_HA_SUN),
                eveningKelvin = circ.optInt("evening_kelvin", 3800),
                nightKelvin = circ.optInt("night_kelvin", 3000),
                windDownKelvin = circ.optInt("wind_down_kelvin", 2400),
                nightDimFraction = (circ.optInt("night_dim_pct", 12) / 100f).coerceIn(0f, 0.55f),
                transitionMinutes = circ.optInt("transition_minutes", 20),
            )
        }
        snapshot.optJSONObject("ha_context")?.let { hc ->
            sunsetMin = if (hc.has("sunset_min") && !hc.isNull("sunset_min")) hc.optInt("sunset_min") else null
            isDarkOutside = if (hc.has("is_dark_outside")) hc.optBoolean("is_dark_outside") else null
        }
        val master = eff.optBoolean("enabled", false)
        val remSnap = snapshot.optJSONObject("reminders")
        val remCfg = eff.optJSONObject("reminders")
        synchronized(states) {
            for ((kind, cur) in states.toMap()) {
                val rC = remCfg?.optJSONObject(kind.wireName)
                val rS = remSnap?.optJSONObject(kind.wireName)
                states[kind] = WellbeingReminderEngine.applyRemoteSync(
                    cur,
                    remoteEnabled = rC?.let { master && it.optBoolean("enabled", false) },
                    remoteIntervalMin = rC?.optInt("interval_min")?.takeIf { it >= 1 },
                    remoteSnoozeMin = rC?.optInt("snooze_min")?.takeIf { it >= 1 },
                    remoteDailyCap = rC?.optInt("daily_cap")?.takeIf { it >= 0 },
                    remoteEscalateOptIn = rC?.optBoolean("escalate_opt_in"),
                    remoteSnoozedUntilMs = rS?.optDouble("snoozed_until", 0.0)?.let { (it * 1000.0).toLong() },
                    remoteAckedAtMs = rS?.optDouble("last_ack_at", 0.0)?.let { (it * 1000.0).toLong() },
                    remoteActiveMinutes = rS?.optDouble("active_minutes")?.toInt(),
                )
            }
        }
        if (isAckOrSnooze) _activePrompt.value = null
        eyeCareDriver.evaluateAndApply(_eyeCareConfig.value, sunsetMinuteOfDay = sunsetMin, isDarkOutside = isDarkOutside)
    }

    private fun dispatchReminder(env: NotificationEnvelope) {
        val nativeDelivered = LauncherWindowsSupport.showNotificationEnvelope(env)
        val isCritical = env.escalation?.requireAck == true || (env.escalation?.holdToDismissMs ?: 0L) > 0L
        if (shouldShowDesktopOverlay(nativeDelivered = nativeDelivered, isCritical = isCritical)) {
            _activePrompt.value = env
            onEscalationOverlay(env)
        }
    }

    private fun streamEventsOnce() {
        val base = hubUrlProvider().trim().trimEnd('/')
        val token = hubTokenProvider().trim()
        if (!canCallAuthenticatedHub(base, token)) return
        val sseClient = http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).build()
        val reqBuilder = Request.Builder().url("$base/api/v1/wellbeing/stream").header("Accept", "text/event-stream")
        reqBuilder.header("Authorization", "Bearer $token")
        runCatching {
            sseClient.newCall(reqBuilder.build()).execute().use { resp ->
                recordHubAuthStatus(resp.code, token)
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
                            runCatching { applySnapshot(JSONObject(dataBuf.toString()), eventName == "wellbeing.ack" || eventName == "wellbeing.snooze") }
                            eventName = ""
                            dataBuf.setLength(0)
                        }
                    }
                }
            }
        }
    }

    private fun postJson(path: String, body: JSONObject): JSONObject? = requestJson("POST", path, body)

    private fun requestJson(method: String, path: String, body: JSONObject? = null): JSONObject? {
        val base = hubUrlProvider().trim().trimEnd('/')
        val token = hubTokenProvider().trim()
        if (!canCallAuthenticatedHub(base, token)) return null
        val builder = Request.Builder().url("$base$path")
        builder.header("Authorization", "Bearer $token")
        val reqBody = (body ?: JSONObject()).toString().toRequestBody(JSON_MEDIA_TYPE)
        when (method) {
            "POST" -> builder.post(reqBody)
            "PATCH" -> builder.patch(reqBody)
            else -> builder.get()
        }
        return runCatching {
            http.newCall(builder.build()).execute().use { resp ->
                recordHubAuthStatus(resp.code, token)
                if (!resp.isSuccessful) null else resp.body?.string()?.takeIf(String::isNotBlank)?.let(::JSONObject)
            }
        }.getOrNull()
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        internal const val AUTH_BACKOFF_MS = 5 * 60_000L

        fun shouldShowDesktopOverlay(nativeDelivered: Boolean, isCritical: Boolean): Boolean =
            NotificationSurfacePolicy.shouldUseCustomOverlay(
                platform = NotificationSurfacePlatform.WINDOWS_DESKTOP,
                nativeDelivered = nativeDelivered,
                isCriticalEscalation = isCritical,
            )
    }
}
