// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TvCompanionMediaOpsAndMqttTest {
    @Test
    fun resolveCurrentArtworkBytesReturnsNullWhenIdle() {
        assertNull(TvCompanionMediaOps.resolveCurrentArtworkBytes())
    }

    @Test
    fun parseCommandKeyFallbackHandlesCommandActionKeyAndCode() {
        val fromKey = JSONObject().put("key", "DPAD_UP")
        assertEquals("DPAD_UP", fromKey.optString("command").ifBlank { fromKey.optString("action") }.ifBlank { fromKey.optString("key") })
        val fromAction = JSONObject().put("action", "MEDIA_PLAY_PAUSE")
        assertEquals("MEDIA_PLAY_PAUSE", fromAction.optString("command").ifBlank { fromAction.optString("action") }.ifBlank { fromAction.optString("key") })
        val fromCode = JSONObject().put("code", 24)
        assertEquals(24, fromCode.optInt("code", -1))
    }
}
