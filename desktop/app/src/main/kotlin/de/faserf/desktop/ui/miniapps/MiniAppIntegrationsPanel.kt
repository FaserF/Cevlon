// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.miniapps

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
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.FaserfDesktopSkeleton
import de.faserf.desktop.state.DesktopHubApiClient
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.ui.GlassCard
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private data class IntegrationEntry(
    val key: String,
    val name: String,
    val category: String,
)

/** Connected MCPHub servers, Home Assistant custom integrations, office & mail bridges. */
@Composable
fun MiniAppIntegrationsPanel(api: DesktopHubApiClient) {
    val scope = rememberCoroutineScope()
    var entries by remember { mutableStateOf<List<IntegrationEntry>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    suspend fun load() {
        loading = true
        errorMsg = null
        runCatching {
            val res = api.getJson("/api/autopilot/interfaces")
            buildList {
                res.optJSONArray("ha_custom_integrations")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i).trim()
                        if (name.isNotBlank()) add(IntegrationEntry("ha:$name", name, "Home Assistant"))
                    }
                }
                res.optJSONObject("mcphub_domains")?.let { obj ->
                    val keys = obj.keys()
                    while (keys.hasNext()) {
                        val domain = keys.next()
                        val servers = obj.optJSONArray(domain) ?: JSONArray()
                        for (i in 0 until servers.length()) {
                            val name = servers.optString(i).trim()
                            if (name.isNotBlank()) add(IntegrationEntry("mcp:$domain:$name", name, "MCPHub · $domain"))
                        }
                    }
                }
                res.optJSONArray("office_integrations")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val name = arr.optString(i).trim()
                        if (name.isNotBlank()) add(IntegrationEntry("office:$name", name, "Office & Mail"))
                    }
                }
                res.optJSONArray("mail_providers")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val item: JSONObject? = arr.optJSONObject(i)
                        val name = item?.optString("id")?.ifBlank { item.optString("mode") }.orEmpty().ifBlank { arr.optString(i) }.trim()
                        val detail = item?.optString("mode").orEmpty().ifBlank { "Mail Bridge" }
                        if (name.isNotBlank()) add(IntegrationEntry("mail:$name", name, detail))
                    }
                }
            }
        }.onSuccess { entries = it }
            .onFailure { errorMsg = it.message ?: "Failed to load integrations" }
        loading = false
    }

    LaunchedEffect(Unit) { load() }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Button(onClick = { scope.launch { load() } }) { Text(tr("desk_pl_refresh")) }
        when {
            loading -> repeat(3) { FaserfDesktopSkeleton(modifier = Modifier.fillMaxWidth().height(52.dp)) }
            errorMsg != null -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(errorMsg.orEmpty(), color = DesktopColors.Danger, modifier = Modifier.weight(1f))
                    OutlinedButton(onClick = { scope.launch { load() } }) { Text(tr("desk_retry")) }
                }
            }
            entries.isEmpty() -> GlassCard(modifier = Modifier.fillMaxWidth()) {
                Text(tr("desk_empty_items"), color = DesktopColors.TextMuted, modifier = Modifier.padding(14.dp))
            }
            else -> LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(entries, key = { it.key }) { item ->
                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(item.name, color = DesktopColors.TextPrimary, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                            Text(item.category, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
    }
}
