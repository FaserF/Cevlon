// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import androidx.annotation.OptIn
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.FreeTierContentPolicy
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.PolicyProvider
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.pwaengine.PwaSessionBridge
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoPlaybackBundle

/**
 * Pure policy, session-bridge, and playback-recovery helpers for `:feature:video-hub`.
 */
object VideoHubPolicyHelper {
    private val MEMBERS_MARKERS = listOf("members only", "members-only", "member-only", "channel members")
    private val PAID_MARKERS = listOf("buy or rent", "paid movie", "paid show", "free with ads", "rent or buy", "purchase required")
    private val PREMIUM_QUALITY_MARKERS = listOf("premium", "enhanced bitrate", "enhanced")

    /** Suppresses paid Movies/Shows and Members-only videos when Free-tier filtering is active. */
    fun filterCardsForTier(
        cards: List<VideoFeedCard>,
        tier: AccountTier,
        strictFreeTier: Boolean,
    ): List<VideoFeedCard> {
        if (!strictFreeTier || (tier != AccountTier.FREE && tier != AccountTier.ANONYMOUS)) return cards
        return cards.filter { card ->
            val combined = "${card.badge} ${card.title}".lowercase()
            val isMembersOnly = MEMBERS_MARKERS.any(combined::contains)
            val isPaid = PAID_MARKERS.any(combined::contains)
            val requiresPremium = card.badge.equals("premium", ignoreCase = true)
            FreeTierContentPolicy.shouldShowItem(
                provider = PolicyProvider.YOUTUBE,
                tier = tier,
                isPaid = isPaid,
                isMembersOnly = isMembersOnly,
                requiresPremium = requiresPremium,
                strictFreeTierFiltering = strictFreeTier,
            )
        }
    }

    /** Strips 1080p Enhanced Bitrate / Premium-only streams when the active account is not Premium. */
    fun filterBundleForTier(
        bundle: VideoPlaybackBundle,
        tier: AccountTier,
        strictFreeTier: Boolean,
    ): VideoPlaybackBundle {
        if (!strictFreeTier || FreeTierContentPolicy.shouldShowEnhancedBitrateBadge(tier)) return bundle
        val filteredStreams = bundle.videoStreams.filterNot { stream ->
            val label = stream.qualityLabel.lowercase()
            PREMIUM_QUALITY_MARKERS.any(label::contains)
        }
        if (filteredStreams.size == bundle.videoStreams.size) return bundle
        val safeBest = bundle.bestAdaptiveVideo?.takeIf { best ->
            val label = best.qualityLabel.lowercase()
            PREMIUM_QUALITY_MARKERS.none(label::contains)
        } ?: filteredStreams.maxByOrNull { it.height * 10_000 + it.fps }
        return bundle.copy(videoStreams = filteredStreams, bestAdaptiveVideo = safeBest)
    }

    /** Returns `true` when [error] looks like an expired signed stream URL (HTTP 403 / 410 / bad IO). */
    @OptIn(UnstableApi::class)
    fun isUrlExpiryPlaybackError(error: Throwable?): Boolean {
        var cur: Throwable? = error
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur is HttpDataSource.InvalidResponseCodeException) {
                if (cur.responseCode == 403 || cur.responseCode == 410) return true
            }
            if (cur is PlaybackException) {
                if (cur.errorCode == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS ||
                    cur.errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
                ) {
                    return true
                }
            }
            val msg = cur.message.orEmpty()
            if (msg.contains("403") || msg.contains("410")) return true
            cur = cur.cause
            depth++
        }
        return false
    }

    /** Returns `true` if [cookieHeader] contains an authenticated YouTube/Google session cookie. */
    fun hasYouTubeAuthCookies(cookieHeader: String): Boolean {
        val tokens = cookieHeader.split(';').map { it.trim() }
        return tokens.any {
            it.startsWith("SAPISID=") ||
                it.startsWith("__Secure-3PAPISID=") ||
                it.startsWith("__Secure-1PAPISID=") ||
                (it.startsWith("SID=") && it.length > 10)
        }
    }
}

/**
 * Decoupled [PwaSessionBridge] linking `EmergencyMediaPwaHost` (YouTube Mobile/TV) to the
 * Keystore-encrypted [MusicCredentialVault].
 */
class VideoVaultPwaSessionBridge(private val vault: MusicCredentialVault) : PwaSessionBridge {
    override fun loadCookies(service: EmergencyMediaService): String = when (service) {
        EmergencyMediaService.YOUTUBE_MOBILE,
        EmergencyMediaService.YOUTUBE_TV,
        EmergencyMediaService.YOUTUBE_MUSIC,
        EmergencyMediaService.YOUTUBE_SHORTS,
        -> vault.readYouTube()?.cookieHeader.orEmpty()
        EmergencyMediaService.SPOTIFY,
        EmergencyMediaService.INSTAGRAM_REELS,
        EmergencyMediaService.TIKTOK_FEED,
        -> ""
    }

    override fun onCookiesUpdated(service: EmergencyMediaService, cookies: String) {
        if (cookies.isBlank()) return
        if (service == EmergencyMediaService.YOUTUBE_MOBILE ||
            service == EmergencyMediaService.YOUTUBE_TV ||
            service == EmergencyMediaService.YOUTUBE_MUSIC ||
            service == EmergencyMediaService.YOUTUBE_SHORTS
        ) {
            if (VideoHubPolicyHelper.hasYouTubeAuthCookies(cookies)) {
                val prev = vault.readYouTube()
                if (prev?.cookieHeader != cookies) {
                    vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = cookies))
                }
            }
        }
    }
}
