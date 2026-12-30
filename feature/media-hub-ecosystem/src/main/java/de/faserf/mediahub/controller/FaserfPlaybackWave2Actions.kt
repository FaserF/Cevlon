// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import android.content.Context
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import de.faserf.mediacore.cache.BackgroundBudget
import de.faserf.mediacore.cache.PredictiveCachePlanner
import de.faserf.mediacore.cache.PrefetchRequest
import de.faserf.mediacore.cache.PrefetchTier
import de.faserf.mediacore.podcast.PodcastEngine
import de.faserf.mediacore.radio.DynamicRadioTuner
import de.faserf.mediacore.radio.RadioMood
import de.faserf.mediacore.radio.RadioTunerConfig
import de.faserf.mediacore.radio.RadioVariety
import de.faserf.mediacore.sync.PlaybackTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

private fun enc(v: String): String = URLEncoder.encode(v, StandardCharsets.UTF_8.name())

private fun httpGetJson(url: String, token: String): JSONObject {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "GET"
        connectTimeout = 6_000
        readTimeout = 12_000
        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
    }
    return try {
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (text.isBlank()) JSONObject() else JSONObject(text)
    } finally {
        conn.disconnect()
    }
}

private fun httpPostJson(url: String, body: JSONObject, token: String): JSONObject {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        doOutput = true
        connectTimeout = 6_000
        readTimeout = 15_000
        setRequestProperty("Content-Type", "application/json")
        if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
    }
    return try {
        conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val text = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        if (text.isBlank()) JSONObject() else JSONObject(text)
    } finally {
        conn.disconnect()
    }
}

internal fun parseTrackObj(o: JSONObject): PlaybackTrack = PlaybackTrack(
    id = o.optString("id").takeIf { it.isNotBlank() && it != "null" }
        ?: o.optString("track_id").takeIf { it.isNotBlank() && it != "null" }
        ?: o.optString("stream_url", o.optString("uri")).takeIf { it.isNotBlank() && it != "null" }
        ?: "${o.optString("title")}:${o.optString("artist")}",
    uri = o.optString("stream_url", o.optString("uri")),
    title = o.optString("title", "Untitled"),
    artist = o.optString("artist", "Unknown Artist"),
    album = o.optString("album", ""),
    artworkUrl = o.optString("artwork_url", o.optString("artwork")),
    durationMs = (o.optDouble("duration_s", 0.0) * 1000.0).toLong(),
    source = o.optString("source", "media_hub"),
)

/** Registers an [AudioDeviceCallback] to auto-load per-device Audio Lab profiles on route changes. */
fun FaserfPlaybackController.registerAudioDeviceAutoSwitch(context: Context): AudioDeviceCallback? {
    val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return null
    val cb = object : AudioDeviceCallback() {
        private fun applyCurrentRoute() {
            val route = PerDeviceAudioProfileStore.detectActiveRoute(context)
            _uiState.value = _uiState.value.copy(activeAudioRoute = route)
            PerDeviceAudioProfileStore.loadProfile(context, route)?.let { prof ->
                updateAudioLab { cur ->
                    cur.copy(
                        bands = cur.bands.mapIndexed { idx, b -> b.copy(gainDb = prof.eqGainsDb.getOrElse(idx) { 0f }) },
                        lufsTarget = prof.lufsTarget,
                        speedRate = prof.speedRate,
                        pitchSemitones = prof.pitchSemitones,
                    )
                }
            }
        }

        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) = applyCurrentRoute()
        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) = applyCurrentRoute()
    }
    am.registerAudioDeviceCallback(cb, null)
    return cb
}

fun FaserfPlaybackController.translateCurrentLyrics(targetLang: String = "en") {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    val lines = _uiState.value.lyrics.map { it.text }
    if (base.isBlank() || lines.isEmpty()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put("lines", JSONArray(lines)).put("target_lang", targetLang)
            val res = httpPostJson("$base/api/v1/lyrics/translate", body, token)
            val arr = res.optJSONArray("lines") ?: res.optJSONArray("translations") ?: JSONArray()
            val out = buildList {
                for (i in 0 until arr.length()) {
                    val el = arr.opt(i)
                    add(if (el is JSONObject) el.optString("translation", el.optString("text", "")) else el?.toString().orEmpty())
                }
            }
            _uiState.value = _uiState.value.copy(lyricsTranslations = out)
        }.onFailure { de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "translateLyrics failed", it) }
    }
}

fun FaserfPlaybackController.loadRelatedTracks() {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    val track = _uiState.value.track ?: return
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val q = "title=${enc(track.title)}&artist=${enc(track.artist)}&album=${enc(track.album)}&track_id=${enc(track.id)}"
            val res = httpGetJson("$base/api/v1/music/related?$q", token)
            val arr = res.optJSONArray("similar_tracks") ?: JSONArray()
            val tracks = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(parseTrackObj(it)) }
                }
            }
            val creditsObj = res.optJSONObject("credits")
            val credits = if (creditsObj != null) {
                listOfNotNull(
                    creditsObj.optString("primary_artist").takeIf { it.isNotBlank() }?.let { "Artist: $it" },
                    creditsObj.optString("album").takeIf { it.isNotBlank() }?.let { "Album: $it" },
                ).joinToString(" · ")
            } else ""
            _uiState.value = _uiState.value.copy(relatedTracks = tracks, relatedCredits = credits)
        }.onFailure { de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "loadRelatedTracks failed", it) }
    }
}

fun FaserfPlaybackController.loadMusicSamples(limit: Int = 20) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val res = httpGetJson("$base/api/v1/music/samples?limit=$limit", token)
            val arr = res.optJSONArray("samples") ?: JSONArray()
            val items = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(parseTrackObj(it)) }
                }
            }
            _uiState.value = _uiState.value.copy(samplesFeed = items)
        }.onFailure { de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "loadMusicSamples failed", it) }
    }
}

fun FaserfPlaybackController.startTunedRadio(
    seedArtists: List<String>,
    variety: RadioVariety = RadioVariety.BLEND,
    mood: RadioMood = RadioMood.ANY,
) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val cfg = RadioTunerConfig(seedArtists = seedArtists, variety = variety, mood = mood)
    val qs = DynamicRadioTuner.buildQueryParams(cfg).entries.joinToString("&") { "${it.key}=${enc(it.value)}" }
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val res = httpGetJson("$base/api/v1/music/radio-tuner?$qs", token)
            val arr = res.optJSONArray("tracks") ?: JSONArray()
            val tracks = buildList {
                for (i in 0 until arr.length()) {
                    arr.optJSONObject(i)?.let { add(parseTrackObj(it)) }
                }
            }
            if (tracks.isNotEmpty()) {
                kotlinx.coroutines.withContext(Dispatchers.Main) {
                    _uiState.value = _uiState.value.copy(
                        statusMessage = DynamicRadioTuner.buildStationTitle(cfg),
                    )
                    playTrack(tracks.first(), tracks)
                }
            }
        }.onFailure { de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "startTunedRadio failed", it) }
    }
}

fun FaserfPlaybackController.loadReplayAndMixes() {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    scope.launch(Dispatchers.IO) {
        runCatching {
            val stats = httpGetJson("$base/api/v1/stats/replay", token)
            val headline = stats.optString("headline", "${stats.optInt("total_plays", 0)} plays · ${stats.optInt("total_minutes", 0)} min")
            _uiState.value = _uiState.value.copy(replaySummary = headline)
        }.onFailure { de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "loadReplayAndMixes failed", it) }
    }
}

fun FaserfPlaybackController.triggerAiDjAndAsk(prompt: String = "") {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    val ui = _uiState.value
    scope.launch(Dispatchers.IO) {
        runCatching {
            if (prompt.isBlank()) {
                val curObj = ui.track?.let { JSONObject().put("title", it.title).put("artist", it.artist) }
                val res = httpPostJson("$base/api/v1/music/ai-dj/commentary", JSONObject().put("current_track", curObj), token)
                _uiState.value = _uiState.value.copy(aiDjCommentary = res.optString("commentary"))
            } else {
                val res = httpPostJson("$base/api/v1/music/ask", JSONObject().put("prompt", prompt), token)
                _uiState.value = _uiState.value.copy(askMusicAnswer = res.optString("answer"))
            }
        }.onFailure { de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "triggerAiDjAndAsk failed", it) }
    }
}

fun FaserfPlaybackController.scrobbleEvent(track: PlaybackTrack, completed: Boolean, listenedSec: Double = 0.0) {
    val base = configStore.current.mediaHubUrl.trimEnd('/')
    if (base.isBlank()) return
    val token = configStore.current.mediaHubToken.trim()
    val endpoint = if (completed) "/api/v1/scrobble/submit" else "/api/v1/scrobble/now-playing"
    scope.launch(Dispatchers.IO) {
        runCatching {
            val body = JSONObject()
                .put("title", track.title)
                .put("artist", track.artist)
                .put("album", track.album)
                .put("duration_sec", (track.durationMs / 1000L).toInt())
                .put("listened_sec", listenedSec)
            httpPostJson("$base$endpoint", body, token)
        }.onFailure { de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "scrobbleEvent failed", it) }
    }
}

private val podcastQueueCache = java.util.Collections.synchronizedMap(
    java.util.WeakHashMap<FaserfPlaybackController, PodcastProgressQueue>(),
)

internal fun FaserfPlaybackController.podcastProgressQueue(): PodcastProgressQueue =
    synchronized(podcastQueueCache) { podcastQueueCache.getOrPut(this) { PodcastProgressQueue() } }

fun FaserfPlaybackController.loadPodcastFeed(feedUrl: String) {
    val cfg = configStore.current
    val base = cfg.mediaHubUrl.trim().trimEnd('/')
    if (base.isBlank() || !feedUrl.startsWith("https://")) return
    val token = cfg.mediaHubToken.trim()
    val hubScope = PodcastHubScope(base, token)
    val reqGen = _uiState.updateAndGet { it.copy(podcastFeedLoadGen = it.podcastFeedLoadGen + 1L) }.podcastFeedLoadGen
    scope.launch(Dispatchers.IO) {
        try {
            val res = httpGetJson("$base/api/v1/podcasts/feed?url=${enc(feedUrl)}", token)
            val arr = res.optJSONArray("episodes") ?: JSONArray()
            val eps = buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val rawPosMs = if (o.has("position_ms")) o.optLong("position_ms", -1L) else -1L
                    val posMs = if (rawPosMs >= 0L) rawPosMs
                    else o.optLong("position_s", 0L).coerceIn(0L, Long.MAX_VALUE / 1000L) * 1000L
                    add(de.faserf.mediacore.podcast.PodcastEpisode(
                        id = o.optString("id"), feedUrl = feedUrl, title = o.optString("title"),
                        audioUrl = o.optString("audio_url"), durationSec = o.optLong("duration_s", 0L).coerceIn(0L, Long.MAX_VALUE / 1000L),
                        artworkUrl = o.optString("artwork_url"), positionMs = posMs, completed = o.optBoolean("completed", false),
                    ))
                }
            }
            _uiState.update { cur ->
                if (cur.podcastFeedLoadGen != reqGen) cur else {
                    val merged = if (cur.podcastFeedHubScope == hubScope) {
                        val locByKey = cur.podcastEpisodes.filter { it.feedUrl == feedUrl }.associateBy { it.id to it.audioUrl }
                        eps.map { ep -> locByKey[ep.id to ep.audioUrl]?.let { l -> ep.copy(positionMs = maxOf(ep.positionMs, l.positionMs), completed = ep.completed || l.completed) } ?: ep }
                    } else eps
                    cur.copy(podcastEpisodes = merged, podcastFeedHubScope = hubScope)
                }
            }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "loadPodcastFeed failed", e)
        }
    }
}

internal data class PodcastUploadKey(val base: String, val authToken: String, val episodeId: String, val discriminator: String)

internal data class QueuedPodcastProgress(
    val base: String, val token: String, val episodeId: String, val feedUrl: String,
    val positionMs: Long, val durationMs: Long, val completed: Boolean,
) {
    fun toJson(): JSONObject = JSONObject().put("episode_id", episodeId).put("feed_url", feedUrl)
        .put("position_ms", positionMs).put("duration_ms", durationMs).put("completed", completed)
}

internal class PodcastProgressQueue {
    private val lock = Any()
    private val pending = lruMap<QueuedPodcastProgress>()
    private val active = HashMap<PodcastUploadKey, Long>()
    private val completedKeys = lruMap<Boolean>()
    private var nextOwnerId = 0L

    private fun <V> lruMap() = object : LinkedHashMap<PodcastUploadKey, V>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<PodcastUploadKey, V>?): Boolean = size > MAX_LATCHED_KEYS
    }

    fun enqueue(
        base: String, token: String, episodeId: String, feedUrl: String,
        positionMs: Long, durationMs: Long, completed: Boolean, audioUrl: String = "",
    ): Triple<PodcastUploadKey, Long, Boolean> = synchronized(lock) {
        val key = PodcastUploadKey(base, token, episodeId, audioUrl.ifBlank { feedUrl })
        val old = pending[key]
        val mergedCompleted = (completedKeys[key] == true) || (old?.completed == true) || completed
        val mergedFeedUrl = feedUrl.ifBlank { old?.feedUrl.orEmpty() }
        if (mergedCompleted) completedKeys[key] = true
        pending[key] = QueuedPodcastProgress(base, token, episodeId, mergedFeedUrl, positionMs, durationMs, mergedCompleted)
        if (active.containsKey(key)) return@synchronized Triple(key, 0L, false)
        val ownerId = ++nextOwnerId
        active[key] = ownerId
        Triple(key, ownerId, true)
    }

    fun hasPending(key: PodcastUploadKey): Boolean = synchronized(lock) { pending.containsKey(key) }

    fun pollNextOrRelease(key: PodcastUploadKey, ownerId: Long): QueuedPodcastProgress? = synchronized(lock) {
        if (active[key] != ownerId) return@synchronized null
        val item = pending.remove(key)
        if (item == null) active.remove(key)
        item
    }

    fun releaseOnAbort(key: PodcastUploadKey, ownerId: Long, clearPending: Boolean = false) {
        synchronized(lock) {
            if (active[key] == ownerId) {
                active.remove(key)
                if (clearPending) pending.remove(key)
            }
        }
    }

    private companion object { const val MAX_LATCHED_KEYS = 256 }
}

fun FaserfPlaybackController.reportPodcastProgress(
    episodeId: String, positionMs: Long, durationMs: Long, audioUrl: String = "",
    hubBaseOverride: String? = null, hubTokenOverride: String? = null,
): Boolean {
    if (episodeId.isBlank() || scope.coroutineContext[kotlinx.coroutines.Job]?.isActive == false) return false
    val safeDur = durationMs.coerceAtLeast(0L)
    val safePos = if (safeDur > 0L) positionMs.coerceIn(0L, safeDur) else positionMs.coerceAtLeast(0L)
    val done = de.faserf.mediahub.state.PodcastCompletionPolicy.isCompleted(safePos, safeDur)
    val cfg = configStore.current
    val base = (hubBaseOverride ?: cfg.mediaHubUrl).trim().trimEnd('/')
    if (base.isBlank()) return false
    val token = (hubTokenOverride ?: cfg.mediaHubToken).trim()
    val hubScope = PodcastHubScope(base, token)
    fun matchFn(list: List<de.faserf.mediacore.podcast.PodcastEpisode>): (de.faserf.mediacore.podcast.PodcastEpisode) -> Boolean =
        if (audioUrl.isNotBlank()) { ep -> ep.id == episodeId && ep.audioUrl == audioUrl }
        else { val n = list.count { it.id == episodeId }; { ep -> n == 1 && ep.id == episodeId } }
    val updated = _uiState.updateAndGet { cur ->
        if (cur.podcastFeedHubScope != hubScope) cur else {
            val isMatch = matchFn(cur.podcastEpisodes)
            if (cur.podcastEpisodes.none(isMatch)) cur
            else cur.copy(podcastEpisodes = cur.podcastEpisodes.map { ep -> if (isMatch(ep)) ep.copy(positionMs = safePos, completed = ep.completed || done) else ep })
        }
    }
    val matched = if (updated.podcastFeedHubScope == hubScope) updated.podcastEpisodes.firstOrNull(matchFn(updated.podcastEpisodes)) else null
    val feedUrl = matched?.feedUrl.orEmpty()
    val effectiveCompleted = (matched?.completed == true) || done
    val queue = podcastProgressQueue()
    val (key, ownerId, shouldLaunch) = queue.enqueue(base, token, episodeId, feedUrl, safePos, safeDur, effectiveCompleted, audioUrl)
    if (!shouldLaunch) return true
    try {
        val job = scope.launch(Dispatchers.IO) {
            try {
                while (true) {
                    val next = queue.pollNextOrRelease(key, ownerId) ?: break
                    try {
                        httpPostJson("${next.base}/api/v1/podcasts/progress", next.toJson(), next.token)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "reportPodcastProgress failed", e)
                        if (next.completed && !queue.hasPending(key)) {
                            try {
                                kotlinx.coroutines.delay(500L)
                                if (!queue.hasPending(key)) httpPostJson("${next.base}/api/v1/podcasts/progress", next.toJson(), next.token)
                            } catch (ce: kotlinx.coroutines.CancellationException) {
                                throw ce
                            } catch (retryErr: Exception) {
                                de.faserf.common.FaserfLogger.w(FaserfPlaybackController.TAG, "reportPodcastProgress retry failed", retryErr)
                            }
                        }
                    }
                }
            } finally {
                queue.releaseOnAbort(key, ownerId)
            }
        }
        job.invokeOnCompletion { cause -> queue.releaseOnAbort(key, ownerId, clearPending = cause is kotlinx.coroutines.CancellationException) }
        if (job.isCancelled) { queue.releaseOnAbort(key, ownerId, clearPending = true); return false }
    } catch (t: Throwable) {
        queue.releaseOnAbort(key, ownerId, clearPending = true)
        throw t
    }
    return true
}

fun FaserfPlaybackController.appendExtensionLog(entry: String) {
    val updated = (_uiState.value.extensionConsoleLogs + entry).takeLast(50)
    _uiState.value = _uiState.value.copy(extensionConsoleLogs = updated)
}

fun FaserfPlaybackController.planUpcomingCacheTracks(): List<PlaybackTrack> {
    val ui = _uiState.value
    if (ui.queue.isEmpty()) return emptyList()
    val curIdx = ui.queue.indexOfFirst { it.id == ui.track?.id }.coerceAtLeast(0)
    val upcoming = ui.queue.drop(curIdx + 1)
    if (upcoming.isEmpty()) return emptyList()
    val byId = upcoming.associateBy { it.id }
    val candidates = upcoming.mapIndexed { idx, track ->
        val tier = if (idx == 0) PrefetchTier.NEXT else PrefetchTier.QUEUE_HEAD
        PrefetchRequest(trackId = track.id, tier = tier, estimatedBytes = 8L * 1024L * 1024L)
    }
    val thermalStatus = runCatching {
        de.faserf.mediahub.service.MediaThermalAndPowerGuard(appContext).currentThermalStatus()
    }.getOrDefault(0)
    val powerBudget = de.faserf.mediahub.service.MediaThermalAndPowerGuard.computeBudget(
        powerMode = de.faserf.mediahub.service.MediaPowerMode.STANDARD,
        thermalStatus = thermalStatus,
        isBatterySaver = runCatching {
            de.faserf.mediahub.service.MediaThermalAndPowerGuard(appContext).isPowerSaveMode()
        }.getOrDefault(false),
        isMetered = false,
    )
    if (!powerBudget.allowPrefetch) return emptyList()
    return PredictiveCachePlanner().plan(
        candidates = candidates,
        budget = BackgroundBudget(),
        thermalStatus = thermalStatus,
        nowMs = System.currentTimeMillis(),
    ).take(powerBudget.maxPrefetchTracks).mapNotNull { byId[it.trackId] }
}
