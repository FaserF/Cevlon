// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.provision

import de.faserf.cinemaproto.vault.MediaServerKind
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbProvisioningPolicyTest {
    @Test
    fun callerUidGateAllowsOnlyRootAndShell() {
        assertTrue(AdbProvisioningPolicy.isCallerUidAllowed(0))
        assertTrue(AdbProvisioningPolicy.isCallerUidAllowed(2000))
        assertFalse(AdbProvisioningPolicy.isCallerUidAllowed(1000))
        assertFalse(AdbProvisioningPolicy.isCallerUidAllowed(10123))
        assertFalse(AdbProvisioningPolicy.isCallerUidAllowed(-1))
    }

    @Test
    fun tempPathConfinementRejectsOutsidePathsAndTraversal() {
        assertTrue(AdbProvisioningPolicy.isAllowedTempPath("/data/local/tmp/cevlon_prov_1.json"))
        assertFalse(AdbProvisioningPolicy.isAllowedTempPath("/data/local/tmp/"))
        assertFalse(AdbProvisioningPolicy.isAllowedTempPath("/data/local/tmp/../secret.json"))
        assertFalse(AdbProvisioningPolicy.isAllowedTempPath("/sdcard/Download/prov.json"))
        assertFalse(AdbProvisioningPolicy.isAllowedTempPath("/data/data/app.flick.tv/prefs.xml"))
    }

    @Test
    fun normalizeHubBaseUrlValidatesSchemeAndTrimsSlash() {
        assertEquals("https://hub.example.org", AdbProvisioningPolicy.normalizeHubBaseUrl("https://hub.example.org/"))
        assertEquals("http://127.0.0.1:8090", AdbProvisioningPolicy.normalizeHubBaseUrl("http://127.0.0.1:8090///"))
        assertNull(AdbProvisioningPolicy.normalizeHubBaseUrl("ftp://hub.example.org"))
        assertNull(AdbProvisioningPolicy.normalizeHubBaseUrl("   "))
    }

    @Test
    fun parseCinemaServersParsesValidEntriesAndSkipsEmpty() {
        val arr = JSONArray().apply {
            put(
                JSONObject().apply {
                    put("name", "Primary")
                    put("kind", "jellyfin")
                    put("base_urls", JSONArray().put("https://media.example.org/"))
                    put("token", "tok-1")
                    put("user_id", "u-1")
                    put("seerr_url", "https://seerr.example.org/")
                    put("seerr_api_key", "sk-1")
                },
            )
            put(
                JSONObject().apply {
                    put("id", "emby-2")
                    put("name", "Secondary")
                    put("kind", "emby")
                    put("url", "https://media2.example.org")
                },
            )
            put(JSONObject().apply { put("name", "Missing URL") })
        }
        val parsed = AdbProvisioningPolicy.parseCinemaServers(arr)
        assertEquals(2, parsed.size)
        assertEquals("Primary", parsed[0].name)
        assertEquals(MediaServerKind.JELLYFIN, parsed[0].kind)
        assertEquals(listOf("https://media.example.org"), parsed[0].normalizedBaseUrls)
        assertEquals("https://seerr.example.org", parsed[0].seerrUrl)
        assertEquals("emby-2", parsed[1].id)
        assertEquals(MediaServerKind.EMBY, parsed[1].kind)
        assertEquals(listOf("https://media2.example.org"), parsed[1].normalizedBaseUrls)
    }
}
