// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import android.content.Context
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SpotifySessionData
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.pwaengine.PwaSessionBridge

/**
 * Shared [PwaSessionBridge] linking `repo-template`'s [de.faserf.pwaengine.EmergencyMediaPwaHost]
 * directly to Keystore-encrypted [MusicCredentialVault] so Native, Auth Dialog, and Emergency PWA
 * share one encrypted session on-device.
 */
class VaultPwaSessionBridge(private val vault: MusicCredentialVault) : PwaSessionBridge {
    override fun loadCookies(service: EmergencyMediaService): String = when (service) {
        EmergencyMediaService.SPOTIFY -> {
            val spDc = vault.readSpotify()?.spDc.orEmpty()
            if (spDc.isNotBlank()) "sp_dc=$spDc" else ""
        }
        EmergencyMediaService.YOUTUBE_MUSIC,
        EmergencyMediaService.YOUTUBE_MOBILE,
        EmergencyMediaService.YOUTUBE_TV,
        EmergencyMediaService.YOUTUBE_SHORTS,
        -> vault.readYouTube()?.cookieHeader.orEmpty()
        EmergencyMediaService.INSTAGRAM_REELS,
        EmergencyMediaService.TIKTOK_FEED,
        -> ""
    }

    override fun onCookiesUpdated(service: EmergencyMediaService, cookies: String) {
        if (cookies.isBlank()) return
        when (service) {
            EmergencyMediaService.SPOTIFY -> {
                val spDc = HubAccountsClient.extractSpotifySpDc(cookies)
                if (spDc.length >= 16) {
                    val prev = vault.readSpotify()
                    if (prev?.spDc != spDc) {
                        vault.saveSpotify((prev ?: SpotifySessionData()).copy(spDc = spDc))
                    }
                }
            }
            EmergencyMediaService.YOUTUBE_MUSIC,
            EmergencyMediaService.YOUTUBE_MOBILE,
            EmergencyMediaService.YOUTUBE_TV,
            EmergencyMediaService.YOUTUBE_SHORTS,
            -> {
                if (HubAccountsClient.hasYouTubeAuthCookies(cookies)) {
                    val prev = vault.readYouTube()
                    if (prev?.cookieHeader != cookies) {
                        vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = cookies))
                    }
                }
            }
            EmergencyMediaService.INSTAGRAM_REELS,
            EmergencyMediaService.TIKTOK_FEED,
            -> Unit
        }
    }

    companion object {
        fun forContext(context: Context): VaultPwaSessionBridge =
            VaultPwaSessionBridge(MusicCredentialVault.forContext(context.applicationContext))
    }
}
