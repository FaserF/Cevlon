// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.lyrics.MultiSourceLyricsClient
import de.faserf.mediacore.providers.DirectSpotifyClient
import de.faserf.mediacore.providers.DirectYtmClient
import de.faserf.mediacore.providers.OfflineFeedSnapshotStore
import de.faserf.mediacore.queue.SmartShuffleOrder
import de.faserf.pwaengine.NativeFailureTracker
import java.io.File

/**
 * Isolated holder for direct on-device Spotify/YTM clients, encrypted credential vault,
 * offline feed snapshot, failure tracker, and shuffle order — keeping [FaserfPlaybackController]
 * comfortably under the 500-line ceiling.
 */
internal class FaserfDirectMusicDeps(
    appContext: Context,
    private val configStore: EcosystemConfigStore,
) {
    val credentialVault = MusicCredentialVault.forContext(appContext).also {
        de.faserf.mediahub.accounts.ensureHubSyncDefaultMigrated(appContext, it)
    }
    val directSpotify = DirectSpotifyClient(credentialVault)
    val directYtm = DirectYtmClient(credentialVault)
    val multiSourceLyrics = MultiSourceLyricsClient(cacheDir = File(appContext.filesDir, "lyrics_cache"))
    val offlineSnapshot = OfflineFeedSnapshotStore(OfflineFeedSnapshotStore.defaultFile(appContext.filesDir))
    val failureTracker = NativeFailureTracker(suggestThreshold = 2)

    @Volatile
    var sameTierRetriedForTrackId: String = ""

    @Volatile
    var activeShuffleOrder: SmartShuffleOrder? = null

    @Volatile
    var activeShuffleQueueKey: Int = 0

    fun canUseHubSync(): Boolean =
        credentialVault.readPrivacy().allowHubSync && configStore.current.mediaHubConfigured

    /** Stateless Hub audio stream resolution works whenever a Hub is configured and incognito is off. */
    fun canUseHubStreamResolve(): Boolean =
        canUseHubStreamResolve(
            mediaHubConfigured = configStore.current.mediaHubConfigured,
            incognitoMode = isIncognito(),
        )

    fun isIncognito(): Boolean =
        credentialVault.readPrivacy().incognitoMode

    companion object {
        internal fun canUseHubStreamResolve(
            mediaHubConfigured: Boolean,
            incognitoMode: Boolean,
        ): Boolean = mediaHubConfigured && !incognitoMode
    }

    fun allowSponsorBlock(): Boolean =
        credentialVault.readPrivacy().allowSponsorBlock && configStore.current.sponsorBlockEnabled

    fun allowExternalLyrics(): Boolean =
        credentialVault.readPrivacy().allowExternalLyrics
}
