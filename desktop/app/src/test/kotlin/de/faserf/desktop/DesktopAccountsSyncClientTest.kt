// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop

import de.faserf.desktop.state.DesktopAccountsSyncClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopAccountsSyncClientTest {
    @Test
    fun parsesHubStatusCorrectly() {
        val json = JSONObject(
            """
            {
              "ok": true,
              "authenticated": true,
              "user": { "user_id": "oidc:alice", "display_name": "Alice" },
              "connected_count": 1,
              "total_providers": 4,
              "oauth_configured": { "spotify": false, "youtube": true },
              "providers": {
                "github": { "connected": true, "username": "alice_gh", "auth_mode": "device_flow" }
              }
            }
            """.trimIndent(),
        )
        val snap = DesktopAccountsSyncClient.parseHubStatus(json)
        assertTrue(snap.authenticated)
        assertEquals(1, snap.connectedCount)
        assertEquals("Alice", snap.userDisplayName)
        assertFalse(snap.spotifyOAuthConfigured)
        assertTrue(snap.youtubeOAuthConfigured)
        assertTrue(snap.providers["github"]?.connected == true)
        assertFalse(snap.providers["spotify"]?.connected == true)
    }

    @Test
    fun parsesDeviceStartWithMinimumInterval() {
        val start = DesktopAccountsSyncClient.parseDeviceStart(
            JSONObject()
                .put("device_code", "dc_9")
                .put("user_code", "EFGH-5678")
                .put("interval", 1),
            "https://github.com/login/device",
        )
        assertTrue(start.ok)
        assertEquals("EFGH-5678", start.userCode)
        assertEquals(5L, start.intervalSeconds)
        assertEquals("https://github.com/login/device", start.verificationUrl)
    }
}
