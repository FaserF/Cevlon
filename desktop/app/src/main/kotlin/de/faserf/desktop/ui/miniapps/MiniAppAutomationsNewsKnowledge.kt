// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.miniapps

import de.faserf.desktop.i18n.tr

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.shell.FaserfDesktopSkeleton
import de.faserf.desktop.state.DesktopHubApiClient
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import de.faserf.desktop.ui.RoutineStudioView
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** Automations, News & Briefings, and Knowledge & Receipts Mini-Apps on Windows Desktop. */
@Composable
fun MiniAppAutomationsPanel(api: DesktopHubApiClient) {
    RoutineStudioView(api)
}

@Composable
fun MiniAppNewsPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var articles by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        loading = true
        errorMsg = null
        runCatching {
            val res = api.getJson("/api/v1/news/feed")
            val arr = res.optJSONArray("articles") ?: res.optJSONArray("items") ?: JSONArray()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }.onSuccess { articles = it }
            .onFailure { errorMsg = it.message ?: "Failed to load news" }
        loading = false
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh_briefings")) }
        when {
            loading -> repeat(3) { FaserfDesktopSkeleton(modifier = Modifier.fillMaxWidth().height(64.dp)) }
            errorMsg != null -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(errorMsg.orEmpty(), color = DesktopColors.Danger, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { scope.launch { load() } }) { Text(tr("desk_retry")) }
                }
            }
            articles.isEmpty() -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_empty_items"), color = DesktopColors.TextMuted, modifier = Modifier.padding(14.dp))
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(
                    items = articles,
                    key = { art -> art.optString("id").ifBlank { art.optString("url").ifBlank { art.optString("title") } } },
                ) { art ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(art.optString("title"), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(art.optString("summary", art.optString("source")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MiniAppKnowledgePanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var memories by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var receipts by remember { mutableStateOf<List<JSONObject>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    suspend fun load(q: String = "") {
        loading = true
        errorMsg = null
        runCatching {
            val mRes = api.getJson(if (q.isBlank()) "/api/memory?limit=40" else "/api/memory?q=${java.net.URLEncoder.encode(q, Charsets.UTF_8)}&limit=40")
            val mArr = mRes.optJSONArray("memories") ?: mRes.optJSONArray("items") ?: JSONArray()
            val nextMem = (0 until mArr.length()).mapNotNull { mArr.optJSONObject(it) }
            val rRes = api.getJson("/api/receipts")
            val rArr = rRes.optJSONArray("receipts") ?: JSONArray()
            val nextRec = (0 until rArr.length()).mapNotNull { rArr.optJSONObject(it) }
            nextMem to nextRec
        }.onSuccess { (m, r) ->
            memories = m
            receipts = r
        }.onFailure { errorMsg = it.message ?: "Failed to load knowledge" }
        loading = false
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(value = query, onValueChange = { query = it }, placeholder = { Text(tr("desk_pl_search_hybrid_rag_memory")) }, singleLine = true, modifier = Modifier.weight(1f))
            Button(onClick = { scope.launch { load(query.trim()) } }) { Text(tr("desk_pl_search")) }
        }
        when {
            loading -> repeat(3) { FaserfDesktopSkeleton(modifier = Modifier.fillMaxWidth().height(56.dp)) }
            errorMsg != null -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(errorMsg.orEmpty(), color = DesktopColors.Danger, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { scope.launch { load(query.trim()) } }) { Text(tr("desk_retry")) }
                }
            }
            memories.isEmpty() && receipts.isEmpty() -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_empty_items"), color = DesktopColors.TextMuted, modifier = Modifier.padding(14.dp))
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(
                    items = memories,
                    key = { m -> "mem:${m.optString("id").ifBlank { m.optString("key").ifBlank { m.optString("title") } }}" },
                ) { m ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(m.optString("title", m.optString("name", m.optString("key"))), color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                            Text(m.optString("content", m.optString("summary")), color = DesktopColors.TextMuted, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                items(
                    items = receipts.take(10),
                    key = { rc -> "rc:${rc.optString("id", rc.optString("receipt_id"))}" },
                ) { rc ->
                    val rid = rc.optString("id", rc.optString("receipt_id"))
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(rc.optString("action", rid), color = DesktopColors.TextPrimary)
                            OutlinedButton(onClick = { scope.launch { api.postJson("/api/receipts/$rid/rollback"); load(query) } }) { Text(tr("desk_pl_rollback")) }
                        }
                    }
                }
            }
        }
    }
}
