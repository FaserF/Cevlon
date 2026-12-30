// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub

import de.faserf.mediacore.auth.AccountTier
import de.faserf.videobridge.InstalledVideoBackend
import de.faserf.videobridge.VideoFeedKind
import de.faserf.videobridge.VideoFeedShelf
import de.faserf.videobridge.VideoSearchResult
import de.faserf.videobridge.VideoSessionSnapshot
import de.faserf.videoengine.VideoFeedCard
import de.faserf.videoengine.VideoPlaybackBundle
import de.faserf.videoengine.VideoSettingsConfig
import de.faserf.videoengine.VideoStreamFormat
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoHubWave3PolicyTest {
    @Test
    fun freeTierFiltersMembersOnlyPaidCardsAndEnhancedStreams() {
        val cards = listOf(
            VideoFeedCard(id = "v1", title = "Open Science Lecture", channelName = "Sci"),
            VideoFeedCard(id = "v2", title = "Exclusive Q&A", channelName = "Chan", badge = "Members only"),
            VideoFeedCard(id = "v3", title = "Feature Film", channelName = "Movies", badge = "Buy or rent"),
        )
        val filtered = VideoHubPolicyHelper.filterCardsForTier(cards, AccountTier.FREE, strictFreeTier = true)
        assertEquals(listOf("v1"), filtered.map { it.id })
        assertEquals(3, VideoHubPolicyHelper.filterCardsForTier(cards, AccountTier.PREMIUM, strictFreeTier = true).size)
        assertEquals(3, VideoHubPolicyHelper.filterCardsForTier(cards, AccountTier.FREE, strictFreeTier = false).size)

        val normal = VideoStreamFormat(itag = 137, url = "https://example.com/1080.mp4", mimeType = "video/mp4", height = 1080, qualityLabel = "1080p")
        val enhanced = VideoStreamFormat(itag = 356, url = "https://example.com/1080p.mp4", mimeType = "video/mp4", height = 1080, qualityLabel = "1080p Premium")
        val bundle = VideoPlaybackBundle(
            videoId = "v1",
            title = "Demo",
            channelName = "Chan",
            videoStreams = listOf(normal, enhanced),
            bestAdaptiveVideo = enhanced,
        )
        val freeBundle = VideoHubPolicyHelper.filterBundleForTier(bundle, AccountTier.FREE, strictFreeTier = true)
        assertEquals(listOf(137), freeBundle.videoStreams.map { it.itag })
        assertEquals(137, freeBundle.bestAdaptiveVideo?.itag)
        val premBundle = VideoHubPolicyHelper.filterBundleForTier(bundle, AccountTier.PREMIUM, strictFreeTier = true)
        assertEquals(2, premBundle.videoStreams.size)
    }

    @Test
    fun urlExpiryAndCookieHelpersDetectExpectedPatterns() {
        assertTrue(VideoHubPolicyHelper.isUrlExpiryPlaybackError(RuntimeException("HTTP 403 Forbidden")))
        assertTrue(VideoHubPolicyHelper.isUrlExpiryPlaybackError(RuntimeException("Response code 410")))
        assertFalse(VideoHubPolicyHelper.isUrlExpiryPlaybackError(RuntimeException("Codec init failed")))

        assertTrue(VideoHubPolicyHelper.hasYouTubeAuthCookies("VISITOR_INFO1_LIVE=abc; SAPISID=xyz123"))
        assertFalse(VideoHubPolicyHelper.hasYouTubeAuthCookies("VISITOR_INFO1_LIVE=abc; PREF=f1"))
    }

    @Test
    fun failureTrackerAndWatchTimeReportingWorkInController() = runTest {
        var reportedIncognito: Boolean? = null
        val gw = object : VideoHubBridgeGateway {
            override fun discoverBackends(): List<InstalledVideoBackend> = emptyList()
            override fun resolveBackend(preferredTierOrPkg: String): InstalledVideoBackend? = null
            override suspend fun loadShelves(backend: InstalledVideoBackend): List<VideoFeedShelf> = emptyList()
            override fun triggerSilentRefresh(backend: InstalledVideoBackend): Boolean = false
            override suspend fun searchProvider(backend: InstalledVideoBackend, query: String): List<VideoSearchResult> = emptyList()
            override fun launchPlayVideo(backend: InstalledVideoBackend, urlOrId: String, startSeconds: Long, finishOnEnded: Boolean, incognito: Boolean, addToQueue: Boolean): Boolean = false
            override fun launchSearch(backend: InstalledVideoBackend, query: String): Boolean = false
            override fun launchSection(backend: InstalledVideoBackend, kind: VideoFeedKind): Boolean = false
            override fun launchSetup(backend: InstalledVideoBackend): Boolean = false
            override fun readSessionSnapshot(): VideoSessionSnapshot? = null
            override fun transportPlay(): Boolean = true
            override fun transportPause(): Boolean = true
            override fun transportNext(): Boolean = true
            override fun transportPrevious(): Boolean = true
            override suspend fun reportWatchTime(
                videoId: String,
                playbackTrackingUrl: String,
                positionSec: Long,
                startSec: Long,
                totalDurationSec: Long,
                state: String,
                incognito: Boolean,
            ): Boolean {
                reportedIncognito = incognito
                return !incognito
            }
        }
        val controller = VideoHubController(gw)
        assertFalse(controller.uiState.value.suggestEmergencyPwa)
        controller.recordNativePlaybackFailure()
        assertFalse(controller.uiState.value.suggestEmergencyPwa)
        controller.recordNativePlaybackFailure()
        assertTrue(controller.uiState.value.suggestEmergencyPwa)

        controller.openEmergencyPwa()
        assertTrue(controller.uiState.value.showEmergencyPwa)
        assertFalse(controller.uiState.value.suggestEmergencyPwa)
        controller.closeEmergencyPwa()
        assertFalse(controller.uiState.value.showEmergencyPwa)

        assertTrue(controller.reportWatchTime("v1", "https://example.com/track", 30, 0, 120, "paused", incognito = false))
        assertEquals(false, reportedIncognito)
        assertFalse(controller.reportWatchTime("v1", "https://example.com/track", 30, 0, 120, "paused", incognito = true))
        assertEquals(true, reportedIncognito)

        controller.updateSettings { it.copy(maxResolution = "1080p") }
        assertEquals(VideoSettingsConfig.DEFAULT.copy(maxResolution = "1080p"), controller.uiState.value.videoSettings)
    }
}
