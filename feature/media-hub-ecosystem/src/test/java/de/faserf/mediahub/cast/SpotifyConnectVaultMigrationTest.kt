// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.cast

import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.InMemoryCredentialStorage
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SpotifySessionData
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyConnectVaultMigrationTest {
    @Test
    fun connectReceiverDisabledOnFreeTierAndAllowedOnPremium() {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        vault.saveSpotify(SpotifySessionData(spDc = "free-session-token", tier = AccountTier.FREE))
        assertFalse(FreeTierContentPolicy.shouldEnableSpotifyConnectReceiver(vault.readSpotify()!!.effectiveTier))

        vault.saveSpotify(SpotifySessionData(spDc = "premium-session-token", tier = AccountTier.PREMIUM))
        assertTrue(FreeTierContentPolicy.shouldEnableSpotifyConnectReceiver(vault.readSpotify()!!.effectiveTier))
    }

    @Test
    fun librespotBlobStoredAndClearedInsideVault() {
        val vault = MusicCredentialVault(InMemoryCredentialStorage())
        val blob = """{"username":"u","credentials":"enc","type":"AUTHENTICATION_STORED_SPOTIFY_CREDENTIALS"}"""
        vault.saveLibrespotCredsBlob(blob)
        assertTrue(vault.readLibrespotCredsBlob() == blob)
        vault.clearLibrespotCredsBlob()
        assertTrue(vault.readLibrespotCredsBlob() == null)
    }
}
