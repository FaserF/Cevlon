// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.controller

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

private const val GOOGLEAPIS_YT_BASE = "https://youtubei.googleapis.com/youtubei/v1"
private const val YT_SEARCH_URL = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false"
private const val WEB_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
private const val VISIONOS_UA = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
private const val ANDROID_VR_UA = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
private const val IOS_UA = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_1 like Mac OS X)"
private const val VISITOR_TTL_MS = 30L * 60_000L
private const val PREFERRED_MAX_BITRATE_BPS = 4_000_000
private val YT_VIDEO_ID_RE = Regex("^[A-Za-z0-9_-]{11}$")
private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

private data class InnerTubeVideoProfile(
    val clientName: String,
    val clientVersion: String,
    val userAgent: String,
)

private val VIDEO_PROFILES = listOf(
    InnerTubeVideoProfile("VISIONOS", "1.02", VISIONOS_UA),
    InnerTubeVideoProfile("ANDROID_VR", "1.60.19", ANDROID_VR_UA),
    InnerTubeVideoProfile("IOS", "20.10.4", IOS_UA),
)

internal fun parseInnerTubeVideoStream(
    rawJson: String,
    userAgent: String,
    maxHeight: Int = 720,
): Pair<String, Map<String, String>>? {
    val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
    val playStatus = root.optJSONObject("playabilityStatus")?.optString("status").orEmpty()
    if (playStatus.isNotEmpty() && !playStatus.equals("OK", ignoreCase = true)) return null
    val streaming = root.optJSONObject("streamingData") ?: return null

    var bestUrl = ""
    var bestScore = Long.MIN_VALUE
    val headers = mapOf("User-Agent" to userAgent)

    fun considerArray(arr: JSONArray?) {
        if (arr == null) return
        for (i in 0 until arr.length()) {
            val f = arr.optJSONObject(i) ?: continue
            val rawMime = f.optString("mimeType")
            val mime = rawMime.substringBefore(';').trim().lowercase()
            if (!mime.startsWith("video/")) continue
            val url = f.optString("url").takeIf { it.startsWith("https://") } ?: continue
            val height = f.optInt("height", 0)
            val bitrate = f.optInt("averageBitrate", f.optInt("bitrate", 0))
            val withinCap = height in 1..maxHeight
            val heightScore = when {
                withinCap -> 1_000_000_000L + height * 1_000_000L
                height > maxHeight -> (100_000_000L - (height - maxHeight) * 100_000L).coerceAtLeast(0L)
                else -> 50_000_000L
            }
            val lower = rawMime.lowercase()
            val codecBonus = when {
                mime == "video/mp4" && lower.contains("avc1") -> 400_000L
                mime == "video/mp4" -> 250_000L
                lower.contains("vp9") -> 150_000L
                lower.contains("av01") -> 50_000L
                else -> 0L
            }
            val bitrateScore = if (bitrate in 1..PREFERRED_MAX_BITRATE_BPS) bitrate / 100 else 0
            val score = heightScore + codecBonus + bitrateScore
            if (score > bestScore) {
                bestScore = score
                bestUrl = url
            }
        }
    }

    considerArray(streaming.optJSONArray("adaptiveFormats"))
    considerArray(streaming.optJSONArray("formats"))
    if (bestUrl.isNotBlank()) return bestUrl to headers

    val hlsUrl = streaming.optString("hlsManifestUrl").trim()
    if (hlsUrl.startsWith("https://")) return hlsUrl to headers
    return null
}

internal fun parseInnerTubeSearchVideoId(rawJson: String, targetDurationMs: Long): String? {
    val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
    val candidates = mutableListOf<Pair<String, Long>>()
    collectVideoRenderers(root, candidates, maxCount = 10)
    if (candidates.isEmpty()) return null
    if (targetDurationMs <= 0L) return candidates.first().first
    return candidates.minByOrNull { (_, durMs) ->
        if (durMs > 0L) abs(durMs - targetDurationMs) else Long.MAX_VALUE / 2
    }?.first
}

private fun collectVideoRenderers(node: Any?, out: MutableList<Pair<String, Long>>, maxCount: Int) {
    if (out.size >= maxCount || node == null) return
    when (node) {
        is JSONObject -> {
            node.optJSONObject("videoRenderer")?.let { vr ->
                val vid = vr.optString("videoId").trim()
                if (YT_VIDEO_ID_RE.matches(vid)) {
                    val durText = vr.optJSONObject("lengthText")?.optString("simpleText").orEmpty()
                    out.add(vid to parseClockDurationMs(durText))
                }
                return
            }
            val keys = node.keys()
            while (keys.hasNext() && out.size < maxCount) {
                collectVideoRenderers(node.opt(keys.next()), out, maxCount)
            }
        }
        is JSONArray -> {
            for (i in 0 until node.length()) {
                if (out.size >= maxCount) break
                collectVideoRenderers(node.opt(i), out, maxCount)
            }
        }
    }
}

private fun parseClockDurationMs(raw: String): Long {
    if (raw.isBlank()) return 0L
    val segs = raw.trim().split(':').mapNotNull { it.toLongOrNull() }
    return when (segs.size) {
        2 -> (segs[0] * 60 + segs[1]) * 1000L
        3 -> (segs[0] * 3600 + segs[1] * 60 + segs[2]) * 1000L
        else -> 0L
    }
}

/**
 * On-device direct InnerTube resolver for muted inline music videos.
 * Calls `youtubei.googleapis.com` from the device's residential IP using the
 * same client profiles as `InnerTubeAudioClient`. Returns null cleanly if
 * YouTube blocks or requires sign-in (never retries/bypasses challenges).
 */
internal object InlineVideoInnerTubeFallback {
    private val visitorCache = ConcurrentHashMap<String, Pair<String, Long>>()

    fun searchVideoId(http: OkHttpClient, query: String, targetDurationMs: Long): String? {
        val clean = query.trim()
        if (clean.isBlank()) return null
        val payload = JSONObject()
            .put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "WEB")
                        .put("clientVersion", "2.20250101.00.00")
                        .put("hl", "en")
                        .put("gl", "US"),
                ),
            )
            .put("query", clean)
        val req = Request.Builder()
            .url(YT_SEARCH_URL)
            .header("User-Agent", WEB_UA)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        return runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                parseInnerTubeSearchVideoId(resp.body?.string().orEmpty(), targetDurationMs)
            }
        }.getOrNull()
    }

    fun resolveDirectVideo(
        http: OkHttpClient,
        videoId: String,
        maxHeight: Int = 720,
    ): Pair<String, Map<String, String>>? {
        val cleanId = videoId.trim()
        if (!YT_VIDEO_ID_RE.matches(cleanId)) return null
        for (profile in VIDEO_PROFILES) {
            val visitorData = fetchVisitorData(http, profile)
            val clientObj = buildClientObject(profile, visitorData)
            val payload = JSONObject()
                .put("videoId", cleanId)
                .put("cpn", randomNonce(16))
                .put("context", JSONObject().put("client", clientObj))
                .put("contentCheckOk", true)
                .put("racyCheckOk", true)
            val reqBuilder = Request.Builder()
                .url("$GOOGLEAPIS_YT_BASE/player?prettyPrint=false&id=$cleanId&t=${randomNonce(12)}")
                .header("User-Agent", profile.userAgent)
                .header("X-Goog-Api-Format-Version", "2")
            if (!visitorData.isNullOrBlank()) reqBuilder.header("X-Goog-Visitor-Id", visitorData)
            val req = reqBuilder.post(payload.toString().toRequestBody(JSON_MEDIA)).build()
            val resolved = runCatching {
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    parseInnerTubeVideoStream(resp.body?.string().orEmpty(), profile.userAgent, maxHeight)
                }
            }.getOrNull()
            if (resolved != null) return resolved
        }
        return null
    }

    private fun buildClientObject(profile: InnerTubeVideoProfile, visitorData: String?): JSONObject =
        JSONObject().apply {
            put("clientName", profile.clientName)
            put("clientVersion", profile.clientVersion)
            put("hl", "en")
            put("gl", "US")
            if (!visitorData.isNullOrBlank()) put("visitorData", visitorData)
            when (profile.clientName) {
                "VISIONOS" -> {
                    put("deviceMake", "Apple")
                    put("deviceModel", "RealityDevice17,1")
                    put("osName", "visionOS")
                    put("osVersion", "2.3.1.22N900")
                    put("platform", "MOBILE")
                }
                "ANDROID_VR" -> {
                    put("deviceMake", "Oculus")
                    put("deviceModel", "Quest 3")
                    put("osName", "Android")
                    put("osVersion", "12L")
                    put("platform", "MOBILE")
                    put("androidSdkVersion", 32)
                }
                "IOS" -> {
                    put("deviceMake", "Apple")
                    put("deviceModel", "iPhone16,2")
                    put("osName", "iPhone")
                    put("osVersion", "18.3.1.22D72")
                }
            }
        }

    private fun fetchVisitorData(http: OkHttpClient, profile: InnerTubeVideoProfile): String? {
        val now = System.currentTimeMillis()
        visitorCache[profile.clientName]?.let { (v, exp) -> if (now < exp) return v }
        val payload = JSONObject().put("context", JSONObject().put("client", buildClientObject(profile, null)))
        val req = Request.Builder()
            .url("$GOOGLEAPIS_YT_BASE/visitor_id?prettyPrint=false")
            .header("User-Agent", profile.userAgent)
            .header("X-Goog-Api-Format-Version", "2")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()
        val fetched = runCatching {
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                JSONObject(resp.body?.string().orEmpty())
                    .optJSONObject("responseContext")
                    ?.optString("visitorData")
                    ?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
        if (fetched != null) visitorCache[profile.clientName] = fetched to (now + VISITOR_TTL_MS)
        return fetched
    }

    private fun randomNonce(length: Int): String {
        val chars = "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789"
        return buildString(length) { repeat(length) { append(chars.random()) } }
    }
}
