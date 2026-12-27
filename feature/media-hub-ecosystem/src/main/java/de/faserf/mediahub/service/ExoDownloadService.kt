// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.app.Notification
import android.content.Context
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadRequest
import androidx.media3.exoplayer.offline.DownloadService
import androidx.media3.exoplayer.scheduler.Scheduler
import de.faserf.common.EcosystemConfigStore
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediahub.R
import java.nio.charset.StandardCharsets

/**
 * Background Media3 [DownloadService] persisting offline tracks into the shared
 * [MusicOfflineCacheProvider] `SimpleCache` with progress notifications.
 */
@UnstableApi
class ExoDownloadService : DownloadService(
    FOREGROUND_NOTIFICATION_ID,
    DEFAULT_FOREGROUND_NOTIFICATION_UPDATE_INTERVAL,
    MusicOfflineCacheProvider.DOWNLOAD_NOTIFICATION_CHANNEL_ID,
    R.string.media_download_channel_name,
    R.string.media_download_channel_description,
) {
    override fun getDownloadManager(): DownloadManager {
        val configStore = EcosystemConfigStore.get(this)
        val okHttp = FaserfHttpPool.client(connectTimeoutMs = 10_000, readTimeoutMs = 30_000)
            .newBuilder()
            .addInterceptor { chain ->
                val req = chain.request()
                val resolved = MusicStreamAuthPolicy.resolveHeadersForRequest(
                    requestUrl = req.url.toString(),
                    explicitHeaders = emptyMap(),
                    hasExplicitAuthorization = req.header("Authorization") != null,
                    mediaHubUrl = configStore.current.mediaHubUrl,
                    mediaHubToken = configStore.current.mediaHubToken,
                    jellyfinUrl = configStore.current.jellyfinUrl,
                    jellyfinToken = configStore.current.jellyfinApiKey,
                )
                val builder = req.newBuilder()
                resolved.forEach { (k, v) -> builder.header(k, v) }
                chain.proceed(builder.build())
            }
            .build()
        return MusicOfflineCacheProvider.getOrCreateDownloadManager(
            context = this,
            upstream = OkHttpDataSource.Factory(okHttp),
        )
    }

    override fun getScheduler(): Scheduler? = null

    override fun getForegroundNotification(
        downloads: MutableList<Download>,
        notMetRequirements: Int,
    ): Notification =
        MusicOfflineCacheProvider.getDownloadNotificationHelper(this).buildProgressNotification(
            this,
            android.R.drawable.stat_sys_download,
            null,
            null,
            downloads,
            notMetRequirements,
        )

    companion object {
        private const val FOREGROUND_NOTIFICATION_ID = 4207

        fun enqueueTrackDownload(
            context: Context,
            trackId: String,
            streamUrl: String,
            title: String,
            artist: String = "",
        ): Boolean {
            val spec = OfflineDownloadPolicy.buildSpec(trackId, streamUrl, title, artist) ?: return false
            val request = DownloadRequest.Builder(spec.downloadId, Uri.parse(spec.url))
                .setData(spec.title.toByteArray(StandardCharsets.UTF_8))
                .build()
            sendAddDownload(
                context.applicationContext,
                ExoDownloadService::class.java,
                request,
                false,
            )
            return true
        }

        fun removeTrackDownload(context: Context, trackId: String) {
            sendRemoveDownload(
                context.applicationContext,
                ExoDownloadService::class.java,
                OfflineDownloadPolicy.sanitizeDownloadId(trackId),
                false,
            )
        }
    }
}
