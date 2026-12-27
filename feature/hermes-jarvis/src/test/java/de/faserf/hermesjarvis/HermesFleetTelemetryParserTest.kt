package de.faserf.hermesjarvis

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HermesFleetTelemetryParserTest {
    @Test
    fun parsesLiveQuotasAndPaseoAgents() {
        val quotas = """
            {
              "nodes": {
                "oracle": {"active_account": "acct-a", "quota_exhausted": false, "gemini_weekly_rem": 80},
                "dell": {"active_account": "acct-b", "quota_exhausted": false, "gemini_weekly_rem": 64},
                "ha": {"active_account": "acct-c", "quota_exhausted": true, "gemini_weekly_rem": 100}
              }
            }
        """.trimIndent()
        val paseo = """
            {
              "agents": [
                {"id": "a1", "status": "running"},
                {"id": "a2", "status": "working"},
                {"id": "a3", "status": "waiting_permission"}
              ]
            }
        """.trimIndent()

        val ui = parseFleetTelemetrySummary(quotas, paseo)
        assertTrue(ui.agyHealthy)
        assertEquals("Min 64% · 2/3 aktiv", ui.agySubtitle)
        assertTrue(ui.paseoActive)
        assertEquals("2 aktiv · 1 warten", ui.paseoSubtitle)
        assertTrue(ui.nodesOnline)
        assertEquals("2/3 Nodes bereit", ui.nodesSubtitle)
    }

    @Test
    fun handlesPartialPayloadWithoutQuotaNumbers() {
        val quotas = """{"nodes": {"oracle": {"active_account": "acct-a", "quota_exhausted": false}}}"""
        val paseo = """{"agents": [{"id": "a1", "status": "idle"}]}"""

        val ui = parseFleetTelemetrySummary(quotas, paseo)
        assertTrue(ui.agyHealthy)
        assertEquals("1/1 Accounts aktiv", ui.agySubtitle)
        assertFalse(ui.paseoActive)
        assertEquals("1 Agenten · bereit", ui.paseoSubtitle)
    }

    @Test
    fun fallsBackGracefullyWhenOfflineOrInvalid() {
        val ui = parseFleetTelemetrySummary(null, "{bad json")
        assertFalse(ui.agyHealthy)
        assertEquals("Offline / Hub prüfen", ui.agySubtitle)
        assertFalse(ui.paseoActive)
        assertEquals("Keine Live-Daten", ui.paseoSubtitle)
        assertFalse(ui.nodesOnline)
        assertEquals("Hub offline", ui.nodesSubtitle)
    }
}
