// SPDX-License-Identifier: MIT
package de.faserf.hermesjarvis

import de.faserf.common.DreamNowPlayingSnapshot
import de.faserf.wallpaperstyle.MediaPlaybackStatus
import de.faserf.wallpaperstyle.MediaWallpaperSource
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesTvDreamParityTest {
    @Test fun readyProbeJsRequiresAmbientReadyFlagAndNoSpinner() {
        assertTrue(HA_READY_PROBE_JS.contains("smarthome-launcher-ambient-card"))
        assertTrue(HA_READY_PROBE_JS.contains("window.__faserfAmbientReady===true"))
        assertTrue(HA_READY_PROBE_JS.contains("ha-circular-progress"))
        assertTrue(DOUBLE_RAF_SETTLE_JS.contains("requestAnimationFrame"))
    }

    @Test fun parseAmbientSnapshotReadsHaSsotPayload() {
        val json = JSONObject()
            .put("ok", true)
            .put("is_auto", true)
            .put("scenario", "energy")
            .put(
                "commute",
                JSONObject()
                    .put("value", "4")
                    .put("unit", "min")
                    .put("formatted", "S1 in 4 min")
                    .put("delayed", false)
                    .put("cancelled", false),
            )
            .put(
                "weather",
                JSONObject()
                    .put("formatted", "5.3°C")
                    .put("subtitle", "Partly cloudy")
                    .put("condition", "partlycloudy")
                    .put("location", "Berlin")
                    .put("warning", "Sturmwarnung Stufe 2")
                    .put(
                        "hourly_forecast",
                        JSONArray().put(
                            JSONObject().put("time", "14:00").put("icon", "☀️").put("temp", "20°C"),
                        ),
                    ),
            )
            .put(
                "energy",
                JSONObject()
                    .put("value", "2150")
                    .put("unit", "W")
                    .put("watts", 2150)
                    .put("lights_count", 2)
                    .put("active_lights", JSONArray().put("Living Room").put("Kitchen")),
            )
            .put(
                "media",
                JSONObject()
                    .put("entity_id", "media_player.tv")
                    .put("title", "Interstellar")
                    .put("artist", "Hans Zimmer")
                    .put("source", "Jellyfin")
                    .put("state", "paused")
                    .put("position_sec", 60)
                    .put("duration_sec", 600),
            )
            .put(
                "insights",
                JSONArray().put(
                    JSONObject()
                        .put("category", "SMART HOME")
                        .put("icon", "⚡")
                        .put("title", "Peak load")
                        .put("subtitle", "Dishwasher running")
                        .put("accent_hex", "#34D399"),
                ),
            )
            .put("kpis", JSONArray().put("⚡ 2150 W").put("💡 2 Lights"))

        val parsed = HermesTvDreamSnapshotParser.parseAmbientSnapshot(json, TvDreamSettings())
        assertEquals("5.3°C", parsed.weatherFormatted)
        assertEquals("Partly cloudy", parsed.weatherSubtitle)
        assertEquals("Berlin", parsed.location)
        assertEquals(1, parsed.hourlyForecast.size)
        assertEquals("S1 in 4 min", parsed.commuteStatus)
        assertEquals("Sturmwarnung Stufe 2", parsed.warning)
        assertEquals(2150, parsed.powerWatts)
        assertEquals(listOf("Living Room", "Kitchen"), parsed.activeLights)
        assertEquals(listOf("Interstellar"), parsed.mediaPlaying)
        assertEquals("energy", parsed.scenarioOverride)
        assertEquals(1, parsed.insights.size)
        assertEquals(2, parsed.kpis.size)
        assertFalse(parsed.isFallback)
    }

    @Test fun mediaHeroUiModelSupportsPlayingAndPausedStates() {
        val playing = DreamNowPlayingSnapshot(
            title = "Interstellar",
            artist = "Hans Zimmer",
            album = "Original Soundtrack",
            packageName = "org.jellyfin.mobile",
            artworkUrl = "https://example.invalid/poster.jpg",
            lyricLine = "Stay",
            positionMs = 65_000L,
            durationMs = 130_000L,
            isPlaying = true,
            source = MediaWallpaperSource.INTEGRATED_CINEMA,
            playbackStatus = MediaPlaybackStatus.PLAYING,
        )
        val playingModel = buildMediaHeroUiModel(playing, enabled = true, showLyrics = true)
        assertNotNull(playingModel)
        assertEquals("Jellyfin", playingModel!!.sourceBadge)
        assertEquals("PLAYING", playingModel.statusLabel)
        assertTrue(playingModel.isPlaying)
        assertEquals("Hans Zimmer • Original Soundtrack", playingModel.subtitle)
        assertEquals(0.5f, playingModel.progressFraction, 0.01f)
        assertEquals("1:05", playingModel.positionLabel)
        assertEquals("2:10", playingModel.durationLabel)
        assertEquals("Stay", playingModel.lyricLine)

        val paused = playing.copy(isPlaying = false, playbackStatus = MediaPlaybackStatus.PAUSED)
        val pausedModel = buildMediaHeroUiModel(paused, enabled = true, showLyrics = false)
        assertNotNull(pausedModel)
        assertEquals("PAUSED", pausedModel!!.statusLabel)
        assertFalse(pausedModel.isPlaying)
        assertEquals("", pausedModel.lyricLine)

        val stopped = playing.copy(isPlaying = false, playbackStatus = MediaPlaybackStatus.STOPPED)
        assertNull(buildMediaHeroUiModel(stopped, enabled = true, showLyrics = true))
        assertNull(buildMediaHeroUiModel(playing, enabled = false, showLyrics = true))
    }

    @Test fun parseAmbientSnapshotExtractsAgyPinnedAlertsAndGreenDigest() {
        val json = JSONObject()
            .put("ok", true)
            .put("spotlight_stage", JSONObject().put("agy_digest_count", 3))
            .put(
                "active_notices",
                JSONArray()
                    .put(
                        JSONObject()
                            .put("id", "agy:s1")
                            .put("topic", "antigravity")
                            .put("triage_tier", "urgent")
                            .put("badge", "AGY FRAGE")
                            .put("title", "AGY Rückfrage (Oracle)")
                            .put("message", "Deploy freigeben?")
                            .put("accent_hex", "#F59E0B"),
                    )
                    .put(
                        JSONObject()
                            .put("id", "agy_digest:done")
                            .put("replace_tag", "agy_digest:done")
                            .put("topic", "antigravity")
                            .put("triage_tier", "low")
                            .put("occurrence_count", 4)
                            .put("accent_hex", "#10B981"),
                    ),
            )
        val parsed = HermesTvDreamSnapshotParser.parseAmbientSnapshot(json, TvDreamSettings())
        assertEquals(4, parsed.agyDigestCount)
        assertEquals(1, parsed.pinnedAlerts.size)
        assertEquals("#F59E0B", parsed.pinnedAlerts.first().accentHex)
        assertEquals("AGY FRAGE", parsed.pinnedAlerts.first().category)
    }

    @Test fun formatMediaTimeHandlesHoursAndMinutes() {
        assertEquals("0:05", formatMediaTimeMs(5_000L))
        assertEquals("3:42", formatMediaTimeMs(222_000L))
        assertEquals("1:02:03", formatMediaTimeMs(3_723_000L))
    }

    @Test fun parseDreamKpiPillStripsEmojisAndBareArrows() {
        val energy = parseDreamKpiPill("⚡ 104 W")
        assertEquals("energy", energy.kind)
        assertEquals("104 W", energy.label)

        val lights = parseDreamKpiPill("💡 1")
        assertEquals("light", lights.kind)
        assertEquals("1", lights.label)

        val transit = parseDreamKpiPill("🚆 → MUC: 7 min (+5)")
        assertEquals("transit", transit.kind)
        assertEquals("MUC", transit.target)
        assertEquals("7 min", transit.eta)
        assertEquals("MUC · 7 min", transit.label)
        assertEquals("+5", transit.delayBadge)
        assertFalse(transit.cancelled)

        val cancelled = parseDreamKpiPill("🚆 MUC · 7 min · Ausfall")
        assertTrue(cancelled.cancelled)
    }

    @Test fun parseDwdWarningDetailsReadsStructuredPayloadAndFallback() {
        val structured = JSONObject().put(
            "warning_detail",
            JSONObject()
                .put("name", "ORKANARTIGE BÖEN")
                .put("level", 3)
                .put("timeframe", "Fr 22:00–Sa 03:00")
                .put("gusts", "90–110 km/h")
                .put("extra_count", 1)
                .put("summary_line", "90–110 km/h · Fr 22:00–Sa 03:00"),
        )
        val detail = HermesTvDreamLiveHelper.parseDwdWarningDetails(structured)
        assertNotNull(detail)
        assertEquals("ORKANARTIGE BÖEN", detail!!.name)
        assertEquals(3, detail.level)
        assertEquals(1, detail.extraCount)
        assertEquals("90–110 km/h", detail.gusts)
        assertTrue(HermesTvDreamLiveHelper.formatHaWarning(structured).contains("Stufe 3"))
    }

    @Test fun tvPrivacyDropsBankAndWindowAlertsAndEnrichesOracleWarnings() {
        assertTrue(HermesTvDreamPrivacy.isSensitiveFinanceText("DE89 3704 0044 0532 0130 00"))
        assertTrue(HermesTvDreamPrivacy.isSensitiveFinanceText("Trade Republic Order"))
        assertTrue(HermesTvDreamPrivacy.isSensitiveFinanceText("49,99 € abgebucht"))
        assertFalse(HermesTvDreamPrivacy.isSensitiveFinanceText("91 W"))
        assertFalse(HermesTvDreamPrivacy.isSensitiveFinanceText("MUC · 7 min"))

        assertTrue(HermesTvDreamPrivacy.isWindowContactAlert("Fenster offen: Küche", "Lüftung aktiv"))
        assertFalse(HermesTvDreamPrivacy.isWindowContactAlert("MCP Windows Mcp Online", "Online"))

        val haStates = org.json.JSONArray()
            .put(JSONObject().put("entity_id", "sensor.oracle_vm_status").put("state", "Idle"))
            .put(JSONObject().put("entity_id", "sensor.oracle_vm_freier_speicherplatz").put("state", "44.64").put("attributes", JSONObject().put("unit_of_measurement", "GB")))
            .put(JSONObject().put("entity_id", "sensor.oracle_vm_festplattenplatz_insgesamt").put("state", "189.78").put("attributes", JSONObject().put("unit_of_measurement", "GB")))
            .put(JSONObject().put("entity_id", "sensor.oracle_vm_speicherplatz_auslastung").put("state", "76.5").put("attributes", JSONObject().put("unit_of_measurement", "%")))
            .put(JSONObject().put("entity_id", "sensor.oracle_vm_arbeitsspeicher_auslastung").put("state", "64.9").put("attributes", JSONObject().put("unit_of_measurement", "%")))
            .put(JSONObject().put("entity_id", "sensor.oracle_vm_active_agents").put("state", "0").put("attributes", JSONObject().put("cpu_load_pct", 95.0)))
        val (detail, isSab) = HermesTvDreamPrivacy.enrichOracleWarningDetail(haStates, german = true)
        assertTrue(isSab)
        assertTrue(detail.contains("44,6/190 GB frei (77%)"))
        assertTrue(detail.contains("RAM 65%"))
        assertTrue(detail.contains("CPU 95%"))
        assertTrue(detail.contains("Status: Idle"))

        val snap = JSONObject()
            .put("active_notices", org.json.JSONArray().put(JSONObject().put("id", "tx1").put("topic", "finance").put("triage_tier", "urgent").put("title", "Sparkasse").put("message", "-10 EUR")))
            .put("alerts", org.json.JSONArray().put(JSONObject().put("title", "Fenster offen: Bad").put("detail", "Lüftung aktiv")))
            .put("kpis", org.json.JSONArray().put("⚡ 91 W").put("💳 12,00 € bezahlt"))
        val parsed = HermesTvDreamSnapshotParser.parseAmbientSnapshot(snap, TvDreamSettings())
        assertTrue(parsed.pinnedAlerts.isEmpty())
        assertTrue(parsed.insights.isEmpty())
        assertEquals(listOf("⚡ 91 W"), parsed.kpis)
    }
}
