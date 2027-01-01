// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL

data class PodcastDownloadJob(
    val episodeId: String,
    val url: String,
    val title: String,
    val progress: Float = 0f,
    val error: String = "",
)

/** Clear-stream validation rules shared with server podcast policy. */
object PodcastStreamValidation {
    const val MIN_EPISODE_BYTES = 100_000L
    private val REJECT_CT_TOKENS = listOf("html", "xml", "json", "text/", "mpegurl", "dash+xml")
    private val DRM_TOKENS = listOf("widevine", "fairplay", "playready", "drm", "clearkey", ".wvm", ".mpd", ".ism/manifest", "exclusive")

    fun isDrmUrlOrType(url: String, contentType: String = ""): Boolean {
        val hay = "$url $contentType".lowercase()
        return DRM_TOKENS.any { hay.contains(it) }
    }

    fun isClearAudioContentType(contentType: String): Boolean {
        val base = contentType.substringBefore(';').trim().lowercase()
        if (base.isEmpty()) return true
        if (REJECT_CT_TOKENS.any { base.contains(it) }) return false
        return base.startsWith("audio/") || base == "application/ogg" ||
            base == "application/mp4" || base == "application/octet-stream" || base == "binary/octet-stream"
    }

    fun matchesAudioMagic(bytes: ByteArray): Boolean {
        if (bytes.size < 4) return false
        if (bytes[0] == 'I'.code.toByte() && bytes[1] == 'D'.code.toByte() && bytes[2] == '3'.code.toByte()) return true
        if ((bytes[0].toInt() and 0xFF) == 0xFF && (bytes[1].toInt() and 0xE0) == 0xE0) return true
        if (bytes.size >= 8 && bytes.copyOfRange(4, 8).contentEquals("ftyp".toByteArray())) return true
        val head4 = bytes.copyOfRange(0, 4).toString(Charsets.ISO_8859_1)
        return head4 == "OggS" || head4 == "RIFF" || head4 == "fLaC"
    }
}

/** Single-worker HTTPS podcast downloader with byte-range resume and `podcasts-pending.json` persistence. */
class ClearStreamPodcastDownloader(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dir: File get() = File(context.filesDir, "podcast_offline").apply { mkdirs() }
    private val pendingFile: File get() = File(dir, "podcasts-pending.json")
    private val _state = MutableStateFlow<List<PodcastDownloadJob>>(emptyList())
    val state: StateFlow<List<PodcastDownloadJob>> = _state
    private val running = java.util.concurrent.atomic.AtomicBoolean(false)

    fun enqueue(episodeId: String, url: String, title: String): Result<Unit> {
        val trimmed = url.trim()
        if (!trimmed.startsWith("https://", ignoreCase = true)) {
            return Result.failure(IllegalArgumentException("Only HTTPS clear-stream episodes can be downloaded"))
        }
        if (PodcastStreamValidation.isDrmUrlOrType(trimmed)) {
            return Result.failure(IllegalStateException("Protected/DRM-only episodes cannot be downloaded"))
        }
        var snapshot: List<PodcastDownloadJob> = emptyList()
        _state.update { cur ->
            val next = if (cur.none { it.episodeId == episodeId }) cur + PodcastDownloadJob(episodeId, trimmed, title) else cur
            snapshot = next
            next
        }
        persistPending(snapshot)
        pumpQueue()
        return Result.success(Unit)
    }

    fun resumePending() {
        val loaded = loadPending()
        if (loaded.isNotEmpty()) {
            _state.value = loaded
            pumpQueue()
        }
    }

    fun offlineFileFor(episodeId: String): File = File(dir, "${safeKey(episodeId)}.audio")

    private fun safeKey(id: String): String = "episode_${id.replace(Regex("[^a-zA-Z0-9_-]"), "_").take(64)}"

    private fun pumpQueue() {
        if (!running.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (true) {
                    val next = _state.value.firstOrNull { it.error.isEmpty() } ?: break
                    val err = downloadSingle(next)
                    var snapshot: List<PodcastDownloadJob> = emptyList()
                    _state.update { cur ->
                        val updated = if (err == null) {
                            cur.filterNot { it.episodeId == next.episodeId }
                        } else {
                            cur.map { if (it.episodeId == next.episodeId) it.copy(error = err) else it }
                        }
                        snapshot = updated
                        updated
                    }
                    persistPending(snapshot.filter { it.error.isEmpty() })
                }
            } finally {
                running.set(false)
                if (_state.value.any { it.error.isEmpty() }) pumpQueue()
            }
        }
    }

    private fun downloadSingle(job: PodcastDownloadJob): String? {
        val target = offlineFileFor(job.episodeId)
        val partial = File(dir, "${safeKey(job.episodeId)}.part")
        val existingBytes = if (partial.exists()) partial.length() else 0L
        return runCatching {
            val conn = (URL(job.url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 30_000
                if (existingBytes > 0L) setRequestProperty("Range", "bytes=$existingBytes-")
            }
            try {
                val code = conn.responseCode
                if (code != 200 && code != 206) return@runCatching "HTTP $code"
                val ct = conn.contentType.orEmpty()
                if (PodcastStreamValidation.isDrmUrlOrType(job.url, ct)) return@runCatching "DRM-protected episode"
                if (!PodcastStreamValidation.isClearAudioContentType(ct)) return@runCatching "Unsupported content type: $ct"
                val append = code == 206 && existingBytes > 0L
                val totalExpected = conn.contentLengthLong.let { if (it > 0 && append) it + existingBytes else it }
                RandomAccessFile(partial, "rw").use { raf ->
                    if (append) raf.seek(existingBytes) else raf.setLength(0L)
                    conn.inputStream.use { inp ->
                        val buf = ByteArray(16_384)
                        var written = if (append) existingBytes else 0L
                        while (true) {
                            val n = inp.read(buf)
                            if (n <= 0) break
                            raf.write(buf, 0, n)
                            written += n
                            if (totalExpected > 0) {
                                val pct = (written.toFloat() / totalExpected.toFloat()).coerceIn(0f, 1f)
                                _state.update { cur ->
                                    cur.map { if (it.episodeId == job.episodeId) it.copy(progress = pct) else it }
                                }
                            }
                        }
                    }
                }
                if (partial.length() < PodcastStreamValidation.MIN_EPISODE_BYTES) {
                    partial.delete()
                    return@runCatching "Episode file too small"
                }
                val head = ByteArray(16)
                partial.inputStream().use { it.read(head) }
                if (!PodcastStreamValidation.matchesAudioMagic(head)) {
                    partial.delete()
                    return@runCatching "Invalid audio header"
                }
                if (!partial.renameTo(target)) {
                    partial.copyTo(target, overwrite = true)
                    partial.delete()
                }
                null
            } finally {
                conn.disconnect()
            }
        }.getOrElse { it.message ?: "Download failed" }
    }

    private fun persistPending(items: List<PodcastDownloadJob>) {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("id", it.episodeId).put("url", it.url).put("title", it.title))
        }
        runCatching { pendingFile.writeText(arr.toString(), Charsets.UTF_8) }
    }

    private fun loadPending(): List<PodcastDownloadJob> = runCatching {
        if (!pendingFile.exists()) return emptyList()
        val arr = JSONArray(pendingFile.readText(Charsets.UTF_8))
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            PodcastDownloadJob(o.optString("id"), o.optString("url"), o.optString("title"))
        }
    }.getOrDefault(emptyList())
}
