// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import java.io.File
import java.util.concurrent.Executors

/**
 * Process-singleton Media3 `SimpleCache` (`256 MB` LRU), shared [DatabaseProvider],
 * and offline [DownloadManager] backing both [FaserfMediaLibraryService] and [ExoDownloadService].
 */
@UnstableApi
object MusicOfflineCacheProvider {
    private const val MAX_CACHE_BYTES = 256L * 1024L * 1024L
    private const val CACHE_DIR_NAME = "faserf_music_media_cache"
    const val DOWNLOAD_NOTIFICATION_CHANNEL_ID = "faserf_media_downloads"

    @Volatile
    private var databaseProvider: DatabaseProvider? = null

    @Volatile
    private var cache: SimpleCache? = null

    @Volatile
    private var downloadManager: DownloadManager? = null

    @Volatile
    private var notificationHelper: DownloadNotificationHelper? = null

    fun getDatabaseProvider(context: Context): DatabaseProvider =
        databaseProvider ?: synchronized(this) {
            databaseProvider ?: StandaloneDatabaseProvider(context.applicationContext).also {
                databaseProvider = it
            }
        }

    fun getOrCreateCache(context: Context): SimpleCache =
        cache ?: synchronized(this) {
            cache ?: run {
                val appCtx = context.applicationContext
                val dir = File(appCtx.cacheDir, CACHE_DIR_NAME)
                val evictor = LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES)
                SimpleCache(dir, evictor, getDatabaseProvider(appCtx)).also { cache = it }
            }
        }

    fun getOrCreateDownloadManager(
        context: Context,
        upstream: DataSource.Factory,
    ): DownloadManager =
        downloadManager ?: synchronized(this) {
            downloadManager ?: DownloadManager(
                context.applicationContext,
                getDatabaseProvider(context),
                getOrCreateCache(context),
                upstream,
                Executors.newFixedThreadPool(4),
            ).also {
                it.maxParallelDownloads = 2
                downloadManager = it
            }
        }

    fun getDownloadNotificationHelper(context: Context): DownloadNotificationHelper =
        notificationHelper ?: synchronized(this) {
            notificationHelper ?: DownloadNotificationHelper(
                context.applicationContext,
                DOWNLOAD_NOTIFICATION_CHANNEL_ID,
            ).also { notificationHelper = it }
        }

    fun wrapDataSourceFactory(
        context: Context,
        upstream: DataSource.Factory,
    ): DataSource.Factory {
        val appCtx = context.applicationContext
        val simpleCache = getOrCreateCache(appCtx)
        val localFactory = androidx.media3.datasource.DefaultDataSource.Factory(appCtx, upstream)
        val cachedHttpFactory = CacheDataSource.Factory()
            .setCache(simpleCache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        return DataSource.Factory {
            val httpDs = cachedHttpFactory.createDataSource()
            val localDs = localFactory.createDataSource()
            object : DataSource {
                private var delegate: DataSource = httpDs
                override fun addTransferListener(transferListener: androidx.media3.datasource.TransferListener) {
                    httpDs.addTransferListener(transferListener)
                    localDs.addTransferListener(transferListener)
                }
                override fun open(dataSpec: androidx.media3.datasource.DataSpec): Long {
                    val scheme = dataSpec.uri.scheme?.lowercase().orEmpty()
                    delegate = if (scheme == "http" || scheme == "https") httpDs else localDs
                    return delegate.open(dataSpec)
                }
                override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
                    delegate.read(buffer, offset, length)
                override fun getUri(): android.net.Uri? = delegate.uri
                override fun getResponseHeaders(): Map<String, List<String>> = delegate.responseHeaders
                override fun close() {
                    delegate.close()
                }
            }
        }
    }

    fun release() {
        synchronized(this) {
            runCatching { downloadManager?.release() }
            downloadManager = null
            runCatching { cache?.release() }
            cache = null
        }
    }

    /** Frequency-aware LRU eviction keeping pinned offline track keys intact. */
    fun pruneCacheWithAdaptiveEvictor(
        context: Context,
        pinnedKeys: Set<String> = emptySet(),
        maxBudgetBytes: Long = MAX_CACHE_BYTES,
    ): Int {
        val simpleCache = runCatching { getOrCreateCache(context) }.getOrNull() ?: return 0
        val keys = runCatching { simpleCache.keys.toList() }.getOrDefault(emptyList())
        val meta = keys.map { key ->
            val spans = runCatching { simpleCache.getCachedSpans(key) }.getOrDefault(emptySet())
            val size = spans.sumOf { it.length.coerceAtLeast(0L) }
            val lastTouch = spans.maxOfOrNull { it.lastTouchTimestamp } ?: 0L
            de.faserf.mediacore.queue.CacheEntryMeta(
                key = key,
                sizeBytes = size,
                lastAccessEpochMs = lastTouch,
                playCount = 1,
                pinned = key in pinnedKeys,
            )
        }
        val toEvict = de.faserf.mediacore.queue.AdaptiveCacheEvictor.selectEvictionCandidates(meta, maxBudgetBytes)
        toEvict.forEach { key -> runCatching { simpleCache.removeResource(key) } }
        return toEvict.size
    }
}
