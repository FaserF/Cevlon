// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.search

import de.faserf.search.SearchPersonalizationSync
import de.faserf.search.UniversalSearchItem
import de.faserf.search.UserContextMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets

/**
 * 2-way Hermes PG18 pgvector habit sync adapter for Desktop (`POST /api/v1/search/signals`
 * and `GET /api/v1/search/profile`), supporting both select and skip-demotion events.
 */
class DesktopSearchPersonalizationSync(
    private val serverUrlProvider: () -> String,
    private val authTokenProvider: () -> String,
    private val scope: CoroutineScope,
) : SearchPersonalizationSync {
    override fun pushSignalAsync(
        item: UniversalSearchItem,
        rawQuery: String,
        hourOfDay: Int,
        contextMode: UserContextMode,
    ) {
        sendEventAsync(
            eventType = "select",
            itemId = item.id,
            scopeId = item.scope.id,
            title = item.title,
            subtitle = item.subtitle,
            rawQuery = rawQuery,
            hourOfDay = hourOfDay,
            contextMode = contextMode,
        )
    }

    override fun pushSkipSignalAsync(
        skippedItemId: String,
        rawQuery: String,
        hourOfDay: Int,
        contextMode: UserContextMode,
    ) {
        sendEventAsync(
            eventType = "skip",
            itemId = skippedItemId,
            scopeId = "apps",
            title = skippedItemId,
            subtitle = "",
            rawQuery = rawQuery,
            hourOfDay = hourOfDay,
            contextMode = contextMode,
        )
    }

    private fun sendEventAsync(
        eventType: String,
        itemId: String,
        scopeId: String,
        title: String,
        subtitle: String,
        rawQuery: String,
        hourOfDay: Int,
        contextMode: UserContextMode,
    ) {
        val baseUrl = serverUrlProvider().trim().trimEnd('/')
        if (baseUrl.isBlank()) return
        scope.launch(Dispatchers.IO) {
            runCatching {
                val payload = JSONObject()
                    .put("event_type", eventType)
                    .put("item_id", itemId)
                    .put("scope_id", scopeId)
                    .put("title", title)
                    .put("subtitle", subtitle)
                    .put("query", rawQuery)
                    .put("hour_of_day", hourOfDay)
                    .put("context_mode", contextMode.id)
                    .toString()
                val conn = (URL("$baseUrl/api/v1/search/signals").openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 2_000
                    readTimeout = 2_000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json; charset=utf-8")
                    val token = authTokenProvider().trim()
                    if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
                }
                try {
                    conn.outputStream.use { it.write(payload.toByteArray(StandardCharsets.UTF_8)) }
                    conn.responseCode
                } finally {
                    conn.disconnect()
                }
            }
        }
    }

    override suspend fun pullProfileJson(): String? = withContext(Dispatchers.IO) {
        val baseUrl = serverUrlProvider().trim().trimEnd('/')
        if (baseUrl.isBlank()) return@withContext null
        runCatching {
            val conn = (URL("$baseUrl/api/v1/search/profile").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 2_000
                readTimeout = 2_500
                setRequestProperty("Accept", "application/json")
                val token = authTokenProvider().trim()
                if (token.isNotBlank()) setRequestProperty("Authorization", "Bearer $token")
            }
            try {
                if (conn.responseCode in 200..299) {
                    conn.inputStream.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
                } else {
                    null
                }
            } finally {
                conn.disconnect()
            }
        }.getOrNull()
    }
}
