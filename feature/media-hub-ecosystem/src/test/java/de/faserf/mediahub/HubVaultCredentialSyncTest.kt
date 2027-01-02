// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub

import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.CredentialStorage
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediahub.accounts.applySyncedSecretsToVault
import de.faserf.mediahub.accounts.parseSyncAccountsSecrets
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HubVaultCredentialSyncTest {

    private class FakeStorage : CredentialStorage {
        private val map = linkedMapOf<String, String>()
        override fun getString(key: String): String? = map[key]
        override fun putString(key: String, value: String) {
            map[key] = value
        }
        override fun remove(key: String) {
            map.remove(key)
        }
        override fun clearAll() {
            map.clear()
        }
    }

    @Test
    fun parseAndHydrateEmptyTvVault() {
        val raw = """
            {
              "revision": 7,
              "accounts": {
                "spotify": {
                  "enabled": true,
                  "deleted": false,
                  "display_name": "Test Spotify",
                  "metadata": {"product": "premium", "avatar_url": "https://img.example/s.png"},
                  "credentials": {"sp_dc": "sp_dc=ABCDEF1234567890XYZ"}
                },
                "youtube_music": {
                  "enabled": true,
                  "deleted": false,
                  "display_name": "Test YTM",
                  "metadata": {"avatar_url": "https://img.example/y.png"},
                  "credentials": {"cookie": "SID=abc; SAPISID=xyz", "oauth_json": "{\"access_token\":\"tok1\",\"refresh_token\":\"ref1\"}"}
                }
              }
            }
        """.trimIndent()

        val parsed = parseSyncAccountsSecrets(raw)
        assertTrue(parsed.ok)
        assertEquals(7, parsed.revision)

        val vault = MusicCredentialVault(FakeStorage())
        val updated = applySyncedSecretsToVault(vault, parsed)
        assertEquals(listOf("spotify", "youtube_music"), updated)

        val sp = vault.readSpotify()!!
        assertEquals("ABCDEF1234567890XYZ", sp.spDc)
        assertEquals("Test Spotify", sp.displayName)
        assertTrue(sp.isPremium)
        assertEquals(AccountTier.PREMIUM, sp.tier)

        val yt = vault.readYouTube()!!
        assertEquals("SID=abc; SAPISID=xyz", yt.cookieHeader)
        assertEquals("tok1", yt.accessToken)
        assertEquals("ref1", yt.refreshToken)
        assertEquals("Test YTM", yt.displayName)

        // Second apply with identical payload reports no change
        assertTrue(applySyncedSecretsToVault(vault, parsed).isEmpty())
    }

    @Test
    fun ignoresDeletedAndDisabledAccountsAndMalformedJson() {
        val bad = parseSyncAccountsSecrets("{not json")
        assertFalse(bad.ok)
        val vault = MusicCredentialVault(FakeStorage())
        assertTrue(applySyncedSecretsToVault(vault, bad).isEmpty())

        val deleted = """
            {
              "revision": 2,
              "accounts": {
                "spotify": {"enabled": true, "deleted": true, "credentials": {"sp_dc": "12345678901234567890"}},
                "youtube_music": {"enabled": false, "deleted": false, "credentials": {"cookie": "SID=abc"}}
              }
            }
        """.trimIndent()
        val parsed = parseSyncAccountsSecrets(deleted)
        assertTrue(parsed.ok)
        assertTrue(applySyncedSecretsToVault(vault, parsed).isEmpty())
        assertEquals(null, vault.readSpotify())
        assertEquals(null, vault.readYouTube())
    }
}
