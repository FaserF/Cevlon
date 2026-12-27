// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TvCompanionQaRoutesTest {
    @Test
    fun protectedPackagesRefusedForReset() {
        assertTrue(TvCompanionQaRoutes.isProtectedPackage("de.fabiseitz.launcher"))
        assertTrue(TvCompanionQaRoutes.isProtectedPackage("com.android.systemui"))
        assertFalse(TvCompanionQaRoutes.isProtectedPackage("org.jellyfin.androidtv"))
    }

    @Test
    fun buildLaunchIntentCommandValidatesAndRejectsInjection() {
        assertEquals(
            "am start -W -n org.example.app/.MainActivity",
            TvCompanionQaRoutes.buildLaunchIntentCommand("org.example.app/.MainActivity", "", "", ""),
        )
        assertEquals(
            "am start -W -a android.intent.action.VIEW -d 'https://example.com/test'",
            TvCompanionQaRoutes.buildLaunchIntentCommand("", "android.intent.action.VIEW", "https://example.com/test", ""),
        )
        assertNull(TvCompanionQaRoutes.buildLaunchIntentCommand("bad;rm -rf /", "", "", ""))
        assertNull(TvCompanionQaRoutes.buildLaunchIntentCommand("", "", "", ""))
    }

    @Test
    fun parsersExtractTotalTimeAndPerfStats() {
        assertEquals(412, TvCompanionQaRoutes.parseTotalTimeMs("Status: ok\nTotalTime: 412\nWaitTime: 420"))
        val perf = TvCompanionQaRoutes.parsePerfStats(
            "TOTAL PSS:   102400   TOTAL RSS: 150000",
            "Total frames rendered: 120\nJanky frames: 6 (5.00%)",
        )
        assertEquals(100.0, perf.getDouble("pss_mb"), 0.01)
        assertEquals(120, perf.getInt("total_frames"))
        assertEquals(6, perf.getInt("janky_frames"))
        assertEquals(5.0, perf.getDouble("janky_pct"), 0.01)
    }

    @Test
    fun findMatchingNodeMatchesTextAndResId() {
        val tree = JSONObject().put(
            "nodes",
            JSONArray()
                .put(JSONObject().put("text", "Sign in").put("res_id", "btn_login")),
        )
        assertNotNull(TvCompanionQaRoutes.findMatchingNode(tree, "text", "sign"))
        assertNotNull(TvCompanionQaRoutes.findMatchingNode(tree, "res_id", "btn_login"))
        assertNull(TvCompanionQaRoutes.findMatchingNode(tree, "text", "missing"))
    }

    @Test
    fun buildPermissionCommandValidatesInputs() {
        assertEquals(
            "pm grant org.example.app android.permission.POST_NOTIFICATIONS",
            TvCompanionQaRoutes.buildPermissionCommand("grant", "org.example.app", "android.permission.POST_NOTIFICATIONS"),
        )
        assertNull(TvCompanionQaRoutes.buildPermissionCommand("delete", "org.example.app", "android.permission.DUMP"))
        assertNull(TvCompanionQaRoutes.buildPermissionCommand("grant", "bad;pkg", "android.permission.DUMP"))
    }
}
