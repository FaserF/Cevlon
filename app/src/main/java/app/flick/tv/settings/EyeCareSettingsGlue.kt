// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.FlickApplication
import de.faserf.common.TuningConfigStore
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.eyecare.EyeCareSettingsCallbacks
import de.faserf.settingsui.eyecare.EyeCareSettingsSectionBuilder
import de.faserf.settingsui.eyecare.EyeCareSettingsUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale

private val eyeCareIoScope = CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

/** Bridges declarative `:settings-ui` Eye-Care & Wellbeing v2 hub into `Cevlon`. */
internal fun buildEyeCareSettingsEntry(
    context: Context,
    tuningStore: TuningConfigStore,
    onMessage: (String) -> Unit,
): SettingsEntry.SubPage {
    val eco = (context.applicationContext as? FlickApplication)?.ecosystem
    val coordinator = eco?.eyeCare
    val wbSync = coordinator?.wellbeingSync
    val tuning = tuningStore.current
    val target = coordinator?.targetState?.value
    val statusJson = coordinator?.statusJson()
    val ioScope = eyeCareIoScope
    val isDe = (context.resources.configuration.locales.get(0) ?: Locale.ENGLISH).language.equals("de", ignoreCase = true)
    val summary = when {
        target?.cinemaPaused == true -> if (isDe) "2h Kino-Pause aktiv" else "2h cinema pause active"
        tuning.eyeCareEnabled && target?.active == true -> "${target.kelvin}K · ${(target.extraDimFraction * 100).toInt()}% Dim"
        tuning.eyeCareEnabled -> if (isDe) "Aktiv (tagsüber neutral)" else "Active (neutral in daytime)"
        else -> if (isDe) "Aus (Opt-In)" else "Off (opt-in)"
    }
    val effCfg = wbSync?.effectiveConfig?.value
    val effRem = effCfg?.optJSONObject("reminders")
    val effSupp = effCfg?.optJSONObject("suppression")
    val effShorts = effCfg?.optJSONObject("shorts_policy")
    return EyeCareSettingsSectionBuilder.buildSubPage(
        state = EyeCareSettingsUiState(
            enabled = tuning.eyeCareEnabled,
            preset = tuning.eyeCarePreset,
            profile = tuning.eyeCareProfile,
            scheduleMode = tuning.eyeCareScheduleMode,
            eveningKelvin = tuning.eyeCareEveningKelvin,
            nightKelvin = tuning.eyeCareNightKelvin,
            nightDimPct = tuning.eyeCareNightDimPct,
            transitionMinutes = tuning.eyeCareTransitionMin,
            cinemaPaused = target?.cinemaPaused == true,
            breakRemindersEnabled = tuning.eyeCareBreakReminders,
            eyeCareReminderEnabled = effRem?.optJSONObject("eye_care_20_20_20")?.optBoolean("enabled", false) ?: false,
            eyeCareIntervalMin = effRem?.optJSONObject("eye_care_20_20_20")?.optInt("interval_min", 30) ?: 30,
            standUpEnabled = effRem?.optJSONObject("stand_up")?.optBoolean("enabled", false) ?: false,
            standUpIntervalMin = effRem?.optJSONObject("stand_up")?.optInt("interval_min", 60) ?: 60,
            hydrationEnabled = effRem?.optJSONObject("hydration_stretch")?.optBoolean("enabled", false) ?: false,
            hydrationIntervalMin = effRem?.optJSONObject("hydration_stretch")?.optInt("interval_min", 90) ?: 90,
            snoozeMinutes = tuning.eyeCareSnoozeMin,
            dailyCap = tuning.eyeCareDailyCap,
            escalateOptIn = effRem?.optJSONObject("eye_care_20_20_20")?.optBoolean("escalate_opt_in", false) ?: false,
            dot202020Enabled = tuning.eyeCare202020Dot,
            windDownEnabled = tuning.eyeCareWindDown,
            readingComfortEnabled = tuning.eyeCareReadingComfort,
            suppressCinema = effSupp?.optBoolean("cinema", true) ?: true,
            suppressDnd = effSupp?.optBoolean("dnd", true) ?: true,
            shortsDailyLimitEnabled = effShorts?.optBoolean("daily_limit_enabled", false) ?: false,
            shortsDailyLimitMin = effShorts?.optInt("daily_max_minutes", 30) ?: 30,
            autoBiasLightEnabled = tuning.eyeCareAutoBiasLight,
            biasKelvin = tuning.eyeCareBiasKelvin,
            biasBrightnessPct = tuning.eyeCareBiasBrightnessPct,
            pgVectorEnrichmentEnabled = tuning.pgvectorEnrichmentEnabled,
            todayScreenMinutes = wbSync?.todayScreenMinutes?.value ?: 0,
            todaySummaryText = wbSync?.todaySummaryText?.value.orEmpty(),
            activeDriverSummary = listOf(summary, statusJson?.optString("driver_detail").orEmpty()).filter { it.isNotBlank() }.joinToString(" · "),
            permissionHint = statusJson?.optString("permission_hint").orEmpty(),
            activeSnoozes = coordinator?.formattedSnoozes().orEmpty(),
            german = isDe,
        ),
        callbacks = EyeCareSettingsCallbacks(
            onEnabledChange = { v ->
                tuningStore.setByKey("eye_care_enabled", v.toString())
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("enabled", v).put("circadian", JSONObject().put("enabled", v))) }
            },
            onPresetSelect = { id ->
                tuningStore.setByKey("eye_care_preset", id)
                val on = id != "off"
                tuningStore.setByKey("eye_care_enabled", on.toString())
                tuningStore.setByKey("eye_care_break_reminders", on.toString())
                ioScope.launch { wbSync?.applyPreset(id) }
            },
            onEnableCalmDefaults = {
                tuningStore.setByKey("eye_care_preset", "relaxed")
                tuningStore.setByKey("eye_care_enabled", "true")
                tuningStore.setByKey("eye_care_break_reminders", "true")
                ioScope.launch { wbSync?.applyPreset("calm_defaults") }
                onMessage(if (isDe) "Ruhige Standards aktiviert" else "Calm defaults enabled")
            },
            onProfileSelect = { id -> tuningStore.setByKey("eye_care_profile", id) },
            onScheduleModeSelect = { m ->
                tuningStore.setByKey("eye_care_schedule_mode", m)
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("circadian", JSONObject().put("schedule_mode", m))) }
            },
            onEveningKelvinChange = { k ->
                tuningStore.setByKey("eye_care_evening_kelvin", k.toString())
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("circadian", JSONObject().put("evening_kelvin", k))) }
            },
            onNightKelvinChange = { k ->
                tuningStore.setByKey("eye_care_night_kelvin", k.toString())
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("circadian", JSONObject().put("night_kelvin", k))) }
            },
            onNightDimPctChange = { pct ->
                tuningStore.setByKey("eye_care_night_dim_pct", pct.toString())
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("circadian", JSONObject().put("night_dim_pct", pct))) }
            },
            onTransitionMinChange = { m ->
                tuningStore.setByKey("eye_care_transition_min", m.toString())
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("circadian", JSONObject().put("transition_minutes", m))) }
            },
            onToggleCinemaPause2h = {
                val paused = coordinator?.toggleCinemaPause2h() == true
                ioScope.launch { wbSync?.toggleCinemaPause(active = paused, minutes = 120) }
                onMessage(if (paused) (if (isDe) "2h Kino-Pause aktiviert" else "2h cinema pause enabled") else (if (isDe) "Kino-Pause beendet" else "Cinema pause ended"))
            },
            onBreakRemindersChange = { v ->
                tuningStore.setByKey("eye_care_break_reminders", v.toString())
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("enabled", v || tuning.eyeCareEnabled)) }
            },
            onEyeCareReminderChange = { v ->
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("reminders", JSONObject().put("eye_care_20_20_20", JSONObject().put("enabled", v)))) }
            },
            onStandUpChange = { v ->
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("reminders", JSONObject().put("stand_up", JSONObject().put("enabled", v)))) }
            },
            onHydrationChange = { v ->
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("reminders", JSONObject().put("hydration_stretch", JSONObject().put("enabled", v)))) }
            },
            onSnoozeMinutesChange = { m ->
                tuningStore.setByKey("eye_care_snooze_min", m.toString())
                val patch = JSONObject().put("snooze_min", m)
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("reminders", JSONObject().put("eye_care_20_20_20", patch).put("stand_up", patch).put("hydration_stretch", patch))) }
            },
            onDailyCapChange = { c ->
                tuningStore.setByKey("eye_care_daily_cap", c.toString())
                val patch = JSONObject().put("daily_cap", c)
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("reminders", JSONObject().put("eye_care_20_20_20", patch).put("stand_up", patch).put("hydration_stretch", patch))) }
            },
            onEscalateOptInChange = { v ->
                val patch = JSONObject().put("escalate_opt_in", v).put("max_tier", if (v) "nagging" else "standard")
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("reminders", JSONObject().put("eye_care_20_20_20", patch).put("stand_up", patch).put("hydration_stretch", patch))) }
            },
            onSuppressCinemaChange = { v ->
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("suppression", JSONObject().put("cinema", v))) }
            },
            onSuppressDndChange = { v ->
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("suppression", JSONObject().put("dnd", v))) }
            },
            onShortsLimitToggle = { v ->
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("shorts_policy", JSONObject().put("daily_limit_enabled", v))) }
            },
            onOpenFocusDnd = {
                onMessage(if (isDe) "Fokus & DND unten in den Einstellungen öffnen" else "Open Focus & DND right below in Settings")
            },
            onDot202020Change = { v ->
                tuningStore.setByKey("eye_care_202020_dot", v.toString())
                ioScope.launch { wbSync?.patchConfig(JSONObject().put("tv_edge_dot_enabled", v)) }
            },
            onWindDownChange = { v -> tuningStore.setByKey("eye_care_wind_down", v.toString()) },
            onReadingComfortChange = { v -> tuningStore.setByKey("eye_care_reading_comfort", v.toString()) },
            onAutoBiasLightChange = { v -> tuningStore.setByKey("eye_care_auto_bias_light", v.toString()) },
            onPgVectorEnrichmentChange = { v -> tuningStore.setByKey("pgvector_enrichment_enabled", v.toString()) },
            onResetAnalytics = {
                ioScope.launch { wbSync?.resetAnalytics() }
                onMessage(if (isDe) "Statistik zurückgesetzt" else "Statistics reset")
            },
            onClearSnooze = { topic -> coordinator?.clearSnooze(topic) },
            onClearAllSnoozes = { coordinator?.clearAllSnoozes() },
        ),
    )
}
