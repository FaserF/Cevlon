// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.dnd

import de.faserf.desktop.DesktopLog
import de.faserf.desktop.windows.WindowsToastBridge
import de.faserf.mesh.ContinuityFocusMerger
import de.faserf.mesh.ContinuityFocusPacket
import de.faserf.notify.focus.FocusDndConfig
import de.faserf.notify.focus.FocusDndEngine
import de.faserf.notify.focus.FocusDndOverride
import de.faserf.notify.focus.FocusDndStatus
import de.faserf.notify.focus.FocusMode
import de.faserf.notify.focus.RepeatUrgencyGate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Desktop coordinator consuming centralized `notify-core` [FocusDndEngine] and
 * `device-mesh-core` [ContinuityFocusPacket] to sync Focus/DND across Windows, Linux,
 * Android, and Web Hub with Focus Assist / GNOME DND awareness.
 */
class DesktopDndCoordinator(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build(),
    private val hubBaseUrlProvider: () -> String,
    private val hubTokenProvider: () -> String,
    private val deviceIdProvider: () -> String = { "desktop" },
    private val optedOutProvider: () -> Boolean = { false },
    private val syncEnabledProvider: () -> Boolean = { true },
    private val respectOsDndProvider: () -> Boolean = { true },
) : Closeable {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val repeatGate = RepeatUrgencyGate()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()

    private val _config = MutableStateFlow(FocusDndConfig())
    val config: StateFlow<FocusDndConfig> = _config.asStateFlow()

    private val _status = MutableStateFlow(FocusDndEngine.evaluate(FocusDndConfig()))
    val status: StateFlow<FocusDndStatus> = _status.asStateFlow()

    private val _continuity = MutableStateFlow(ContinuityFocusPacket())
    val continuity: StateFlow<ContinuityFocusPacket> = _continuity.asStateFlow()

    @Volatile private var currentOverride: FocusDndOverride? = null
    @Volatile private var seq: Long = 0L
    @Volatile private var authBackoffUntilMs: Long = 0L
    @Volatile private var lastBackoffToken: String = ""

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

    init {
        scope.launch {
            while (isActive) {
                recompute()
                if (syncEnabledProvider()) syncFromHub()
                delay(60_000L)
            }
        }
    }

    fun isDndActive(): Boolean {
        if (optedOutProvider()) return false
        if (_status.value.active) return true
        return respectOsDndProvider() && isOsDndActive()
    }

    fun shouldSuppressNotification(category: String = "general", priority: Int = 3, sourceKey: String = ""): Boolean {
        if (!isDndActive()) return false
        val cfg = _config.value
        if (FocusDndEngine.shouldBypass(category, priority, cfg)) return false
        if (sourceKey.isNotBlank() && repeatGate.shouldBreakThrough(sourceKey, System.currentTimeMillis(), cfg.repeatUrgencyWindowSec, cfg.repeatUrgencyBreakthrough)) {
            return false
        }
        return true
    }

    fun trayLabel(): String {
        val st = _status.value
        return when {
            optedOutProvider() -> "Focus: Opted Out (Device)"
            st.active -> "Focus: ${st.focusMode.displayEn} (On) — Toggle"
            st.enabled -> "Focus: Off (Schedule ready) — Toggle"
            else -> "Focus / DND (Opt-In) — Enable"
        }
    }

    fun toggleOverride() {
        val st = _status.value
        if (!st.enabled) {
            applyPreset("on")
        } else {
            applyPreset(if (st.active) "off" else "on")
        }
    }

    fun applyPreset(action: String) {
        val nowMs = System.currentTimeMillis()
        val devId = deviceIdProvider()
        val before = FocusDndEngine.evaluate(_config.value, null, Instant.ofEpochMilli(nowMs), devId)
        currentOverride = when (action.lowercase()) {
            "clear" -> null
            "on" -> FocusDndOverride("force_on", null, false, "manual_on", devId, "Desktop", null, nowMs)
            "off" -> FocusDndOverride("force_off", null, false, "manual_off", devId, "Desktop", null, nowMs)
            "on_1h" -> FocusDndOverride("force_on", nowMs + 3_600_000L, false, "manual_on_1h", devId, "Desktop", null, nowMs)
            "pause_30m" -> FocusDndOverride("force_off", nowMs + 1_800_000L, false, "manual_pause_30m", devId, "Desktop", null, nowMs)
            "until_next" -> FocusDndOverride(if (!before.scheduleActive) "force_on" else "force_off", before.nextTransitionEpochMs, true, "manual_until_next", devId, "Desktop", null, nowMs)
            else -> return
        }
        seq += 1L
        recompute()
        if (syncEnabledProvider()) {
            scope.launch { pushOverrideToHub(action) }
        }
    }

    fun handleIncomingContinuity(packet: ContinuityFocusPacket) {
        val merged = ContinuityFocusMerger.merge(_continuity.value, packet)
        if (merged === packet) {
            _continuity.value = merged
            seq = maxOf(seq, merged.seq)
            if (syncEnabledProvider()) scope.launch { syncFromHub() }
        }
    }

    private fun recompute() {
        val devId = if (optedOutProvider()) deviceIdProvider() else null
        val cfg = if (optedOutProvider()) _config.value.copy(optedOutDevices = _config.value.optedOutDevices + deviceIdProvider()) else _config.value
        val st = FocusDndEngine.evaluate(cfg, currentOverride, Instant.now(), devId, seq = seq)
        _status.value = st
        _continuity.value = ContinuityFocusPacket(
            seq = seq,
            updatedAtMs = System.currentTimeMillis(),
            originDeviceId = deviceIdProvider(),
            originDeviceName = "Desktop",
            focusActive = st.active,
            focusMode = st.focusMode.wireId,
            inWindDown = st.inWindDown,
            calmHomeActive = st.calmHomeActive,
            visualCalmActive = st.visualCalmActive,
            reason = st.reason,
            nextTransitionAtIso = st.nextTransitionAtIso,
            wellbeingSuppressed = st.active && cfg.suppressWellbeingDuringDnd,
            handoffQuietVolumeCapPct = cfg.handoffQuietVolumeCapPct,
        )
    }

    private fun isOsDndActive(): Boolean {
        val os = System.getProperty("os.name").orEmpty().lowercase()
        return when {
            os.startsWith("windows") -> runCatching { WindowsToastBridge.queryFocusAssistBusy() }.getOrDefault(false)
            os.contains("linux") -> runCatching {
                val proc = ProcessBuilder("gsettings", "get", "org.gnome.desktop.notifications", "show-banners").start()
                val out = proc.inputStream.bufferedReader(Charsets.UTF_8).readText().trim()
                proc.waitFor() == 0 && out == "false"
            }.getOrDefault(false)
            else -> false
        }
    }

    private fun syncFromHub() {
        val base = hubBaseUrlProvider().trimEnd('/')
        val token = hubTokenProvider().trim()
        if (!canCallAuthenticatedHub(base, token)) return
        val req = Request.Builder().url("$base/api/dnd/status?device_id=${deviceIdProvider()}").applyAuth().get().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                recordHubAuthStatus(resp.code, token)
                if (!resp.isSuccessful) return
                val obj = JSONObject(resp.body?.string().orEmpty())
                val remoteSeq = obj.optLong("seq", 0L)
                if (remoteSeq < seq) return
                obj.optJSONObject("config")?.let { c ->
                    val timesArr = c.optJSONArray("scheduled_summary_times")
                    val times = if (timesArr != null && timesArr.length() > 0) (0 until timesArr.length()).mapNotNull { timesArr.optString(it).takeIf(String::isNotBlank) } else listOf("20:00")
                    val optArr = c.optJSONArray("opted_out_devices")
                    val opted = if (optArr != null) (0 until optArr.length()).mapNotNull { optArr.optString(it).takeIf(String::isNotBlank) }.toSet() else emptySet()
                    _config.value = FocusDndConfig(
                        enabled = c.optBoolean("enabled", false),
                        defaultFocusMode = FocusMode.fromWire(c.optString("focus_mode", "dnd")),
                        weekdayStart = c.optString("weekday_start", "22:30"),
                        weekdayEnd = c.optString("weekday_end", "07:00"),
                        weekendStart = c.optString("weekend_start", "23:59"),
                        weekendEnd = c.optString("weekend_end", "09:00"),
                        holidayRegion = c.optString("holiday_region", "DE-ALL"),
                        useHaHolidays = c.optBoolean("use_ha_holidays", true),
                        timezone = c.optString("timezone", "Europe/Berlin"),
                        windDownMinutes = c.optInt("wind_down_minutes", 30),
                        suppressWellbeingDuringDnd = c.optBoolean("suppress_wellbeing_during_dnd", true),
                        pauseShortsDuringDnd = c.optBoolean("pause_shorts_during_dnd", false),
                        handoffQuietVolumeCapPct = c.optInt("handoff_quiet_volume_cap_pct", 25),
                        calmHomeEnabled = c.optBoolean("calm_home_enabled", true),
                        visualCalmTintEnabled = c.optBoolean("visual_calm_tint_enabled", true),
                        repeatUrgencyBreakthrough = c.optBoolean("repeat_urgency_breakthrough", true),
                        repeatUrgencyWindowSec = c.optInt("repeat_urgency_window_sec", 180),
                        scheduledSummaryEnabled = c.optBoolean("scheduled_summary_enabled", false),
                        scheduledSummaryTimes = times,
                        optedOutDevices = opted,
                    )
                }
                seq = remoteSeq
                val ov = obj.optJSONObject("override")
                currentOverride = ov?.let {
                    val exp = it.optDouble("expires_at", Double.NaN)
                    FocusDndOverride(it.optString("mode"), if (exp.isNaN()) null else (exp * 1000).toLong(), it.optBoolean("until_next_transition"), it.optString("reason"), it.optString("origin_device_id"), it.optString("origin_device_name"))
                }
                recompute()
            }
        }.onFailure { err -> DesktopLog.d("DesktopDnd") { "Hub sync skipped: ${err.message}" } }
    }

    private fun pushOverrideToHub(action: String) {
        val base = hubBaseUrlProvider().trimEnd('/')
        val token = hubTokenProvider().trim()
        if (!canCallAuthenticatedHub(base, token)) return
        val body = JSONObject().put("action", action).put("origin_device_id", deviceIdProvider())
        val req = Request.Builder().url("$base/api/dnd/override").applyAuth()
            .post(body.toString().toRequestBody(jsonMedia)).build()
        runCatching {
            http.newCall(req).execute().use { resp -> recordHubAuthStatus(resp.code, token) }
        }
    }

    private fun Request.Builder.applyAuth(): Request.Builder {
        val tok = hubTokenProvider().trim()
        if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
        return this
    }

    override fun close() {
        scope.coroutineContext[kotlinx.coroutines.Job]?.cancel()
    }

    companion object {
        internal const val AUTH_BACKOFF_MS = 5 * 60_000L
    }
}
