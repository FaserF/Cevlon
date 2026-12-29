// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import de.faserf.common.FaserfLogger
import de.faserf.hamqtt.HaMqttBridgeService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvCompanionLogsRouteTest {
    @Test
    fun `faserf logger formatError never returns blank message`() {
        assertEquals("IllegalStateException", FaserfLogger.formatError(IllegalStateException()))
        assertEquals("IllegalStateException", FaserfLogger.formatError(IllegalStateException("   ")))
        assertEquals("IllegalStateException: boom", FaserfLogger.formatError(IllegalStateException("boom")))
    }

    @Test
    fun `faserf logger enriches trailing colon messages with exception type`() {
        FaserfLogger.clear()
        FaserfLogger.minLevel = FaserfLogger.Level.INFO
        FaserfLogger.w("LogsRouteTest", "Failed request:", RuntimeException())
        val snap = FaserfLogger.snapshotJson(limit = 5, minLevelFilter = FaserfLogger.Level.WARNING)
        assertTrue("Expected trailing colon message enriched with RuntimeException, got: $snap", snap.contains("Failed request: RuntimeException"))
        val counts = FaserfLogger.countsJson()
        assertTrue(counts.optInt("warning", 0) >= 1)
    }

    @Test
    fun `bridge service defaults to not running in unit test env`() {
        assertFalse(HaMqttBridgeService.isRunning())
    }
}
