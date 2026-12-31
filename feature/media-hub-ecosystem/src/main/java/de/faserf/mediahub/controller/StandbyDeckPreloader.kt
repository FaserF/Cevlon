// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import android.net.ConnectivityManager
import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import androidx.media3.datasource.okhttp.OkHttpDataSource
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.mediacore.cache.TrackCacheKeyPolicy
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.service.MusicOfflineCacheProvider
import de.faserf.mediahub.service.PlaybackCachePreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Collections

enum class PrefetchTier(val priority: Int) {
    NEXT_QUEUE(1),
    UPCOMING_QUEUE(2),
    VISIBLE_SHELF(3),
    BACKGROUND(4),
}

data class PrefetchTarget(
    val trackId: String,
    val url: String,
    val tier: PrefetchTier,
    val provider: String = "",
    val bitrateKbps: Int = 0,
) {
    val cacheKey: String
        get() = TrackCacheKeyPolicy.keyFor(provider, trackId, bitrateKbps)
}

/**
 * Dual-deck standby preloader + real Media3 `CacheWriter` prefetch planner.
 * Writes directly into [MusicOfflineCacheProvider]'s `SimpleCache` keyed by [TrackCacheKeyPolicy],
 * debounces rapid skips (`450 ms`), respects metered networks, and checks cache state lock-free.
 */
object StandbyDeckPreloader {
    private const val RAPID_SKIP_DEBOUNCE_MS = 450L
    private const val METERED_PREFETCH_BYTES = 512L * 1024L
    private const val UNMETERED_NEXT_PREFETCH_BYTES = 4L * 1024L * 1024L
    private const val UNMETERED_UPCOMING_PREFETCH_BYTES = 512L * 1024L

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmedKeys: MutableSet<String> = Collections.synchronizedSet(mutableSetOf())
    @Volatile
    private var standbyUrl: String? = null
    @Volatile
    private var debounceJob: Job? = null

    fun currentStandbyUrl(): String? = standbyUrl

    fun planPrefetchQueue(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        shelfTracks: List<PlaybackTrack> = emptyList(),
        maxUpcoming: Int = 3,
        maxShelf: Int = 4,
        bitrateKbps: Int = 0,
    ): List<PrefetchTarget> {
        if (queue.isEmpty() && shelfTracks.isEmpty()) return emptyList()
        val seen = mutableSetOf<String>()
        val result = mutableListOf<PrefetchTarget>()
        val start = (currentIndex + 1).coerceAtLeast(0)

        queue.getOrNull(start)?.let { next ->
            val u = next.uri.trim()
            if (u.isNotBlank() && seen.add(u)) {
                result += PrefetchTarget(next.id, u, PrefetchTier.NEXT_QUEUE, next.source, bitrateKbps)
            }
        }
        for (i in (start + 1) until (start + 1 + maxUpcoming).coerceAtMost(queue.size)) {
            val t = queue[i]
            val u = t.uri.trim()
            if (u.isNotBlank() && seen.add(u)) {
                result += PrefetchTarget(t.id, u, PrefetchTier.UPCOMING_QUEUE, t.source, bitrateKbps)
            }
        }
        shelfTracks.take(maxShelf).forEach { t ->
            val u = t.uri.trim()
            if (u.isNotBlank() && seen.add(u)) {
                result += PrefetchTarget(t.id, u, PrefetchTier.VISIBLE_SHELF, t.source, bitrateKbps)
            }
        }
        return result.sortedBy { it.tier.priority }
    }

    /** Records standby target and schedules debounced real `CacheWriter` prefetching. */
    @OptIn(UnstableApi::class)
    fun prepareNextDeck(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        headersForUrl: (String) -> Map<String, String> = { emptyMap() },
        context: Context? = null,
        bitrateKbps: Int = 0,
    ) {
        val targets = planPrefetchQueue(queue, currentIndex, bitrateKbps = bitrateKbps)
        val immediate = targets.firstOrNull { it.tier == PrefetchTier.NEXT_QUEUE }
        standbyUrl = immediate?.url
        val appCtx = context?.applicationContext ?: return
        if (!PlaybackCachePreferences.isPreloadingEnabled(appCtx)) return
        val desiredCount = PlaybackCachePreferences.getPreloadCount(appCtx)
        val targets = planPrefetchQueue(queue, currentIndex, maxUpcoming = desiredCount, bitrateKbps = bitrateKbps)
        val immediate = targets.firstOrNull { it.tier == PrefetchTier.NEXT_QUEUE }
        standbyUrl = immediate?.url

        debounceJob?.cancel()
        debounceJob = scope.launch {
            delay(RAPID_SKIP_DEBOUNCE_MS)
            if (isDataSaverActive(appCtx)) return@launch
            val isMetered = isMeteredNetwork(appCtx)
            val plan = if (isMetered) {
                targets.filter { it.tier == PrefetchTier.NEXT_QUEUE }.take(1)
            } else {
                targets.filter { it.tier == PrefetchTier.NEXT_QUEUE || it.tier == PrefetchTier.UPCOMING_QUEUE }.take(desiredCount)
            }
            for (target in plan) {
                if (MusicOfflineCacheProvider.isKeyCachedFast(target.cacheKey)) continue
                if (!warmedKeys.add(target.cacheKey)) continue
                val bytes = when {
                    isMetered -> METERED_PREFETCH_BYTES
                    target.tier == PrefetchTier.NEXT_QUEUE -> UNMETERED_NEXT_PREFETCH_BYTES
                    else -> UNMETERED_UPCOMING_PREFETCH_BYTES
                }
                cacheBytesWithWriter(appCtx, target, bytes, headersForUrl(target.url))
            }
        }
    }

    /** Lock-free cache lookup using [MusicOfflineCacheProvider.cacheMirror] by URI fallback key. */
    @UnstableApi
    fun isTrackCachedOffline(context: Context, url: String): Boolean {
        if (url.isBlank()) return false
        val fallbackKey = TrackCacheKeyPolicy.fallbackKeyForUri(url)
        return MusicOfflineCacheProvider.isKeyCachedFast(fallbackKey)
    }

    /** Lock-free cache lookup using deterministic provider/trackId/bitrate key. */
    @UnstableApi
    fun isTrackCachedOffline(provider: String, trackId: String, bitrateKbps: Int = 0): Boolean =
        MusicOfflineCacheProvider.isKeyCachedFast(TrackCacheKeyPolicy.keyFor(provider, trackId, bitrateKbps))

    fun resetWarmed() {
        debounceJob?.cancel()
        warmedKeys.clear()
        standbyUrl = null
    }

    private fun isMeteredNetwork(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.isActiveNetworkMetered
    }

    private fun isDataSaverActive(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return cm.restrictBackgroundStatus == ConnectivityManager.RESTRICT_BACKGROUND_STATUS_ENABLED
    }

    @UnstableApi
    private fun cacheBytesWithWriter(
        context: Context,
        target: PrefetchTarget,
        maxBytes: Long,
        headers: Map<String, String>,
    ) {
        if (!target.url.startsWith("http://", true) && !target.url.startsWith("https://", true)) return
        runCatching {
            val simpleCache = MusicOfflineCacheProvider.getOrCreateCache(context)
            MusicOfflineCacheProvider.ensureListenerForKey(simpleCache, target.cacheKey)
            val okHttp = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 10_000)
            val upstream = OkHttpDataSource.Factory(okHttp).apply {
                if (headers.isNotEmpty()) setDefaultRequestProperties(headers)
            }
            val cacheDs = MusicOfflineCacheProvider.createCacheDataSourceFactory(context, upstream).createDataSource()
            val dataSpec = DataSpec.Builder()
                .setUri(Uri.parse(target.url))
                .setKey(target.cacheKey)
                .setPosition(0L)
                .setLength(maxBytes)
                .build()
            CacheWriter(cacheDs, dataSpec, null, null).cache()
        }
    }
}
