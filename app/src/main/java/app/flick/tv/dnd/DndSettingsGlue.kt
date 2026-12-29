// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.dnd

import android.content.Context
import de.faserf.hamqtt.dnd.CevlonDndCoordinator
import de.faserf.notify.focus.AndroidDndFilterMode
import de.faserf.notify.focus.FocusMode
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.focus.FocusDndSettingsCallbacks
import de.faserf.settingsui.focus.FocusDndSettingsSectionBuilder
import de.faserf.settingsui.focus.FocusDndSettingsUiState
import java.util.Locale

/** Thin bridge exposing centralized [FocusDndSettingsSectionBuilder] inside Cevlon Settings. */
internal fun buildDndSettingsEntry(
    context: Context,
    onMessage: (String) -> Unit,
): SettingsEntry.SubPage {
    val cfg = CevlonDndCoordinator.config.value
    val st = CevlonDndCoordinator.status.value
    val isDe = (context.resources.configuration.locales.get(0) ?: Locale.ENGLISH).language.equals("de", ignoreCase = true)
    val summary = when {
        !cfg.enabled -> if (isDe) "Aus (Opt-In)" else "Off (opt-in)"
        st.deviceOptedOut -> if (isDe) "Gerät ausgenommen" else "Device opted out"
        st.active -> if (isDe) "${st.focusMode.displayDe} aktiv" else "${st.focusMode.displayEn} active"
        st.inWindDown -> if (isDe) "Wind-Down (${st.minutesUntilStart ?: 0} Min.)" else "Wind-down (${st.minutesUntilStart ?: 0}m)"
        else -> if (isDe) "Bereit (${cfg.weekdayStart}–${cfg.weekdayEnd})" else "Armed (${cfg.weekdayStart}–${cfg.weekdayEnd})"
    }
    return FocusDndSettingsSectionBuilder.buildSubPage(
        state = FocusDndSettingsUiState(
            enabled = cfg.enabled,
            active = st.active,
            focusMode = cfg.defaultFocusMode.wireId,
            statusSummary = summary,
            weekdayWindowLabel = "${cfg.weekdayStart} – ${cfg.weekdayEnd}",
            weekendWindowLabel = "${cfg.weekendStart} – ${cfg.weekendEnd}",
            holidayRegion = cfg.holidayRegion,
            useHaHolidays = cfg.useHaHolidays,
            windDownMinutes = cfg.windDownMinutes,
            androidFilterMode = cfg.androidFilterMode.wireId,
            syncOsDnd = cfg.syncOsDnd,
            bidirectionalOsSync = cfg.bidirectionalOsSync,
            calmHomeEnabled = cfg.calmHomeEnabled,
            visualCalmTintEnabled = cfg.visualCalmTintEnabled,
            suppressWellbeingDuringDnd = cfg.suppressWellbeingDuringDnd,
            pauseShortsDuringDnd = cfg.pauseShortsDuringDnd,
            repeatUrgencyBreakthrough = cfg.repeatUrgencyBreakthrough,
            scheduledSummaryEnabled = cfg.scheduledSummaryEnabled,
            scheduledSummaryLabel = cfg.scheduledSummaryTimes.joinToString(", ").ifBlank { "20:00" },
            shareFocusStatusInComms = cfg.shareFocusStatusInComms,
            deviceOptedOut = st.deviceOptedOut,
            german = isDe,
        ),
        callbacks = FocusDndSettingsCallbacks(
            onEnabledChange = { v ->
                CevlonDndCoordinator.updateConfig { it.copy(enabled = v) }
                if (v && !CevlonDndCoordinator.hasNotificationPolicyAccess()) {
                    CevlonDndCoordinator.openPolicyAccessSettings()
                    onMessage(if (isDe) "Bitte DND-Zugriff erlauben" else "Please grant DND policy access")
                }
            },
            onFocusModeSelect = { id -> CevlonDndCoordinator.updateConfig { it.copy(defaultFocusMode = FocusMode.fromWire(id)) } },
            onQuickOverride = { act ->
                CevlonDndCoordinator.applyOverride(act)
                onMessage(if (isDe) "Fokus aktualisiert ($act)" else "Focus updated ($act)")
            },
            onHolidayRegionSelect = { reg -> CevlonDndCoordinator.updateConfig { it.copy(holidayRegion = reg) } },
            onUseHaHolidaysChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(useHaHolidays = v) } },
            onWindDownMinutesChange = { m -> CevlonDndCoordinator.updateConfig { it.copy(windDownMinutes = m) } },
            onAndroidFilterModeSelect = { m -> CevlonDndCoordinator.updateConfig { it.copy(androidFilterMode = AndroidDndFilterMode.fromWire(m)) } },
            onSyncOsDndChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(syncOsDnd = v) } },
            onBidirectionalOsSyncChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(bidirectionalOsSync = v) } },
            onCalmHomeEnabledChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(calmHomeEnabled = v) } },
            onVisualCalmTintEnabledChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(visualCalmTintEnabled = v) } },
            onSuppressWellbeingChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(suppressWellbeingDuringDnd = v) } },
            onPauseShortsChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(pauseShortsDuringDnd = v) } },
            onRepeatUrgencyChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(repeatUrgencyBreakthrough = v) } },
            onScheduledSummaryChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(scheduledSummaryEnabled = v) } },
            onShareFocusStatusChange = { v -> CevlonDndCoordinator.updateConfig { it.copy(shareFocusStatusInComms = v) } },
            onDeviceOptOutChange = { v -> CevlonDndCoordinator.setDeviceOptOut(v) },
        ),
    )
}
