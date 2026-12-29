// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.model.AgyAccountQuota
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyFleetCounts
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.model.AgyTriageState
import de.faserf.desktop.i18n.LocalDesktopI18n
import de.faserf.desktop.i18n.tr
import de.faserf.desktop.shell.LocalFaserfPalette
import de.faserf.tokens.FaserfEcoAccents

/**
 * Tab content composables for the unified 3-tab Desktop Antigravity virtual app:
 * - Sessions (Master-Detail Split-Pane: HA sessions + Paseo workers + chat composer)
 * - Fleet (Nodes with quota bars, smart switch, Paseo task dispatch & worker controls)
 * - Node (Runtime & backend diagnostics)
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun DesktopAgentsSessionsTab(
    sessions: List<AgyChatSession>,
    fleetCounts: AgyFleetCounts = AgyFleetCounts(),
    triageFilter: String = "all",
    sourceFilter: String = "all",
    onTriageFilterChange: (String) -> Unit = {},
    onSourceFilterChange: (String) -> Unit = {},
    paseoWorkers: List<AgyPaseoWorker>,
    activeSessionId: String?,
    messages: List<AgyChatMessage>,
    activeNodeName: String,
    isSending: Boolean,
    execMode: AgyExecutionMode,
    relayFallback: AgyRelayFallback,
    onExecModeChange: (AgyExecutionMode) -> Unit,
    onRelayFallbackChange: (AgyRelayFallback) -> Unit,
    onSelectSession: (String) -> Unit,
    onAnswerOption: (AgyChatSession, Int, String) -> Unit = { _, _, _ -> },
    onApproveSession: (AgyChatSession, Boolean) -> Unit = { _, _ -> },
    onNewSession: () -> Unit,
    onSendPrompt: (String) -> Unit,
    onStopWorker: (String) -> Unit,
) {
    val palette = LocalFaserfPalette.current
    val lang = LocalDesktopI18n.current.locale.language
    val agentAccent = Color(FaserfEcoAccents.Jellyfin.accent)
    val agentAccentText = if (palette.isDark) Color(FaserfEcoAccents.Jellyfin.accentTextDark) else Color(FaserfEcoAccents.Jellyfin.accentTextLight)
    var draft by remember { mutableStateOf("") }
    var search by remember { mutableStateOf("") }
    val filtered = remember(sessions, search, triageFilter, sourceFilter) {
        sessions.filter { s ->
            val arch = s.archived || s.triageState == AgyTriageState.ARCHIVED
            val matchTriage = when (triageFilter) {
                "archived" -> arch
                "needs_attention" -> !arch && s.triageState.needsAttention
                "running" -> !arch && s.triageState == AgyTriageState.RUNNING
                "swarms" -> !arch && (s.swarmRole != null || s.childSessionIds.isNotEmpty())
                "done" -> !arch && s.triageState == AgyTriageState.DONE
                else -> !arch
            }
            val matchSrc = sourceFilter == "all" || s.source.wireValue.equals(sourceFilter, true)
            val matchSearch = search.isBlank() || s.title.contains(search, true) || s.summary1l.contains(search, true)
            matchTriage && matchSrc && matchSearch
        }
    }

    Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Column(modifier = Modifier.weight(0.38f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text(tr("desk_ui_filter_sessions"), maxLines = 1) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(onClick = onNewSession) { Text(tr("desk_ui_new")) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                ProviderPill("All (${fleetCounts.total})", triageFilter == "all") { onTriageFilterChange("all") }
                ProviderPill("Attention (${fleetCounts.attentionTotal})", triageFilter == "needs_attention") { onTriageFilterChange("needs_attention") }
                ProviderPill("Run (${fleetCounts.running})", triageFilter == "running") { onTriageFilterChange("running") }
                ProviderPill("Done (${fleetCounts.done})", triageFilter == "done") { onTriageFilterChange("done") }
                ProviderPill("Arch (${fleetCounts.archived})", triageFilter == "archived") { onTriageFilterChange("archived") }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (src in listOf("all", "agy", "swarm", "paseo", "hermes")) {
                    ProviderPill(if (src == "all") "All" else src.uppercase(), sourceFilter == src) { onSourceFilterChange(src) }
                }
            }
            LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (paseoWorkers.isNotEmpty()) {
                    item { Text("CODE AGENTS (${paseoWorkers.size})", color = agentAccentText, fontSize = 11.sp, fontWeight = FontWeight.Bold) }
                    items(paseoWorkers, key = { "w_${it.id}" }) { w ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = palette.surface,
                            border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.25f)),
                        ) {
                            Row(modifier = Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(w.title, color = palette.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${w.status.uppercase()} · ${w.node}", color = palette.textMuted, fontSize = 11.sp)
                                }
                                OutlinedButton(onClick = { onStopWorker(w.id) }) { Text(tr("desk_pl_stop"), fontSize = 11.sp) }
                            }
                        }
                    }
                }
                items(filtered, key = { it.id }) { s ->
                    val selected = s.id == activeSessionId
                    Surface(
                        onClick = { onSelectSession(s.id) },
                        shape = RoundedCornerShape(12.dp),
                        color = if (selected) agentAccent.copy(alpha = 0.24f) else palette.surface,
                        border = BorderStroke(1.dp, if (selected) agentAccent else palette.hairline),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(s.title.ifBlank { s.id.take(12) }, color = palette.text, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("${s.source.wireValue.uppercase()}${if (s.nodeName.isNotBlank()) " · ${s.nodeName}" else ""} · ${s.triageState.wireValue}", color = palette.textMuted, fontSize = 10.sp)
                            if (s.summary1l.isNotBlank()) Text(s.summary1l, color = palette.textMuted, fontSize = 11.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            val q = s.pendingQuestion
                            if (q != null) {
                                Text(q.prompt, color = agentAccentText, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 2)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    q.options.take(3).forEach { opt ->
                                        OutlinedButton(onClick = { onAnswerOption(s, opt.index, opt.label) }) { Text(opt.label, fontSize = 10.sp) }
                                    }
                                    if (q.kind == "plan_approval" || q.kind == "permission") {
                                        Button(onClick = { onApproveSession(s, true) }) { Text(tr("desk_approve"), fontSize = 10.sp) }
                                        OutlinedButton(onClick = { onApproveSession(s, false) }) { Text(tr("desk_reject"), fontSize = 10.sp) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        Column(modifier = Modifier.weight(0.64f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.background,
                border = BorderStroke(1.dp, palette.hairline),
                modifier = Modifier.weight(1f).fillMaxWidth(),
            ) {
                LazyColumn(modifier = Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (messages.isEmpty()) {
                        item {
                            Text("Send a message or task to $activeNodeName (or dispatch to Code Agents when HA is offline).", color = palette.textMuted, fontSize = 13.sp)
                        }
                    } else {
                        items(messages, key = { it.id }) { msg ->
                            val isUser = msg.role.equals("user", true)
                            Surface(
                                shape = RoundedCornerShape(12.dp),
                                color = if (isUser) agentAccent.copy(alpha = 0.18f) else palette.surfaceElevated,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(if (isUser) "You" else activeNodeName, color = if (isUser) agentAccentText else palette.accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                    Text(msg.content, color = palette.text, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }
            Text(tr("desk_agy_mode_label"), color = palette.textMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AgyExecutionMode.entries.forEach { mode ->
                    ProviderPill(mode.label(lang), execMode == mode) { onExecModeChange(mode) }
                }
            }
            Text(tr("desk_agy_relay_label"), color = palette.textMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                AgyRelayFallback.entries.forEach { relay ->
                    val relayLabel = if (relay == AgyRelayFallback.OFF) tr("desk_agy_relay_off") else relay.id.replaceFirstChar { it.uppercase() }
                    ProviderPill(relayLabel, relayFallback == relay) { onRelayFallbackChange(relay) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = { Text(tr("desk_agy_prompt_hint", activeNodeName), maxLines = 1) },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    enabled = draft.isNotBlank() && !isSending,
                    onClick = {
                        val txt = execMode.formatPrompt(draft)
                        draft = ""
                        onSendPrompt(txt)
                    },
                ) { Text(if (isSending) "…" else tr("desk_send")) }
            }
        }
    }
}

@Composable
internal fun DesktopAgentsFleetTab(
    snapshot: AgySnapshot,
    bestSwitch: AgyAccountQuota?,
    paseoWorkers: List<AgyPaseoWorker>,
    onWakeNode: (String) -> Unit,
    onRestartNode: (String) -> Unit,
    onSwitchAccount: (String) -> Unit,
    onDispatchPaseo: (String) -> Unit,
    onStopWorker: (String) -> Unit,
) {
    val palette = LocalFaserfPalette.current
    val agentAccent = Color(FaserfEcoAccents.Jellyfin.accent)
    val agentAccentText = if (palette.isDark) Color(FaserfEcoAccents.Jellyfin.accentTextDark) else Color(FaserfEcoAccents.Jellyfin.accentTextLight)
    var paseoDraft by remember { mutableStateOf("") }
    LazyColumn(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        if (bestSwitch != null) {
            item {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = agentAccent.copy(alpha = 0.16f),
                    border = BorderStroke(1.dp, agentAccent.copy(alpha = 0.45f)),
                ) {
                    Row(modifier = Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(tr("desk_ui_smart_quota_switch"), color = agentAccentText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            Text("${bestSwitch.email} (${bestSwitch.tierLabel} · ${bestSwitch.effectivePct?.toInt() ?: 0}%)", color = palette.text, fontSize = 12.sp)
                        }
                        Button(onClick = { onSwitchAccount(bestSwitch.email) }) { Text(tr("desk_ho_switch")) }
                    }
                }
            }
        }
        items(snapshot.instances, key = { it.entryId }) { node ->
            val pct = ((node.gemini5hPct ?: 0.0) / 100.0).toFloat().coerceIn(0f, 1f)
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.accent.copy(alpha = 0.25f)),
            ) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(node.remoteName, color = palette.text, fontWeight = FontWeight.Bold)
                            Text("${node.state.uppercase()} · G5h ${node.gemini5hPct?.toInt() ?: 0}% · ${node.activeAccount}", color = palette.textMuted, fontSize = 12.sp)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { onWakeNode(node.entryId) }) { Text(tr("desk_agents_wake")) }
                            OutlinedButton(onClick = { onRestartNode(node.entryId) }) { Text(tr("desk_agents_restart")) }
                        }
                    }
                    LinearProgressIndicator(progress = { pct }, modifier = Modifier.fillMaxWidth(), color = agentAccent, trackColor = palette.surfaceElevated)
                }
            }
        }
        item {
            Text(tr("desk_ui_code_agents_paseo"), color = agentAccentText, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = paseoDraft, onValueChange = { paseoDraft = it }, placeholder = { Text(tr("desk_ui_dispatch_code_agents_hint")) }, singleLine = true, modifier = Modifier.weight(1f))
                Button(enabled = paseoDraft.isNotBlank(), onClick = { val p = paseoDraft.trim(); paseoDraft = ""; onDispatchPaseo(p) }) { Text(tr("desk_pl_dispatch")) }
            }
        }
        items(paseoWorkers, key = { "fw_${it.id}" }) { w ->
            Surface(
                shape = RoundedCornerShape(12.dp),
                color = palette.surface,
                border = BorderStroke(1.dp, palette.hairline),
            ) {
                Row(modifier = Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(w.title, color = palette.text, fontWeight = FontWeight.SemiBold)
                        Text("${w.status.uppercase()} · ${w.node}", color = palette.textMuted, fontSize = 12.sp)
                    }
                    OutlinedButton(onClick = { onStopWorker(w.id) }) { Text(tr("desk_pl_stop")) }
                }
            }
        }
    }
}

@Composable
internal fun DesktopAgentsNodeTab(
    backendSource: String,
    haConfigured: Boolean,
    hubConfigured: Boolean,
    instanceCount: Int,
    workerCount: Int,
) {
    val palette = LocalFaserfPalette.current
    val agentAccent = Color(FaserfEcoAccents.Jellyfin.accent)
    val agentAccentText = if (palette.isDark) Color(FaserfEcoAccents.Jellyfin.accentTextDark) else Color(FaserfEcoAccents.Jellyfin.accentTextLight)
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Surface(
            shape = RoundedCornerShape(14.dp),
            color = palette.surface,
            border = BorderStroke(1.dp, agentAccent.copy(alpha = 0.28f)),
        ) {
            Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(tr("desk_ui_agy_runtime_diagnostics"), color = palette.text, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                Text("Active backend: ${backendSource.uppercase()}", color = agentAccentText, fontSize = 13.sp)
                Text("Home Assistant (ha-agy-headless): ${if (haConfigured) "Configured" else "Not configured"}", color = palette.text, fontSize = 12.sp)
                Text("Hermes Hub / Paseo API: ${if (hubConfigured) "Configured" else "Not configured"}", color = palette.text, fontSize = 12.sp)
                Text("Nodes: $instanceCount · Code Agent workers: $workerCount", color = palette.textMuted, fontSize = 12.sp)
            }
        }
    }
}
