// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import de.faserf.common.widgets.WidgetDataBinding
import de.faserf.common.widgets.WidgetStructuredCache
import de.faserf.ecosystem.http.FaserfHttpPool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

data class CustomMetricResult(
    val label: String,
    val value: String,
    val unit: String = "",
    val updatedAtEpochMs: Long = 0L,
    val fromCache: Boolean = false,
    val error: String = "",
)

/**
 * Fetches custom JSON KPI metrics with dot/bracket JSONPath extraction and persists
 * last-known-good results atomically via [WidgetStructuredCache].
 */
object CustomMetricWidgetLoader {
    private val httpClient = FaserfHttpPool.client(callTimeoutMs = 6_000, followRedirects = true)

    fun extractJsonPath(rawJson: String, path: String): String? {
        val cleanPath = path.trim().removePrefix("$.")
        if (rawJson.isBlank() || cleanPath.isBlank()) return null
        return runCatching {
            var current: Any? = if (rawJson.trimStart().startsWith("[")) JSONArray(rawJson) else JSONObject(rawJson)
            val segments = cleanPath.split('.').filter { it.isNotBlank() }
            for (seg in segments) {
                val arrayMatch = Regex("""^([^\[]+)\[(\d+)]$""").matchEntire(seg)
                if (arrayMatch != null) {
                    val key = arrayMatch.groupValues[1]
                    val idx = arrayMatch.groupValues[2].toInt()
                    val obj = current as? JSONObject ?: return null
                    val arr = obj.optJSONArray(key) ?: return null
                    current = arr.opt(idx)
                } else {
                    val idx = seg.toIntOrNull()
                    current = when {
                        current is JSONObject -> current.opt(seg)
                        current is JSONArray && idx != null -> current.opt(idx)
                        else -> return null
                    }
                }
                if (current == null || current == JSONObject.NULL) return null
            }
            when (current) {
                is Number -> {
                    val d = current.toDouble()
                    if (d % 1.0 == 0.0) d.toLong().toString() else "%.2f".format(d)
                }
                else -> current.toString()
            }
        }.getOrNull()
    }

    suspend fun load(
        context: Context,
        tileKey: String,
        binding: WidgetDataBinding,
    ): CustomMetricResult = withContext(Dispatchers.IO) {
        val url = binding.customApiUrl.trim()
        val label = binding.customApiLabel.ifBlank { "Metric" }
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return@withContext CustomMetricResult(label = label, value = "—", error = "No API URL configured")
        }
        val cacheKey = "$tileKey|$url|${binding.customApiJsonPath}"
        val now = System.currentTimeMillis()
        try {
            val req = Request.Builder().url(url).header("Accept", "application/json").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}")
                val body = resp.body?.string().orEmpty()
                val extracted = extractJsonPath(body, binding.customApiJsonPath) ?: throw IllegalStateException("Path not found")
                val payload = JSONObject()
                    .put("label", label)
                    .put("value", extracted)
                    .put("unit", binding.customApiUnit)
                    .toString()
                WidgetStructuredCache.saveCustomMetric(context, cacheKey, payload, now)
                CustomMetricResult(label, extracted, binding.customApiUnit, now, fromCache = false)
            }
        } catch (err: kotlinx.coroutines.CancellationException) {
            throw err
        } catch (err: Exception) {
            val cached = WidgetStructuredCache.loadCustomMetric(context, cacheKey)
            if (cached != null) {
                val obj = runCatching { JSONObject(cached.payloadJson) }.getOrNull()
                if (obj != null) {
                    return@withContext CustomMetricResult(
                        label = obj.optString("label", label),
                        value = obj.optString("value", "—"),
                        unit = obj.optString("unit", binding.customApiUnit),
                        updatedAtEpochMs = cached.updatedAtEpochMs,
                        fromCache = true,
                        error = err.message.orEmpty(),
                    )
                }
            }
            CustomMetricResult(label = label, value = "—", unit = binding.customApiUnit, error = err.message ?: "Fetch failed")
        }
    }
}
