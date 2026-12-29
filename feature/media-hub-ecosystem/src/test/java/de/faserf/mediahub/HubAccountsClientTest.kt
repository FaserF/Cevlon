// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub

import de.faserf.mediahub.accounts.HubAccountsClient
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HubAccountsClientTest {
    @Test
    fun extractsSpotifySpDcFromRawOrHeader() {
        assertEquals("abc123def4567890", HubAccountsClient.extractSpotifySpDc("abc123def4567890"))
        assertEquals("xyz9876543210123", HubAccountsClient.extractSpotifySpDc("foo=bar; sp_dc=xyz9876543210123; sp_t=1"))
        assertEquals("", HubAccountsClient.extractSpotifySpDc("foo=bar; baz=qux"))
    }

    @Test
    fun detectsYouTubeAuthCookies() {
        assertTrue(HubAccountsClient.hasYouTubeAuthCookies("SAPISID=abc/123; PREF=tz=UTC"))
        assertTrue(HubAccountsClient.hasYouTubeAuthCookies("__Secure-3PAPISID=tok"))
        assertTrue(HubAccountsClient.hasYouTubeAuthCookies("LOGIN_INFO=something"))
        assertFalse(HubAccountsClient.hasYouTubeAuthCookies("PREF=tz=UTC; VISITOR_INFO1_LIVE=xyz"))
    }

    @Test
    fun buildsTvHandoffUrlCorrectly() {
        assertEquals(
            "https://hub.example.test/#media?tab=accounts&connect=spotify",
            HubAccountsClient.buildTvHandoffUrl("https://hub.example.test/", "spotify"),
        )
        assertEquals("", HubAccountsClient.buildTvHandoffUrl("", "spotify"))
    }

    @Test
    fun parsesAuthenticatedAndUnauthenticatedSnapshots() {
        val raw = """
            {
              "ok": true,
              "authenticated": true,
              "user": { "user_id": "oidc:alice", "display_name": "Alice" },
              "connected_count": 2,
              "total_providers": 4,
              "hub_public_url": "https://hub.example.test",
              "oauth_configured": { "spotify": true, "youtube": false },
              "providers": {
                "spotify": { "connected": true, "display_name": "Alice SP", "auth_mode": "sp_dc" },
                "github": { "connected": true, "username": "alice", "auth_mode": "device_flow" }
              }
            }
        """.trimIndent()
        val snap = HubAccountsClient.parseStatusSnapshot(raw)
        assertTrue(snap.authenticated)
        assertEquals(2, snap.connectedCount)
        assertEquals("Alice", snap.userDisplayName)
        assertTrue(snap.spotifyOAuthConfigured)
        assertFalse(snap.youtubeOAuthConfigured)
        assertTrue(snap.providers["spotify"]?.connected == true)
        assertFalse(snap.providers["youtube"]?.connected == true)
    }

    @Test
    fun parsesDeviceStartWithMinimumInterval() {
        val json = JSONObject()
            .put("device_code", "dc_1")
            .put("user_code", "ABCD-1234")
            .put("verification_uri", "https://github.com/login/device")
            .put("interval", 2)
        val start = HubAccountsClient.parseDeviceStart(json, "https://fallback")
        assertEquals("ABCD-1234", start.userCode)
        assertEquals(5L, start.intervalSeconds)
        assertEquals("https://github.com/login/device", start.verificationUrl)
    }
}
