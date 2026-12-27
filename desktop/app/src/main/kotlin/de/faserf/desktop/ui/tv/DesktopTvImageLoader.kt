// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.tv

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import de.faserf.tvui.TvPlatformBridge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jetbrains.skia.Image as SkiaImage
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap

/** Desktop/Linux Skiko image cache backing `TvPlatformBridge.AsyncImage` (`classpath:`, `file:`, `http:`). */
object DesktopTvImageCache {
    private val cache = ConcurrentHashMap<String, ImageBitmap>()
    private val http = OkHttpClient()

    fun getCached(key: String): ImageBitmap? = cache[key]

    suspend fun load(model: String): ImageBitmap? = withContext(Dispatchers.IO) {
        cache[model]?.let { return@withContext it }
        val bytes: ByteArray? = runCatching {
            when {
                model.startsWith("classpath:/") -> {
                    val res = model.removePrefix("classpath:")
                    DesktopTvImageCache::class.java.getResourceAsStream(res)?.use { it.readBytes() }
                }
                model.startsWith("file://") -> {
                    val p = Path.of(java.net.URI(model))
                    if (Files.isRegularFile(p)) Files.readAllBytes(p) else null
                }
                model.startsWith("http://") || model.startsWith("https://") -> {
                    http.newCall(Request.Builder().url(model).build()).execute().use { resp ->
                        if (resp.isSuccessful) resp.body?.bytes() else null
                    }
                }
                else -> null
            }
        }.getOrNull()
        val bmp = bytes?.let {
            runCatching { SkiaImage.makeFromEncoded(it).toComposeImageBitmap() }.getOrNull()
        }
        if (bmp != null) {
            if (cache.size > 80) cache.clear()
            cache[model] = bmp
        }
        bmp
    }
}

class DesktopTvPlatformBridge : TvPlatformBridge {
    @Composable
    override fun AsyncImage(
        model: String?,
        contentDescription: String?,
        modifier: Modifier,
        contentScale: ContentScale,
        fallback: @Composable () -> Unit,
    ) {
        if (model.isNullOrBlank()) {
            Box(modifier) { fallback() }
            return
        }
        var bitmap by remember(model) { mutableStateOf(DesktopTvImageCache.getCached(model)) }
        LaunchedEffect(model) {
            if (bitmap == null) {
                bitmap = DesktopTvImageCache.load(model)
            }
        }
        val ready = bitmap
        if (ready != null) {
            Image(
                bitmap = ready,
                contentDescription = contentDescription,
                modifier = modifier,
                contentScale = contentScale,
            )
        } else {
            Box(modifier) { fallback() }
        }
    }

    @Composable
    override fun BackHandler(enabled: Boolean, onBack: () -> Unit) {
        // Key-level Escape/Back handling is applied on the shell root in DesktopTvHostBridge.
        if (!enabled) return
        val ignored = onBack
        @Suppress("UNUSED_EXPRESSION")
        ignored
    }
}

fun Modifier.desktopBackKey(onBack: () -> Unit): Modifier = onPreviewKeyEvent { ev ->
    if (ev.type == KeyEventType.KeyUp && (ev.key == Key.Escape || ev.key == Key.Back)) {
        onBack()
        true
    } else {
        false
    }
}
