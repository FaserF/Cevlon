// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.DatabaseProvider
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheKeyFactory
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.offline.DefaultDownloadIndex
import androidx.media3.exoplayer.offline.Download
import androidx.media3.exoplayer.offline.DownloadManager
import androidx.media3.exoplayer.offline.DownloadNotificationHelper
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.cache.TrackCacheKeyPolicy
import java.io.File
import java.util.concurrent.Executors

/**
 * Process-singleton Media3 `SimpleCache` (`256 MB` LRU), deterministic [CacheKeyFactory],
 * lock-free [cacheMirror] updated via `Cache.Listener`, shared [DatabaseProvider],
 * and offline [DownloadManager] backing both [FaserfMediaLibraryService] and [ExoDownloadService].
 */
@UnstableApi
object MusicOfflineCacheProvider {
    private const val MAX_CACHE_BYTES = 256L * 1024L * 1024L
    private const val CACHE_DIR_NAME = "faserf_music_media_cache"
    private const val PREFS_NAME = "faserf_music_cache_prefs"
    private const val KEY_BUDGET_BYTES = "budget_bytes"
    private const val TAG = "MusicOfflineCache"
    const val DOWNLOAD_NOTIFICATION_CHANNEL_ID = de.faserf.notify.android.FaserfNotificationChannelRegistry.CH_MEDIA_DOWNLOADS

    @Volatile
    private var budgetLoaded = false

    @Volatile
    private var configuredBudgetBytes: Long = MAX_CACHE_BYTES

    private fun ensureBudgetLoaded(context: Context): Long {
        if (!budgetLoaded) {
            synchronized(this) {
                if (!budgetLoaded) {
                    val saved = runCatching {
                        context.applicationContext
                            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                            .getLong(KEY_BUDGET_BYTES, MAX_CACHE_BYTES)
                    }.onFailure { FaserfLogger.w(TAG, "Failed loading cache budget", it) }
                        .getOrDefault(MAX_CACHE_BYTES)
                    configuredBudgetBytes = OfflineStoragePolicy.clampBudgetBytes(saved)
                    budgetLoaded = true
                }
            }
        }
        return configuredBudgetBytes
    }

    /** Reads Media3 DownloadManager index so pinned offline tracks are never evicted or cleared. */
    fun resolvePinnedKeys(context: Context): Set<String> = runCatching {
        val index = DefaultDownloadIndex(getDatabaseProvider(context.applicationContext))
        val pinned = mutableSetOf<String>()
        index.getDownloads().use { cursor ->
            while (cursor.moveToNext()) {
                val dl = cursor.download
                if (dl.state != Download.STATE_FAILED && dl.state != Download.STATE_REMOVING) {
                    val key = dl.request.customCacheKey?.takeIf { it.isNotBlank() }
                        ?: TrackCacheKeyPolicy.fallbackKeyForUri(dl.request.uri.toString())
                    pinned += key
                }
            }
        }
        pinned
    }.onFailure { FaserfLogger.w(TAG, "Failed resolving pinned download keys", it) }
        .getOrDefault(emptySet())

    val cacheMirror = TrackCacheKeyPolicy.ThreadSafeCacheMirror()

    private val mirrorSeedExecutor = Executors.newSingleThreadExecutor()

    private val cacheKeyFactory = CacheKeyFactory { dataSpec ->
        dataSpec.key?.takeIf { it.isNotBlank() }
            ?: TrackCacheKeyPolicy.fallbackKeyForUri(dataSpec.uri.toString())
    }

    private val mirrorListener = object : Cache.Listener {
        override fun onSpanAdded(cache: Cache, span: CacheSpan) {
            cacheMirror.onSpanAdded(span.key, span.length)
        }

        override fun onSpanRemoved(cache: Cache, span: CacheSpan) {
            cacheMirror.onSpanRemoved(span.key, span.length)
        }

        override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) = Unit
    }

    @Volatile
    private var databaseProvider: DatabaseProvider? = null

    @Volatile
    private var cache: SimpleCache? = null

    @Volatile
    private var downloadManager: DownloadManager? = null

    @Volatile
    private var notificationHelper: DownloadNotificationHelper? = null

    /** Lock-free check backed by [cacheMirror] — safe on main/UI threads. */
    fun isKeyCachedFast(cacheKey: String, minBytes: Long = TrackCacheKeyPolicy.ThreadSafeCacheMirror.DEFAULT_MIN_CACHED_BYTES): Boolean =
        cacheMirror.isCached(cacheKey, minBytes)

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
                val evictor = LeastRecentlyUsedCacheEvictor(ensureBudgetLoaded(appCtx))
                SimpleCache(dir, evictor, getDatabaseProvider(appCtx)).also { created ->
                    cache = created
                    seedMirrorAsync(created)
                }
            }
        }

    private fun seedMirrorAsync(simpleCache: SimpleCache) {
        mirrorSeedExecutor.execute {
            runCatching {
                val keys = simpleCache.keys.toList()
                for (key in keys) {
                    val totalBytes = simpleCache.getCachedSpans(key).sumOf { it.length.coerceAtLeast(0L) }
                    cacheMirror.seedKey(key, totalBytes)
                    simpleCache.addListener(key, mirrorListener)
                }
            }
        }
    }

    fun ensureListenerForKey(simpleCache: SimpleCache, cacheKey: String) {
        if (cacheKey.isNotBlank()) {
            runCatching { simpleCache.addListener(cacheKey, mirrorListener) }
        }
    }

    fun createCacheDataSourceFactory(
        context: Context,
        upstream: DataSource.Factory,
        urlRefresher: ((android.net.Uri) -> android.net.Uri?)? = null,
    ): CacheDataSource.Factory {
        val simpleCache = getOrCreateCache(context.applicationContext)
        val lazyUpstream = if (urlRefresher != null) LazyResolvingDataSource.Factory(upstream, urlRefresher) else upstream
        return CacheDataSource.Factory()
            .setCache(simpleCache)
            .setCacheKeyFactory(cacheKeyFactory)
            .setUpstreamDataSourceFactory(lazyUpstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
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
            val isDe = java.util.Locale.getDefault().language.equals("de", ignoreCase = true)
            de.faserf.notify.android.FaserfNotificationChannelRegistry.ensureChannel(
                context.applicationContext,
                DOWNLOAD_NOTIFICATION_CHANNEL_ID,
                isGerman = isDe,
            )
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
        val cachedHttpFactory = createCacheDataSourceFactory(appCtx, upstream)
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
                    if (scheme == "http" || scheme == "https") {
                        val key = cacheKeyFactory.buildCacheKey(dataSpec)
                        ensureListenerForKey(simpleCache, key)
                        delegate = httpDs
                    } else {
                        delegate = localDs
                    }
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
            cacheMirror.clear()
        }
    }

    /** Frequency-aware LRU eviction keeping pinned offline track keys intact. */
    fun pruneCacheWithAdaptiveEvictor(
        context: Context,
        pinnedKeys: Set<String> = emptySet(),
        maxBudgetBytes: Long = ensureBudgetLoaded(context),
    ): Int {
        val effectivePinned = pinnedKeys + resolvePinnedKeys(context)
        val simpleCache = runCatching { getOrCreateCache(context) }
            .onFailure { FaserfLogger.w(TAG, "Cache unavailable during prune", it) }
            .getOrNull() ?: return 0
        val keys = runCatching { simpleCache.keys.toList() }
            .onFailure { FaserfLogger.w(TAG, "Failed listing cache keys", it) }
            .getOrDefault(emptyList())
        val meta = keys.map { key ->
            val spans = runCatching { simpleCache.getCachedSpans(key) }.getOrDefault(emptySet())
            val size = spans.sumOf { it.length.coerceAtLeast(0L) }
            val lastTouch = spans.maxOfOrNull { it.lastTouchTimestamp } ?: 0L
            de.faserf.mediacore.queue.CacheEntryMeta(
                key = key,
                sizeBytes = size,
                lastAccessEpochMs = lastTouch,
                playCount = 1,
                pinned = key in effectivePinned,
            )
        }
        val toEvict = de.faserf.mediacore.queue.AdaptiveCacheEvictor.selectEvictionCandidates(meta, maxBudgetBytes)
        toEvict.forEach { key ->
            runCatching { simpleCache.removeResource(key) }
                .onFailure { FaserfLogger.w(TAG, "Failed evicting cache key $key", it) }
            cacheMirror.seedKey(key, 0L)
        }
        return toEvict.size
    }

    fun getCacheBudgetBytes(context: Context? = null): Long =
        if (context != null) ensureBudgetLoaded(context) else configuredBudgetBytes

    /** Updates configured cache budget (clamped 64 MB..4 GB, persisted) and prunes unpinned overflow. */
    fun setCacheBudgetBytes(
        context: Context,
        budgetBytes: Long,
        pinnedKeys: Set<String> = emptySet(),
    ): Int {
        val clamped = OfflineStoragePolicy.clampBudgetBytes(budgetBytes)
        configuredBudgetBytes = clamped
        budgetLoaded = true
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putLong(KEY_BUDGET_BYTES, clamped).apply()
        }.onFailure { FaserfLogger.w(TAG, "Failed persisting cache budget", it) }
        return pruneCacheWithAdaptiveEvictor(context, pinnedKeys, clamped)
    }

    /** Computes current used, pinned, and evictable cache bytes off the UI thread. */
    fun inspectStorageSnapshot(
        context: Context,
        pinnedKeys: Set<String> = emptySet(),
    ): OfflineStorageSnapshot {
        val budget = ensureBudgetLoaded(context)
        val effectivePinned = pinnedKeys + resolvePinnedKeys(context)
        val simpleCache = runCatching { getOrCreateCache(context) }
            .onFailure { FaserfLogger.w(TAG, "Cache unavailable during snapshot", it) }
            .getOrNull()
            ?: return OfflineStoragePolicy.summarizeEntries(emptyList(), effectivePinned, budget)
        val keys = runCatching { simpleCache.keys.toList() }.getOrDefault(emptyList())
        val entries = keys.map { key ->
            val bytes = runCatching { simpleCache.getCachedSpans(key).sumOf { it.length.coerceAtLeast(0L) } }.getOrDefault(0L)
            key to bytes
        }
        return OfflineStoragePolicy.summarizeEntries(entries, effectivePinned, budget)
    }

    /** Removes every unpinned cache resource while keeping offline downloads intact. */
    fun clearUnpinnedCache(
        context: Context,
        pinnedKeys: Set<String> = emptySet(),
    ): Int {
        val effectivePinned = pinnedKeys + resolvePinnedKeys(context)
        val simpleCache = runCatching { getOrCreateCache(context) }
            .onFailure { FaserfLogger.w(TAG, "Cache unavailable during clear", it) }
            .getOrNull() ?: return 0
        val keys = runCatching { simpleCache.keys.toList() }.getOrDefault(emptyList()).filterNot { it in effectivePinned }
        keys.forEach { key ->
            runCatching { simpleCache.removeResource(key) }
                .onFailure { FaserfLogger.w(TAG, "Failed removing cache key $key", it) }
            cacheMirror.seedKey(key, 0L)
        }
        return keys.size
    }
}
