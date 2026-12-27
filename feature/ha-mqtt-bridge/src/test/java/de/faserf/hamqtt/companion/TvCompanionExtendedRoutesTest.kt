// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TvCompanionExtendedRoutesTest {
    @Test
    fun redactTextMasksSecretsAndOtps() {
        assertEquals("[REDACTED]", TvCompanionExtendedRoutes.redactText("Enter password now"))
        assertEquals("[REDACTED]", TvCompanionExtendedRoutes.redactText("bearer abc123def456"))
        assertEquals("[REDACTED_NUMERIC]", TvCompanionExtendedRoutes.redactText("Code 123456"))
        assertEquals("Hello World", TvCompanionExtendedRoutes.redactText("Hello World"))
    }

    @Test
    fun redactUiJsonRedactsNestedPasswordFields() {
        val tree = JSONObject()
            .put(
                "nodes",
                JSONArray().put(
                    JSONObject()
                        .put("text", "secret-val")
                        .put("is_password", true),
                ).put(
                    JSONObject()
                        .put("text", "Settings"),
                ),
            )
        val out = TvCompanionExtendedRoutes.redactUiJson(tree) as JSONObject
        val nodes = out.getJSONArray("nodes")
        assertEquals("[REDACTED]", nodes.getJSONObject(0).getString("text"))
        assertEquals("Settings", nodes.getJSONObject(1).getString("text"))
    }

    @Test
    fun sanitizeLogcatCommandClampsAndValidates() {
        assertEquals("logcat -d -t 500", TvCompanionExtendedRoutes.sanitizeLogcatCommand(9999, "", ""))
        assertEquals("logcat -d -t 1", TvCompanionExtendedRoutes.sanitizeLogcatCommand(0, "", ""))
        assertEquals(
            "logcat -d -t 80 Cevlon:V *:S",
            TvCompanionExtendedRoutes.sanitizeLogcatCommand(80, "Cevlon", ""),
        )
        assertEquals(
            "logcat -d -t 40",
            TvCompanionExtendedRoutes.sanitizeLogcatCommand(40, "bad;rm -rf /", ""),
        )
    }

    @Test
    fun gatedPhoneMethodsRequireApproval() {
        assertTrue(TvCompanionExtendedRoutes.isGatedPhoneMethod("sms_send"))
        assertTrue(TvCompanionExtendedRoutes.isGatedPhoneMethod("place_call"))
        assertTrue(TvCompanionExtendedRoutes.isGatedPhoneMethod("file_delete"))
        assertFalse(TvCompanionExtendedRoutes.isGatedPhoneMethod("telemetry"))
        assertFalse(TvCompanionExtendedRoutes.isGatedPhoneMethod("notification_list"))
    }
}
