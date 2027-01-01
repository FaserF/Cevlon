// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.designsystem.lyrics.LyricLine
import de.faserf.mediahub.service.PlaybackCachePreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

/** Centered animated single-line synced lyric preview beneath album cover with configurable font size. */
@Composable
fun LiveMiniLyricLine(
    lines: List<LyricLine>,
    positionMs: Long,
    onOpenFullLyrics: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (lines.isEmpty()) return
    val ctx = LocalContext.current
    val fontSizeSp = remember(ctx) { PlaybackCachePreferences.getMiniLyricFontSp(ctx) }
    val activeText = lines.lastOrNull { it.startMs <= positionMs }?.text?.trim().orEmpty()
    if (activeText.isEmpty()) return

    AnimatedContent(
        targetState = activeText,
        transitionSpec = {
            (slideInVertically(tween(220)) { it / 2 } + fadeIn(tween(220)))
                .togetherWith(slideOutVertically(tween(180)) { -it / 2 } + fadeOut(tween(180)))
        },
        modifier = modifier
            .fillMaxWidth()
            .clickable(onClick = onOpenFullLyrics)
            .padding(horizontal = 12.dp, vertical = 4.dp),
        label = "mini_lyric_line",
    ) { line ->
        Text(
            text = line,
            color = Color.White.copy(alpha = 0.90f),
            fontSize = fontSizeSp.sp,
            fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Translates lyric lines via Hub `/api/v1/lyrics/translate` first, falling back to a single
 * public batch translate request only when the Hub is unreachable.
 */
object LyricTranslateFallback {
    suspend fun translateLines(
        lines: List<String>,
        targetLang: String,
        hubBaseUrl: String,
        hubToken: String,
    ): List<String> = withContext(Dispatchers.IO) {
        if (lines.isEmpty() || targetLang.isBlank()) return@withContext lines
        val fromHub = tryHubTranslate(lines, targetLang, hubBaseUrl, hubToken)
        if (fromHub != null && fromHub.size == lines.size) return@withContext fromHub
        tryPublicBatchTranslate(lines, targetLang) ?: lines
    }

    private fun tryHubTranslate(
        lines: List<String>,
        targetLang: String,
        baseUrl: String,
        token: String,
    ): List<String>? = runCatching {
        val base = baseUrl.trimEnd('/')
        if (base.isBlank()) return null
        val payload = JSONObject()
            .put("lines", JSONArray(lines))
            .put("target_lang", targetLang)
            .toString()
        val conn = (URL("$base/api/v1/lyrics/translate").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 4_000
            readTimeout = 6_000
            setRequestProperty("Content-Type", "application/json")
            if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }
            if (conn.responseCode !in 200..299) return null
            val json = JSONObject(conn.inputStream.bufferedReader(Charsets.UTF_8).readText())
            val arr = json.optJSONArray("translated") ?: json.optJSONArray("lines") ?: return null
            (0 until arr.length()).map { arr.optString(it) }
        } finally {
            conn.disconnect()
        }
    }.getOrNull()

    private fun tryPublicBatchTranslate(lines: List<String>, targetLang: String): List<String>? = runCatching {
        val joined = lines.joinToString("\n")
        val q = URLEncoder.encode(joined, "UTF-8")
        val tl = URLEncoder.encode(targetLang.trim(), "UTF-8")
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=$tl&dt=t&q=$q"
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4_000
            readTimeout = 6_000
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val root = JSONArray(conn.inputStream.bufferedReader(Charsets.UTF_8).readText())
            val chunks = root.optJSONArray(0) ?: return null
            val translated = buildString {
                for (i in 0 until chunks.length()) {
                    append(chunks.optJSONArray(i)?.optString(0).orEmpty())
                }
            }.split('\n')
            if (translated.size == lines.size) translated else null
        } finally {
            conn.disconnect()
        }
    }.getOrNull()
}
