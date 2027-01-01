// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.dnd

import android.content.BroadcastReceiver
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfLogger
import de.faserf.mesh.ContinuityFocusMerger
import de.faserf.mesh.ContinuityFocusPacket
import de.faserf.notify.android.focus.AndroidOsDndDriver
import de.faserf.notify.focus.AndroidDndFilterMode
import de.faserf.notify.focus.FocusDndConfig
import de.faserf.notify.focus.FocusDndEngine
import de.faserf.notify.focus.FocusDndOverride
import de.faserf.notify.focus.FocusDndStatus
import de.faserf.notify.focus.FocusMode
import de.faserf.notify.focus.MindfulPauseDecision
import de.faserf.notify.focus.RepeatUrgencyGate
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
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Process-wide coordinator for Cross-Platform Opt-In Focus / DND, Calm Home mindful friction,
 * 20:00 Scheduled Summary trigger state, Repeat-Urgency breakthrough, bidirectional Android OS
 * Zen Mode sync, and Apple-style Continuity Focus Mesh reconciliation.
 */
object CevlonDndCoordinator {
    private const val TAG = "CevlonDnd"
    private const val PREFS_NAME = "cevlon_dnd_prefs"
    private const val KEY_CONFIG = "config_json"
    private const val KEY_OVERRIDE = "override_json"
    private const val KEY_SEQ = "seq"
    private const val KEY_LAST_SUMMARY_SLOT = "last_summary_slot"
    private const val KEY_PENDING_DIGEST = "pending_digest_count"
    private const val TICK_INTERVAL_MS = 60_000L
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = OkHttpClient.Builder()
        .connectTimeout(4, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .build()
    private val repeatGate = RepeatUrgencyGate()
    private val mindfulPassExpiries = ConcurrentHashMap<String, Long>()

    @Volatile private var appContext: Context? = null
    @Volatile private var prefs: SharedPreferences? = null
    @Volatile private var configStore: EcosystemConfigStore? = null
    @Volatile private var osDriver: AndroidOsDndDriver? = null
    @Volatile private var filterReceiver: BroadcastReceiver? = null
    @Volatile private var suppressOsEchoUntilMs: Long = 0L
    @Volatile private var tickJob: Job? = null
    @Volatile private var lastDeliveredSummarySlot: String? = null
    @Volatile private var pendingDigestCount: Int = 0
    @Volatile private var onStatusChangedListener: ((FocusDndStatus) -> Unit)? = null
    @Volatile private var onFocusEndedFlushListener: (() -> Unit)? = null
    @Volatile private var onScheduledSummaryDueListener: ((String) -> Unit)? = null
    @Volatile private var haHolidays: Set<LocalDate> = emptySet()

    private val _config = MutableStateFlow(FocusDndConfig())
    val config: StateFlow<FocusDndConfig> = _config.asStateFlow()

    private val _override = MutableStateFlow<FocusDndOverride?>(null)
    val currentOverride: StateFlow<FocusDndOverride?> = _override.asStateFlow()

    private val _status = MutableStateFlow(FocusDndEngine.evaluate(FocusDndConfig()))
    val status: StateFlow<FocusDndStatus> = _status.asStateFlow()

    private val _continuity = MutableStateFlow(ContinuityFocusPacket())
    val continuity: StateFlow<ContinuityFocusPacket> = _continuity.asStateFlow()

    private var seq: Long = 0L
    private var lastUpdatedMs: Long = 0L

    fun init(context: Context, store: EcosystemConfigStore) {
        val ctx = context.applicationContext
        if (appContext != null && configStore != null) return
        appContext = ctx
        configStore = store
        prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        osDriver = AndroidOsDndDriver(ctx)
        loadPersistedState()
        registerOsReceiver(ctx)
        recompute(applyOs = true, emitTransition = false)
        startTicker()
        scope.launch { syncFromHub() }
    }

    fun setListeners(
        onStatusChanged: ((FocusDndStatus) -> Unit)? = null,
        onFocusEndedFlush: (() -> Unit)? = null,
        onScheduledSummaryDue: ((String) -> Unit)? = null,
    ) {
        onStatusChangedListener = onStatusChanged
        onFocusEndedFlushListener = onFocusEndedFlush
        onScheduledSummaryDueListener = onScheduledSummaryDue
    }

    fun isEnabled(): Boolean = _config.value.enabled
    fun isActiveForDevice(): Boolean = _status.value.active
    fun isInWindDown(): Boolean = _status.value.inWindDown
    fun isCalmHomeActive(): Boolean = _status.value.calmHomeActive
    fun isVisualCalmActive(): Boolean = _status.value.visualCalmActive
    fun isPauseShortsActive(): Boolean = _status.value.active && _config.value.pauseShortsDuringDnd
    fun isStandbyNightModeRecommended(isCharging: Boolean): Boolean =
        isCharging && _config.value.standbyChargingNightMode && _status.value.active

    fun handoffVolumeCapPctOrNull(): Int? =
        if (_status.value.active) _config.value.handoffQuietVolumeCapPct.coerceIn(0, 100) else null

    fun hasNotificationPolicyAccess(): Boolean = osDriver?.isNotificationPolicyAccessGranted() == true

    /** Suppresses spurious OS interruption-filter echo broadcasts when this app toggles silent ringer mode. */
    fun suppressOsEcho(windowMs: Long = 2_500L) {
        suppressOsEchoUntilMs = System.currentTimeMillis() + windowMs
        osDriver?.markExternalSelfWrite()
    }

    fun openPolicyAccessSettings() {
        val ctx = appContext ?: return
        runCatching { osDriver?.createPolicyAccessSettingsIntent()?.let { ctx.startActivity(it) } }
    }

    fun setPendingDigestCount(count: Int) {
        pendingDigestCount = count.coerceAtLeast(0)
        prefs?.edit()?.putInt(KEY_PENDING_DIGEST, pendingDigestCount)?.apply()
        updateContinuityPacket()
    }

    fun getPendingDigestCount(): Int = pendingDigestCount

    /** Returns true when a notification should be suppressed under active Focus/DND. */
    fun shouldSuppress(
        category: String = "general",
        priority: Int = 3,
        sourceKey: String = "",
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        val st = _status.value
        val cfg = _config.value
        if (!st.active) return false
        if (FocusDndEngine.shouldBypass(category, priority, cfg)) return false
        if (sourceKey.isNotBlank() && repeatGate.shouldBreakThrough(sourceKey, nowMs, cfg.repeatUrgencyWindowSec, cfg.repeatUrgencyBreakthrough)) {
            return false
        }
        return true
    }

    fun evaluateMindfulPause(targetId: String, nowMs: Long = System.currentTimeMillis()): MindfulPauseDecision =
        FocusDndEngine.evaluateMindfulPause(
            targetId = targetId,
            status = _status.value,
            config = _config.value,
            nowMs = nowMs,
            lastPassExpiryMs = mindfulPassExpiries[targetId] ?: 0L,
        )

    fun grantMindfulPass(targetId: String, minutes: Int = _config.value.mindfulPauseCooldownMin, nowMs: Long = System.currentTimeMillis()) {
        mindfulPassExpiries[targetId] = nowMs + minutes.coerceAtLeast(1) * 60_000L
    }

    fun updateConfig(transform: (FocusDndConfig) -> FocusDndConfig) {
        val next = transform(_config.value)
        _config.value = next
        bumpSeq()
        persistState()
        recompute(applyOs = true, emitTransition = true)
        scope.launch { pushConfigToHub(next) }
    }

    fun setDeviceOptOut(optedOut: Boolean) {
        val devId = deviceId()
        updateConfig { cfg ->
            val updated = cfg.optedOutDevices.toMutableSet()
            if (optedOut) updated.add(devId) else updated.remove(devId)
            cfg.copy(optedOutDevices = updated)
        }
    }

    fun applyOverride(action: String, originDeviceId: String = deviceId(), focusMode: FocusMode? = null, pushToHub: Boolean = true) {
        val act = action.trim().lowercase()
        val nowMs = System.currentTimeMillis()
        val before = FocusDndEngine.evaluate(_config.value, null, Instant.ofEpochMilli(nowMs), deviceId(), haHolidays, seq)
        val devName = deviceName()
        val ov = when (act) {
            "clear" -> null
            "on" -> FocusDndOverride("force_on", null, false, "manual_on", originDeviceId, devName, focusMode, nowMs)
            "off" -> FocusDndOverride("force_off", null, false, "manual_off", originDeviceId, devName, focusMode, nowMs)
            "on_1h" -> FocusDndOverride("force_on", nowMs + 3_600_000L, false, "manual_on_1h", originDeviceId, devName, focusMode, nowMs)
            "on_2h" -> FocusDndOverride("force_on", nowMs + 7_200_000L, false, "manual_on_2h", originDeviceId, devName, focusMode, nowMs)
            "pause_30m" -> FocusDndOverride("force_off", nowMs + 1_800_000L, false, "manual_pause_30m", originDeviceId, devName, null, nowMs)
            "until_next" -> FocusDndOverride(if (!before.scheduleActive) "force_on" else "force_off", before.nextTransitionEpochMs, true, "manual_until_next", originDeviceId, devName, focusMode, nowMs)
            else -> return
        }
        _override.value = ov
        bumpSeq()
        persistState()
        recompute(applyOs = true, emitTransition = true)
        if (pushToHub) scope.launch { pushOverrideToHub(act) }
    }

    fun handleIncomingContinuity(packet: ContinuityFocusPacket) {
        val merged = ContinuityFocusMerger.merge(_continuity.value, packet)
        if (merged !== packet) return
        _continuity.value = merged
        seq = maxOf(seq, merged.seq)
        lastUpdatedMs = maxOf(lastUpdatedMs, merged.updatedAtMs)
        scope.launch { syncFromHub() }
    }

    fun syncFromHubAsync() {
        scope.launch { syncFromHub() }
    }

    fun recomputeNow() {
        recompute(applyOs = true, emitTransition = true)
    }

    private fun recompute(applyOs: Boolean, emitTransition: Boolean) {
        val prev = _status.value
        val next = FocusDndEngine.evaluate(_config.value, _override.value, Instant.now(), deviceId(), haHolidays, seq)
        _status.value = next
        updateContinuityPacket()

        if (applyOs && next.enabled && _config.value.syncOsDnd && !next.deviceOptedOut) {
            runCatching { osDriver?.applyDndState(next.active, _config.value.androidFilterMode) }
        }
        if (emitTransition && (prev.active != next.active || prev.reason != next.reason || prev.focusMode != next.focusMode)) {
            onStatusChangedListener?.invoke(next)
            if (prev.active && !next.active) onFocusEndedFlushListener?.invoke()
        }
        checkScheduledSummarySlot()
    }

    private fun checkScheduledSummarySlot() {
        val cfg = _config.value
        if (!cfg.scheduledSummaryEnabled || cfg.scheduledSummaryTimes.isEmpty()) return
        val zone = runCatching { java.time.ZoneId.of(cfg.timezone) }.getOrElse { java.time.ZoneId.systemDefault() }
        val dueSlot = FocusDndEngine.isScheduledSummaryDue(cfg.scheduledSummaryTimes, lastDeliveredSummarySlot, java.time.ZonedDateTime.now(zone))
        if (dueSlot != null) {
            lastDeliveredSummarySlot = dueSlot
            prefs?.edit()?.putString(KEY_LAST_SUMMARY_SLOT, dueSlot)?.apply()
            onScheduledSummaryDueListener?.invoke(dueSlot)
        }
    }

    private fun updateContinuityPacket() {
        val st = _status.value
        val cfg = _config.value
        _continuity.value = ContinuityFocusPacket(
            seq = seq,
            updatedAtMs = lastUpdatedMs,
            originDeviceId = deviceId(),
            originDeviceName = st.sourceDeviceName.ifBlank { deviceName() },
            focusActive = st.active,
            focusMode = st.focusMode.wireId,
            inWindDown = st.inWindDown,
            calmHomeActive = st.calmHomeActive,
            visualCalmActive = st.visualCalmActive,
            reason = st.reason,
            nextTransitionAtIso = st.nextTransitionAtIso,
            wellbeingSuppressed = st.active && cfg.suppressWellbeingDuringDnd,
            handoffQuietVolumeCapPct = cfg.handoffQuietVolumeCapPct,
            pendingDigestCount = pendingDigestCount,
        )
    }

    private fun registerOsReceiver(ctx: Context) {
        if (filterReceiver != null) return
        val driver = osDriver ?: return
        val receiver = driver.createFilterChangedReceiver { userDndOn ->
            if (System.currentTimeMillis() < suppressOsEchoUntilMs) return@createFilterChangedReceiver
            val cfg = _config.value
            if (!cfg.enabled || !cfg.bidirectionalOsSync || deviceId() in cfg.optedOutDevices) return@createFilterChangedReceiver
            val cur = _status.value
            if (cur.active == userDndOn) return@createFilterChangedReceiver
            val act = if (cur.scheduleActive == userDndOn) "clear" else "until_next"
            applyOverride(act, originDeviceId = deviceId(), pushToHub = false)
            scope.launch { pushOsSyncToHub(userDndOn) }
        }
        filterReceiver = receiver
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                ctx.registerReceiver(receiver, driver.filterChangedIntentFilter(), Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("DEPRECATION")
                ctx.registerReceiver(receiver, driver.filterChangedIntentFilter())
            }
        }
    }

    private fun startTicker() {
        tickJob?.cancel()
        tickJob = scope.launch {
            while (isActive) {
                delay(TICK_INTERVAL_MS)
                recompute(applyOs = true, emitTransition = true)
            }
        }
    }

    @Volatile private var hubAuthBackoffUntilMs: Long = 0L
    @Volatile private var lastBackoffToken: String = ""

    private fun syncFromHub() {
        val base = hubBaseUrl() ?: return
        val tok = configStore?.current?.hermesToken.orEmpty().trim()
        val now = System.currentTimeMillis()
        if (tok != lastBackoffToken) { lastBackoffToken = tok; hubAuthBackoffUntilMs = 0L }
        if (tok.isBlank() || now < hubAuthBackoffUntilMs) return
        val req = Request.Builder().url("$base/api/dnd/status?device_id=${deviceId()}").applyAuth().get().build()
        runCatching {
            http.newCall(req).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    hubAuthBackoffUntilMs = System.currentTimeMillis() + 5 * 60_000L
                    lastBackoffToken = tok
                    return
                }
                if (!resp.isSuccessful) return
                hubAuthBackoffUntilMs = 0L
                val obj = JSONObject(resp.body?.string().orEmpty())
                val remoteSeq = obj.optLong("seq", 0L)
                if (remoteSeq < seq) return
                obj.optJSONObject("config")?.let { c ->
                    _config.value = parseHubConfig(c)
                }
                val ovObj = obj.optJSONObject("override")
                _override.value = ovObj?.let { parseHubOverride(it) }
                seq = remoteSeq
                lastUpdatedMs = System.currentTimeMillis()
                pendingDigestCount = obj.optInt("pending_digest_count", pendingDigestCount)
                persistState()
                recompute(applyOs = true, emitTransition = true)
            }
        }.onFailure { err -> FaserfLogger.d(TAG, "Hub DND sync skipped: ${err.message}") }
    }

    private fun pushConfigToHub(cfg: FocusDndConfig) {
        val base = hubBaseUrl() ?: return
        val body = JSONObject()
            .put("enabled", cfg.enabled)
            .put("focus_mode", cfg.defaultFocusMode.wireId)
            .put("weekday_start", cfg.weekdayStart)
            .put("weekday_end", cfg.weekdayEnd)
            .put("weekend_start", cfg.weekendStart)
            .put("weekend_end", cfg.weekendEnd)
            .put("holiday_region", cfg.holidayRegion)
            .put("use_ha_holidays", cfg.useHaHolidays)
            .put("android_filter_mode", cfg.androidFilterMode.wireId)
            .put("sync_os_dnd", cfg.syncOsDnd)
            .put("bidirectional_os_sync", cfg.bidirectionalOsSync)
            .put("wind_down_minutes", cfg.windDownMinutes)
            .put("suppress_wellbeing_during_dnd", cfg.suppressWellbeingDuringDnd)
            .put("pause_shorts_during_dnd", cfg.pauseShortsDuringDnd)
            .put("calm_home_enabled", cfg.calmHomeEnabled)
            .put("visual_calm_tint_enabled", cfg.visualCalmTintEnabled)
            .put("repeat_urgency_breakthrough", cfg.repeatUrgencyBreakthrough)
            .put("scheduled_summary_enabled", cfg.scheduledSummaryEnabled)
            .put("scheduled_summary_times", JSONArray(cfg.scheduledSummaryTimes))
            .put("share_focus_status_in_comms", cfg.shareFocusStatusInComms)
            .put("opted_out_devices", JSONArray(cfg.optedOutDevices.sorted()))
            .put("origin_device_id", deviceId())
        val req = Request.Builder().url("$base/api/dnd/config").applyAuth()
            .put(body.toString().toRequestBody(JSON_MEDIA)).build()
        runCatching { http.newCall(req).execute().close() }
    }

    private fun pushOverrideToHub(action: String) {
        val base = hubBaseUrl() ?: return
        val body = JSONObject().put("action", action).put("origin_device_id", deviceId())
        val req = Request.Builder().url("$base/api/dnd/override").applyAuth()
            .post(body.toString().toRequestBody(JSON_MEDIA)).build()
        runCatching { http.newCall(req).execute().close() }
    }

    private fun pushOsSyncToHub(active: Boolean) {
        val base = hubBaseUrl() ?: return
        val body = JSONObject().put("active", active).put("device_id", deviceId()).put("platform", "android")
        val req = Request.Builder().url("$base/api/dnd/os-sync").applyAuth()
            .post(body.toString().toRequestBody(JSON_MEDIA)).build()
        runCatching { http.newCall(req).execute().close() }
    }

    private fun parseHubConfig(c: JSONObject): FocusDndConfig {
        val timesArr = c.optJSONArray("scheduled_summary_times")
        val times = if (timesArr != null && timesArr.length() > 0) {
            (0 until timesArr.length()).mapNotNull { timesArr.optString(it).takeIf(String::isNotBlank) }
        } else listOf("20:00")
        val optArr = c.optJSONArray("opted_out_devices")
        val opted = if (optArr != null) (0 until optArr.length()).mapNotNull { optArr.optString(it).takeIf(String::isNotBlank) }.toSet() else emptySet()
        val bypassArr = c.optJSONArray("bypass_categories")
        val bypass = if (bypassArr != null) (0 until bypassArr.length()).mapNotNull { bypassArr.optString(it).takeIf(String::isNotBlank) } else listOf("security", "critical", "alarm", "call")
        return FocusDndConfig(
            enabled = c.optBoolean("enabled", false),
            defaultFocusMode = FocusMode.fromWire(c.optString("focus_mode", "dnd")),
            weekdayStart = c.optString("weekday_start", "22:30"),
            weekdayEnd = c.optString("weekday_end", "07:00"),
            weekendStart = c.optString("weekend_start", "23:59"),
            weekendEnd = c.optString("weekend_end", "09:00"),
            holidayRegion = c.optString("holiday_region", "DE-ALL"),
            useHaHolidays = c.optBoolean("use_ha_holidays", true),
            timezone = c.optString("timezone", "Europe/Berlin"),
            androidFilterMode = AndroidDndFilterMode.fromWire(c.optString("android_filter_mode", "priority")),
            syncOsDnd = c.optBoolean("sync_os_dnd", true),
            bidirectionalOsSync = c.optBoolean("bidirectional_os_sync", true),
            windDownMinutes = c.optInt("wind_down_minutes", 30),
            suppressWellbeingDuringDnd = c.optBoolean("suppress_wellbeing_during_dnd", true),
            pauseShortsDuringDnd = c.optBoolean("pause_shorts_during_dnd", false),
            handoffQuietVolumeCapPct = c.optInt("handoff_quiet_volume_cap_pct", 25),
            calmHomeEnabled = c.optBoolean("calm_home_enabled", true),
            mindfulPauseSeconds = c.optInt("mindful_pause_seconds", 4),
            mindfulPauseCooldownMin = c.optInt("mindful_pause_cooldown_min", 15),
            visualCalmTintEnabled = c.optBoolean("visual_calm_tint_enabled", true),
            standbyChargingNightMode = c.optBoolean("standby_charging_night_mode", true),
            repeatUrgencyBreakthrough = c.optBoolean("repeat_urgency_breakthrough", true),
            repeatUrgencyWindowSec = c.optInt("repeat_urgency_window_sec", 180),
            scheduledSummaryEnabled = c.optBoolean("scheduled_summary_enabled", false),
            scheduledSummaryTimes = times,
            shareFocusStatusInComms = c.optBoolean("share_focus_status_in_comms", true),
            bypassCategories = bypass,
            bypassMinPriority = c.optInt("bypass_min_priority", 5),
            optedOutDevices = opted,
        )
    }

    private fun parseHubOverride(o: JSONObject): FocusDndOverride {
        val expSec = o.optDouble("expires_at", Double.NaN)
        val expMs = if (!expSec.isNaN()) (expSec * 1000.0).toLong() else null
        return FocusDndOverride(
            mode = o.optString("mode", ""),
            expiresAtMs = expMs,
            untilNextTransition = o.optBoolean("until_next_transition", false),
            reason = o.optString("reason", ""),
            originDeviceId = o.optString("origin_device_id", ""),
            originDeviceName = o.optString("origin_device_name", ""),
            focusMode = o.optString("focus_mode").takeIf { it.isNotBlank() }?.let { FocusMode.fromWire(it) },
        )
    }

    private fun loadPersistedState() {
        val p = prefs ?: return
        p.getString(KEY_CONFIG, null)?.let { raw ->
            runCatching { _config.value = FocusDndConfig.fromJson(JSONObject(raw)) }
        }
        p.getString(KEY_OVERRIDE, null)?.let { raw ->
            runCatching { _override.value = FocusDndOverride.fromJson(JSONObject(raw)) }
        }
        seq = p.getLong(KEY_SEQ, 0L)
        lastDeliveredSummarySlot = p.getString(KEY_LAST_SUMMARY_SLOT, null)
        pendingDigestCount = p.getInt(KEY_PENDING_DIGEST, 0)
    }

    private fun persistState() {
        prefs?.edit()?.apply {
            putString(KEY_CONFIG, _config.value.toJson().toString())
            val ov = _override.value
            if (ov != null) putString(KEY_OVERRIDE, ov.toJson().toString()) else remove(KEY_OVERRIDE)
            putLong(KEY_SEQ, seq)
            apply()
        }
    }

    private fun bumpSeq() { seq += 1L; lastUpdatedMs = System.currentTimeMillis() }

    private fun hubBaseUrl(): String? {
        val cfg = configStore?.current ?: return null
        return cfg.hermesHubUrl.ifBlank { cfg.hermesUrl }.trimEnd('/').takeIf { it.isNotBlank() }
    }

    private fun Request.Builder.applyAuth(): Request.Builder {
        val tok = configStore?.current?.hermesToken.orEmpty().trim()
        if (tok.isNotBlank()) header("Authorization", "Bearer $tok")
        return this
    }

    private fun deviceId(): String = configStore?.current?.deviceId?.ifBlank { Build.MODEL } ?: "android"
    private fun deviceName(): String = configStore?.current?.deviceName?.ifBlank { Build.MODEL } ?: "Android"
}
