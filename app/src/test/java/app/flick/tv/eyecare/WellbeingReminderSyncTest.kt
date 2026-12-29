// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.eyecare

import de.faserf.notify.wellbeing.PresenceSuppression
import de.faserf.notify.wellbeing.WellbeingKind
import de.faserf.notify.wellbeing.WellbeingReminderEngine
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WellbeingReminderSyncTest {

    @Test
    fun freshDefaultsAreOptInAndV2PreservesCustomIntervals() {
        val fresh = WellbeingReminderSync(baseUrlProvider = { "" }, authTokenProvider = { "" })
        val arr = fresh.snapshotJson().getJSONArray("reminders")
        for (i in 0 until arr.length()) {
            assertEquals(false, arr.getJSONObject(i).getBoolean("enabled"))
        }

        // Custom v2 interval (e.g., 25m on TV) must NEVER be silently clamped to 90m/120m.
        val customV2 = """
            {"schema_version": 2, "last_interactive_ms": ${System.currentTimeMillis()}, "reminders": [
                {"kind": "eye_care_20_20_20", "enabled": true, "interval_min": 25, "elapsed_min": 5, "snooze_min": 10},
                {"kind": "stand_up", "enabled": true, "interval_min": 40, "elapsed_min": 0, "snooze_min": 15}
            ]}
        """.trimIndent()
        val tv = WellbeingReminderSync(baseUrlProvider = { "" }, authTokenProvider = { "" }, loadJson = { customV2 }, isTv = true)
        val snap = tv.snapshotJson().getJSONArray("reminders")
        val byKind = (0 until snap.length()).map(snap::getJSONObject).associateBy { it.getString("kind") }
        assertEquals(25, byKind.getValue("eye_care_20_20_20").getInt("interval_min"))
        assertEquals(true, byKind.getValue("eye_care_20_20_20").getBoolean("enabled"))
        assertEquals(10, byKind.getValue("eye_care_20_20_20").getInt("snooze_min"))
        assertEquals(40, byKind.getValue("stand_up").getInt("interval_min"))
    }

    @Test
    fun persistenceRoundTripsCooldownSnoozeAndElapsedAcrossRestarts() {
        var stored: String? = null
        val enabledV2 = """
            {"schema_version": 2, "last_interactive_ms": 1000000, "reminders": [
                {"kind": "stand_up", "enabled": true, "interval_min": 60, "elapsed_min": 0, "snooze_min": 15, "daily_cap": 4},
                {"kind": "eye_care_20_20_20", "enabled": true, "interval_min": 30, "elapsed_min": 0, "snooze_min": 15, "daily_cap": 4}
            ]}
        """.trimIndent()
        val sync1 = WellbeingReminderSync(
            baseUrlProvider = { "" },
            authTokenProvider = { "" },
            persistJson = { stored = it },
            loadJson = { stored ?: enabledV2 },
        )
        val nowMs = 1_000_000L
        val due = sync1.evaluateTick(deltaMinutes = 65, nowMs = nowMs, suppression = PresenceSuppression(dayKey = "2026-12-29"), isGerman = true)
        assertEquals(1, due.size)
        assertEquals("wellbeing_break_unified", due.first().id)
        assertEquals("wb:ack:stand_up,eye_care_20_20_20", due.first().actions.first().id)
        assertEquals("wb:snooze:stand_up,eye_care_20_20_20:15", due.first().actions[1].id)
        val parsed = WellbeingReminderEngine.parseActionFull(due.first().actions[1].id)!!
        assertEquals("snooze", parsed.verb)
        assertEquals(15, parsed.snoozeMinutes)

        sync1.acknowledge(WellbeingKind.STAND_UP, minCooldownMinutes = 30, nowMs = nowMs)
        sync1.snooze(WellbeingKind.EYE_CARE_20_20_20, snoozeMinutes = 15, nowMs = nowMs)

        val sync2 = WellbeingReminderSync(baseUrlProvider = { "" }, authTokenProvider = { "" }, persistJson = { stored = it }, loadJson = { stored })
        val snap = sync2.snapshotJson().getJSONArray("reminders")
        val standUp = (0 until snap.length()).map(snap::getJSONObject).first { it.getString("kind") == "stand_up" }
        assertEquals(0, standUp.getInt("elapsed_min"))
        assertEquals(nowMs + 30L * 60_000L, standUp.getLong("cooldown_until_ms"))
    }

    @Test
    fun remoteSnapshotSyncAppliesConfigAndInvokesRemoteDismissCallback() {
        var dismissed = 0
        val sync = WellbeingReminderSync(
            baseUrlProvider = { "" },
            authTokenProvider = { "" },
            onRemoteDismissed = { dismissed++ },
        )
        val remote = JSONObject(
            """
            {
              "total_screen_minutes": 48,
              "by_platform": {"phone": 20, "desktop": 28},
              "ha_context": {"is_dark_outside": true, "sunset_min": 1005, "ha_connected": true},
              "config": {
                "enabled": true,
                "tv_edge_dot_enabled": true,
                "reminders": {"eye_care_20_20_20": {"enabled": true, "interval_min": 25, "snooze_min": 10, "daily_cap": 6, "max_tier": "standard", "escalate_opt_in": false}}
              },
              "reminders": {"eye_care_20_20_20": {"active_minutes": 0, "last_ack_at": 1700000000.0, "snoozed_until": 0.0}}
            }
            """.trimIndent(),
        )
        sync.applyRemoteSnapshotJson(remote, isAckOrSnoozeEvent = true)
        assertEquals(1, dismissed)
        assertEquals(48, sync.todayScreenMinutes.value)
        assertEquals(1005, sync.haContext.value.sunsetMinuteOfDay)
        assertEquals(true, sync.haContext.value.isDarkOutside)
        assertTrue(sync.todaySummaryText.value.contains("phone: 20m"))
        assertTrue(sync.tvEdgeDotEnabled())
    }

    @Test
    fun phoneAndTvBothUseUnifiedNativeNotificationsNeverCustomOverlay() {
        assertEquals(false, EyeCareBreakOverlayPresenter.shouldUseCustomOverlay(isTv = false))
        assertEquals(false, EyeCareBreakOverlayPresenter.shouldUseCustomOverlay(isTv = true))
        val rc0 = de.faserf.notify.android.RichNotificationDispatcher.safeActionRequestCode("wb".hashCode(), "wellbeing_break_unified", "wb:ack:eye_care_20_20_20", 0)
        val rc1 = de.faserf.notify.android.RichNotificationDispatcher.safeActionRequestCode("wb".hashCode(), "wellbeing_break_unified", "wb:snooze:eye_care_20_20_20:15", 1)
        assertTrue(rc0 >= 0 && rc1 >= 0 && rc0 != rc1)
    }
}
