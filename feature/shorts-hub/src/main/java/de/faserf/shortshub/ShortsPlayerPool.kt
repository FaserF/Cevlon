// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.shorts.ShortItem
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.TimeUnit

/** Process-wide 128 MB Media3 disk cache isolated from the music cache directory. */
@OptIn(UnstableApi::class)
internal object ShortsMediaCacheHolder {
    private const val CACHE_DIR_NAME = "faserf_shorts_media_cache"
    private const val MAX_CACHE_BYTES = 128L * 1024L * 1024L

    @Volatile
    private var cache: SimpleCache? = null

    fun get(context: Context): SimpleCache {
        cache?.let { return it }
        return synchronized(this) {
            cache ?: SimpleCache(
                File(context.applicationContext.cacheDir, CACHE_DIR_NAME),
                LeastRecentlyUsedCacheEvictor(MAX_CACHE_BYTES),
                StandaloneDatabaseProvider(context.applicationContext),
            ).also { cache = it }
        }
    }
}

/** Builds a zero-login-capable InnerTubeClient wired with JS challenge solving & PoToken minter. */
fun createShortsInnerTubeClient(
    context: Context,
    accessTokenProvider: () -> String,
    mediaHubUrlProvider: () -> String,
    mediaHubTokenProvider: () -> String,
): de.faserf.videoengine.innertube.InnerTubeClient {
    val appCtx = context.applicationContext
    return de.faserf.videoengine.innertube.InnerTubeClient(
        accessTokenProvider = accessTokenProvider,
        challengeSolver = de.faserf.videoengine.innertube.WebViewJsChallengeSolver(appCtx),
        poTokenProvider = de.faserf.videoengine.innertube.WebPoTokenProvider(
            botGuardMinter = de.faserf.videoengine.innertube.WebViewBotGuardMinter(appCtx),
            poTokenEndpointProvider = {
                mediaHubUrlProvider().trim().trimEnd('/').takeIf { it.isNotBlank() }?.let { "$it/api/v1/video/potoken" }.orEmpty()
            },
            bearerTokenProvider = mediaHubTokenProvider,
        ),
    )
}

/**
 * 3-slot Media3 ExoPlayer pool (`prev`, `current`, `next`) backed by a dedicated 128 MB
 * [SimpleCache] enabling zero-latency vertical swiping, looping, and 2x hold speed.
 */
@OptIn(UnstableApi::class)
class ShortsPlayerPool(
    context: Context,
    private val onPlaybackStateChanged: ((isPlaying: Boolean, isBuffering: Boolean, positionMs: Long, durationMs: Long) -> Unit)? = null,
) {
    private val appContext = context.applicationContext
    private val mediaCache: SimpleCache by lazy { ShortsMediaCacheHolder.get(appContext) }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(12, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    private val slots: Array<ExoPlayer> = Array(3) { slotIdx ->
        ExoPlayer.Builder(appContext)
            .setMediaSourceFactory(DefaultMediaSourceFactory(appContext))
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .build()
            .apply {
                playWhenReady = false
                repeatMode = Player.REPEAT_MODE_ONE
                addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (slotIdx == activeSlot) emitActiveState()
                    }

                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (slotIdx == activeSlot) emitActiveState()
                    }

                    override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                        if (slotIdx == activeSlot) emitActiveState()
                    }

                    override fun onPositionDiscontinuity(
                        oldPosition: Player.PositionInfo,
                        newPosition: Player.PositionInfo,
                        reason: Int,
                    ) {
                        if (slotIdx == activeSlot && reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) {
                            currentItems.getOrNull(activeIndex)?.let { rewatchCallback?.invoke(it) }
                        }
                    }
                })
            }
    }
    private val boundUrls = arrayOf("", "", "")
    private var activeSlot by mutableIntStateOf(0)
    private var activeIndex by mutableIntStateOf(-1)
    private var rewatchCallback: ((ShortItem) -> Unit)? = null
    private var currentItems: List<ShortItem> = emptyList()

    private fun emitActiveState() {
        val cb = onPlaybackStateChanged ?: return
        val p = slots[activeSlot]
        cb(
            p.isPlaying,
            p.playbackState == Player.STATE_BUFFERING,
            p.currentPosition.coerceAtLeast(0L),
            p.duration.coerceAtLeast(0L),
        )
    }

    fun playerForPage(pageIndex: Int): ExoPlayer? =
        if (pageIndex == activeIndex) slots[activeSlot] else null

    fun prepareWindow(
        items: List<ShortItem>,
        currentIndex: Int,
        autoLoop: Boolean,
        playCurrent: Boolean,
        muted: Boolean,
        onRewatch: (ShortItem) -> Unit,
    ) {
        if (items.isEmpty() || currentIndex !in items.indices) return
        val prevIndex = activeIndex
        currentItems = items
        rewatchCallback = onRewatch
        if (prevIndex >= 0) {
            when (currentIndex - prevIndex) {
                1 -> activeSlot = (activeSlot + 1) % 3
                -1 -> activeSlot = (activeSlot + 2) % 3
            }
        }
        activeIndex = currentIndex
        val slotOrder = listOf(
            currentIndex to activeSlot,
            (currentIndex + 1) to ((activeSlot + 1) % 3),
            (currentIndex - 1) to ((activeSlot + 2) % 3),
        )
        for ((idx, slot) in slotOrder) {
            val player = slots[slot]
            val item = items.getOrNull(idx)
            val url = item?.hlsUrl?.ifBlank { item.streamUrl }.orEmpty()
            val isCurrent = idx == currentIndex
            if (item == null || !item.isPlayableNatively || url.isBlank()) {
                if (boundUrls[slot].isNotEmpty()) {
                    player.stop()
                    player.clearMediaItems()
                    boundUrls[slot] = ""
                }
                continue
            }
            if (boundUrls[slot] != url) {
                val okHttpFactory = OkHttpDataSource.Factory(httpClient).apply {
                    if (item.streamHeaders.isNotEmpty()) {
                        setDefaultRequestProperties(item.streamHeaders)
                    }
                }
                val cacheFactory = CacheDataSource.Factory()
                    .setCache(mediaCache)
                    .setUpstreamDataSourceFactory(okHttpFactory)
                    .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
                val mediaItem = MediaItem.Builder()
                    .setUri(url)
                    .setCustomCacheKey("short:${item.itemKey}")
                    .build()
                val source = DefaultMediaSourceFactory(cacheFactory).createMediaSource(mediaItem)
                player.setMediaSource(source)
                player.prepare()
                boundUrls[slot] = url
            } else if (isCurrent && prevIndex != currentIndex) {
                player.seekTo(0L)
            }
            player.repeatMode = if (autoLoop) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
            player.volume = if (muted) 0f else 1f
            player.playWhenReady = isCurrent && playCurrent
            if (!isCurrent) player.pause()
        }
        emitActiveState()
    }

    fun setPlaying(playing: Boolean) {
        if (!playing) {
            pauseAll()
            return
        }
        slots.forEachIndexed { idx, player ->
            if (idx == activeSlot) {
                player.playWhenReady = true
            } else {
                player.playWhenReady = false
                player.pause()
            }
        }
        emitActiveState()
    }

    fun setSpeed(speed: Float) {
        slots[activeSlot].setPlaybackSpeed(speed.coerceIn(0.5f, 3.0f))
    }

    fun setMuted(muted: Boolean) {
        val v = if (muted) 0f else 1f
        slots.forEach { it.volume = v }
    }

    fun togglePlayPause(): Boolean {
        val p = slots[activeSlot]
        val next = !p.playWhenReady
        p.playWhenReady = next
        return next
    }

    fun currentPositionMs(): Long = slots[activeSlot].currentPosition.coerceAtLeast(0L)
    fun durationMs(): Long = slots[activeSlot].duration.coerceAtLeast(0L)
    fun seekTo(positionMs: Long) {
        slots[activeSlot].seekTo(positionMs.coerceAtLeast(0L))
    }

    fun pauseAll() {
        slots.forEach {
            it.playWhenReady = false
            it.pause()
        }
        emitActiveState()
    }

    fun release() {
        slots.forEach {
            it.playWhenReady = false
            it.stop()
            it.clearMediaItems()
            it.release()
        }
    }
}
