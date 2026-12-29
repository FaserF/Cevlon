// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.apps

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SmartFeedCard
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem

/**
 * Publishes Smart Home Launcher's native Android TV Preview Channels whenever any source list changes.
 */
@Composable
internal fun SyncLauncherPreviewChannels(
    context: Context,
    smartFeed: List<SmartFeedCard>,
    continueItems: List<ContinueItem>,
    jellyfinRecs: List<JellyfinRecItem>,
    jellyfinClientPkg: String,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    recentMusicTracks: List<PlaybackTrack>,
) {
    val jfSig = androidx.compose.runtime.remember(jellyfinRecs, jellyfinClientPkg) { "$jellyfinClientPkg|" + jellyfinRecs.joinToString(",") { it.id } }
    val feedSig = androidx.compose.runtime.remember(smartFeed) { smartFeed.joinToString(",") { "${it.id}:${it.title}" } }
    val cwSig = androidx.compose.runtime.remember(continueItems) { continueItems.joinToString(",") { "${it.id}:${it.progress}" } }
    val seerrSig = androidx.compose.runtime.remember(seerrTrending) { seerrTrending.joinToString(",") { "${it.mediaType}:${it.id}" } }
    val subSig = androidx.compose.runtime.remember(videoSubscriptions) { videoSubscriptions.joinToString(",") { it.id } }
    val recSig = androidx.compose.runtime.remember(videoRecommended) { videoRecommended.joinToString(",") { it.id } }
    val musicSig = androidx.compose.runtime.remember(recentMusicTracks) { recentMusicTracks.joinToString(",") { "${it.source}:${it.id}" } }
    LaunchedEffect(jfSig) {
        if (jellyfinRecs.isNotEmpty()) { kotlinx.coroutines.delay(600L); LauncherChannelPublisher.syncJellyfinRecommendations(context, jellyfinRecs, jellyfinClientPkg) }
    }
    LaunchedEffect(feedSig) {
        if (smartFeed.isNotEmpty()) { kotlinx.coroutines.delay(600L); LauncherChannelPublisher.sync(context, smartFeed) }
    }
    LaunchedEffect(cwSig) {
        if (continueItems.isNotEmpty()) { kotlinx.coroutines.delay(600L); LauncherChannelPublisher.syncContinueWatching(context, continueItems) }
    }
    LaunchedEffect(seerrSig) {
        if (seerrTrending.isNotEmpty()) { kotlinx.coroutines.delay(600L); LauncherChannelPublisher.syncSeerrTrending(context, seerrTrending) }
    }
    LaunchedEffect(subSig) {
        if (videoSubscriptions.isNotEmpty()) { kotlinx.coroutines.delay(600L); LauncherChannelPublisher.syncVideoFeed(context, LauncherChannelPublisher.ID_VIDEO_SUBS, "Subscriptions · Video", videoSubscriptions) }
    }
    LaunchedEffect(recSig) {
        if (videoRecommended.isNotEmpty()) { kotlinx.coroutines.delay(600L); LauncherChannelPublisher.syncVideoFeed(context, LauncherChannelPublisher.ID_VIDEO_RECS, "Recommended · Video", videoRecommended) }
    }
    LaunchedEffect(musicSig) {
        if (recentMusicTracks.isNotEmpty()) { kotlinx.coroutines.delay(600L); LauncherChannelPublisher.syncMusic(context, recentMusicTracks) }
    }
}
