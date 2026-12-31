// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Single app-wide muted looping ExoPlayer pool for track Canvas videos sharing MusicOfflineCacheProvider. */
@UnstableApi
object CanvasVideoPool {
    @Volatile private var player: ExoPlayer? = null
    @Volatile private var loadedUrl: String = ""

    fun getOrCreate(context: Context): ExoPlayer {
        player?.let { return it }
        synchronized(this) {
            player?.let { return it }
            val appCtx = context.applicationContext
            val okHttp = FaserfHttpPool.client(connectTimeoutMs = 5_000, readTimeoutMs = 10_000)
            val dataSourceFactory = MusicOfflineCacheProvider.wrapDataSourceFactory(
                context = appCtx,
                upstream = OkHttpDataSource.Factory(okHttp),
            )
            return ExoPlayer.Builder(appCtx)
                .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
                .build()
                .apply {
                    repeatMode = Player.REPEAT_MODE_ALL
                    volume = 0f
                    playWhenReady = true
                    player = this
                }
        }
    }

    fun preload(context: Context, canvasUrl: String) {
        val clean = canvasUrl.trim()
        if (!clean.startsWith("https://", ignoreCase = true)) return
        if (clean == loadedUrl && player != null) return
        val p = getOrCreate(context)
        loadedUrl = clean
        p.setMediaItem(MediaItem.fromUri(clean))
        p.prepare()
        p.playWhenReady = true
    }

    fun onBackground() {
        player?.stop()
    }

    fun onForeground() {
        if (loadedUrl.isNotBlank()) {
            player?.prepare()
            player?.playWhenReady = true
        }
    }

    fun release() {
        loadedUrl = ""
        player?.release()
        player = null
    }

    suspend fun fetchCanvasUrl(
        baseUrl: String,
        token: String,
        trackId: String,
        title: String,
        artist: String,
        provider: String,
    ): String = withContext(Dispatchers.IO) {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return@withContext ""
        runCatching {
            val qs = buildString {
                append("track_id=").append(URLEncoder.encode(trackId, "UTF-8"))
                append("&title=").append(URLEncoder.encode(title, "UTF-8"))
                append("&artist=").append(URLEncoder.encode(artist, "UTF-8"))
                append("&provider=").append(URLEncoder.encode(provider, "UTF-8"))
            }
            val conn = (URL("$base/api/v1/music/canvas?$qs").openConnection() as HttpURLConnection).apply {
                connectTimeout = 4_000
                readTimeout = 4_000
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                if (conn.responseCode !in 200..299) return@runCatching ""
                val json = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).readText())
                if (!json.optBoolean("found", false)) "" else json.optString("canvas_url").trim()
            } finally {
                conn.disconnect()
            }
        }.getOrDefault("")
    }
}
