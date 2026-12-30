// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import android.graphics.Bitmap
import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import app.flick.tv.home.ContinueEnrichmentCache
import app.flick.tv.home.DeniedArtworkAuthorities
import coil.compose.AsyncImage
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.NowPlayingDreamBus
import de.faserf.designsystem.media.MediaControlKind
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.designsystem.media.NowPlayingSource
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

data class ResolvedMediaArtwork(
    val url: String? = null,
    val bitmap: Bitmap? = null,
    val accentArgb: Int? = null,
) {
    val hasArtwork: Boolean
        get() = !url.isNullOrBlank() || (bitmap != null && !bitmap.isRecycled && bitmap.width > 16 && bitmap.height > 16)
}

/**
 * Pure 4-tier cover-art resolution helpers (unit-testable without Compose/Android network):
 * 1. Direct allowed URL from envelope.
 * 2. In-memory MediaSession Bitmap (fixes Spotify & system players omitting URLs).
 * 3. Deterministic Jellyfin/YouTube URLs + cached Seerr/ContinueEnrichmentCache URLs.
 * 4. Cached iTunes Search API artwork (600x600) for Music/Audio/Podcast tracks.
 */
object SmartMediaArtworkLookup {
    private const val NEGATIVE_SENTINEL = "__NONE__"
    private val onlineCache = object : LruCache<String, String>(128) {}
    private val ytIdRegex = Regex("^[A-Za-z0-9_-]{11}$")
    private val http by lazy { FaserfHttpPool.client(connectTimeoutMs = 3_000, readTimeoutMs = 3_000) }

    fun resolveDirectUrl(envelope: NowPlayingEnvelope): String? =
        envelope.artworkUrl.takeIf { it.isNotBlank() && DeniedArtworkAuthorities.isAllowed(it) }

    fun buildDeterministicUrl(envelope: NowPlayingEnvelope, cfg: FaserfRuntimeConfig): String? {
        if (envelope.source == NowPlayingSource.CINEMA && envelope.mediaId.isNotBlank() && cfg.jellyfinUrl.isNotBlank()) {
            val base = cfg.jellyfinUrl.trimEnd('/')
            val keyParam = cfg.jellyfinApiKey.takeIf { it.isNotBlank() }?.let { "&api_key=${encode(it)}" }.orEmpty()
            return "$base/Items/${encode(envelope.mediaId)}/Images/Primary?fillWidth=600&quality=88$keyParam"
        }
        val pkgLower = envelope.packageName.lowercase()
        val isYt = envelope.source == NowPlayingSource.VIDEO || pkgLower.contains("youtube") || pkgLower.contains("smarttube")
        if (isYt && ytIdRegex.matches(envelope.mediaId.trim())) {
            return "https://i.ytimg.com/vi/${envelope.mediaId.trim()}/hqdefault.jpg"
        }
        return null
    }

    fun upgradeItunesArtworkUrl(raw: String): String =
        raw.replace(Regex("/\\d+x\\d+bb"), "/600x600bb")

    fun extractBrandAccentArgb(envelope: NowPlayingEnvelope): Int = when {
        envelope.controlKind == MediaControlKind.LIVE_TV -> 0xFFEF4444.toInt()
        envelope.packageName.contains("spotify", ignoreCase = true) -> 0xFF1DB954.toInt()
        envelope.controlKind == MediaControlKind.PODCAST -> 0xFFF59E0B.toInt()
        envelope.source == NowPlayingSource.CINEMA || envelope.controlKind == MediaControlKind.MOVIE_SERIES -> 0xFFA78BFA.toInt()
        envelope.source == NowPlayingSource.VIDEO || envelope.controlKind == MediaControlKind.VIDEO_YT -> 0xFF38BDF8.toInt()
        else -> 0xFF38BDF8.toInt()
    }

    fun extractBitmapAccentArgb(bitmap: Bitmap?): Int? {
        if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) return null
        return runCatching {
            val scaled = Bitmap.createScaledBitmap(bitmap, 6, 6, true)
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            for (x in 0 until scaled.width) {
                for (y in 0 until scaled.height) {
                    val px = scaled.getPixel(x, y)
                    val r = (px shr 16) and 0xFF
                    val g = (px shr 8) and 0xFF
                    val b = px and 0xFF
                    val luma = (r * 299 + g * 587 + b * 114) / 1000
                    if (luma in 35..225) {
                        rSum += r
                        gSum += g
                        bSum += b
                        count++
                    }
                }
            }
            if (scaled !== bitmap) scaled.recycle()
            if (count == 0L) return@runCatching null
            (0xFF shl 24) or
                (((rSum / count).toInt().coerceIn(0, 255)) shl 16) or
                (((gSum / count).toInt().coerceIn(0, 255)) shl 8) or
                ((bSum / count).toInt().coerceIn(0, 255))
        }.getOrNull()
    }

    fun onlineCacheKey(artist: String, title: String): String =
        "${artist.trim().lowercase()}|${title.trim().lowercase()}"

    fun peekItunesCache(artist: String, title: String): String? {
        val raw = synchronized(onlineCache) { onlineCache.get(onlineCacheKey(artist, title)) } ?: return null
        return raw.takeIf { it != NEGATIVE_SENTINEL && it.isNotBlank() }
    }

    suspend fun fetchItunesArtworkUrl(artist: String, title: String): String? = withContext(Dispatchers.IO) {
        if (title.isBlank()) return@withContext null
        val key = onlineCacheKey(artist, title)
        val cached = synchronized(onlineCache) { onlineCache.get(key) }
        if (cached != null) return@withContext cached.takeIf { it != NEGATIVE_SENTINEL }
        val cleanArtist = artist.substringBefore(" · ").trim()
        val query = listOf(cleanArtist, title).filter { it.isNotBlank() }.joinToString(" ")
        val url = "https://itunes.apple.com/search?term=${encode(query)}&media=music&limit=1"
        val resolved = runCatching {
            val req = Request.Builder().url(url).get().build()
            http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                val results = JSONObject(body).optJSONArray("results") ?: return@use null
                val first = results.optJSONObject(0) ?: return@use null
                val rawArt = first.optString("artworkUrl100").ifBlank { first.optString("artworkUrl60") }
                rawArt.takeIf { it.isNotBlank() }?.let(::upgradeItunesArtworkUrl)
            }
        }.getOrNull()
        synchronized(onlineCache) { onlineCache.put(key, resolved ?: NEGATIVE_SENTINEL) }
        resolved
    }

    private fun encode(v: String): String = URLEncoder.encode(v, Charsets.UTF_8.name())
}

@Composable
internal fun rememberSmartMediaArtwork(
    envelope: NowPlayingEnvelope,
    cfg: FaserfRuntimeConfig,
    systemBitmap: Bitmap?,
): ResolvedMediaArtwork {
    val syncDirect = remember(envelope.artworkUrl) { SmartMediaArtworkLookup.resolveDirectUrl(envelope) }
    val matchingBitmap = remember(envelope.sessionFingerprint, envelope.packageName, envelope.title, systemBitmap) {
        when {
            systemBitmap != null && !systemBitmap.isRecycled && envelope.source != NowPlayingSource.REMOTE_DEVICE -> systemBitmap
            envelope.source != NowPlayingSource.REMOTE_DEVICE -> {
                val (key, bmp) = NowPlayingDreamBus.latestSessionArtworkBitmap ?: (null to null)
                val expectedPrefix = "${envelope.packageName}|${envelope.title}"
                if (key != null && bmp != null && !bmp.isRecycled && key.startsWith(expectedPrefix)) bmp else null
            }
            else -> null
        }
    }
    val syncDeterministic = remember(envelope.source, envelope.mediaId, envelope.packageName, cfg.jellyfinUrl) {
        SmartMediaArtworkLookup.buildDeterministicUrl(envelope, cfg)
    }
    val artistToken = remember(envelope.subtitle) { envelope.subtitle.substringBefore(" · ").trim() }
    val syncCachedEnrich = remember(envelope.title, artistToken, envelope.controlKind) {
        ContinueEnrichmentCache.peek(envelope.title)?.artworkUrl
            ?: if (envelope.controlKind in setOf(MediaControlKind.MUSIC, MediaControlKind.PODCAST)) {
                SmartMediaArtworkLookup.peekItunesCache(artistToken, envelope.title)
            } else null
    }
    var asyncUrl by remember(envelope.sessionFingerprint, envelope.title) { mutableStateOf<String?>(null) }

    val immediateUrl = syncDirect ?: syncDeterministic ?: syncCachedEnrich ?: asyncUrl
    LaunchedEffect(envelope.sessionFingerprint, envelope.title, artistToken, envelope.controlKind, immediateUrl, matchingBitmap) {
        if (!immediateUrl.isNullOrBlank() || matchingBitmap != null || envelope.title.isBlank()) return@LaunchedEffect
        val fetched = when (envelope.controlKind) {
            MediaControlKind.MOVIE_SERIES, MediaControlKind.VIDEO_YT, MediaControlKind.LIVE_TV -> {
                ContinueEnrichmentCache.resolveAfterFocusSettle(
                    cfg = cfg,
                    title = envelope.title,
                    needsArtwork = true,
                    needsRatings = false,
                ).artworkUrl
            }
            MediaControlKind.MUSIC, MediaControlKind.PODCAST -> {
                SmartMediaArtworkLookup.fetchItunesArtworkUrl(artistToken, envelope.title)
            }
            MediaControlKind.TV_REMOTE_GENERIC -> null
        }
        if (!fetched.isNullOrBlank()) asyncUrl = fetched
    }

    val finalUrl = syncDirect ?: if (matchingBitmap != null) null else (syncDeterministic ?: syncCachedEnrich ?: asyncUrl)
    val accentArgb = remember(matchingBitmap, envelope.source, envelope.packageName, envelope.controlKind) {
        SmartMediaArtworkLookup.extractBitmapAccentArgb(matchingBitmap)
            ?: SmartMediaArtworkLookup.extractBrandAccentArgb(envelope)
    }
    return ResolvedMediaArtwork(url = finalUrl, bitmap = matchingBitmap, accentArgb = accentArgb)
}

@Composable
internal fun SmartMediaArtworkImage(
    artwork: ResolvedMediaArtwork,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    alpha: Float = 1f,
) {
    var urlFailed by remember(artwork.url) { mutableStateOf(false) }
    when {
        !artwork.url.isNullOrBlank() && !urlFailed -> AsyncImage(
            model = artwork.url,
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            alpha = alpha,
            onError = { urlFailed = true },
            modifier = modifier.fillMaxSize(),
        )
        artwork.bitmap != null && !artwork.bitmap.isRecycled && artwork.bitmap.width > 16 && artwork.bitmap.height > 16 -> Image(
            bitmap = artwork.bitmap.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            alpha = alpha,
            modifier = modifier.fillMaxSize(),
        )
    }
}

internal fun ResolvedMediaArtwork.accentColorOrDefault(fallback: Color): Color =
    accentArgb?.let(::Color) ?: fallback
