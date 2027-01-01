// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.agy.client.AgyHubBridgeClient
import de.faserf.agy.client.HaAgyServiceClient
import de.faserf.agy.client.HaAgyWsClient
import de.faserf.agy.model.AgyChatMessage
import de.faserf.agy.model.AgyChatSession
import de.faserf.agy.model.AgyExecutionMode
import de.faserf.agy.model.AgyFleetCounts
import de.faserf.agy.model.AgyPaseoWorker
import de.faserf.agy.model.AgyRelayFallback
import de.faserf.agy.model.AgySnapshot
import de.faserf.agy.model.AgyTriageState
import de.faserf.agy.quota.AgyQuotaSmartRanker
import de.faserf.desktop.state.DesktopHubApiClient
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPreferences
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import de.faserf.desktop.i18n.tr

/**
 * Unified 3-tab Desktop Antigravity virtual app (`Sessions`, `Fleet`, `Node`)
 * combining `ha-agy-headless` (primary) with Hermes Hub `/api/agy/quotas` fallback
 * and Paseo / Code Agents (`/api/paseo/agents`, `/api/hmas/dispatch`).
 */
@Composable
fun DesktopAgentsPanel(
    haUrl: String,
    haToken: String,
    hubApi: DesktopHubApiClient? = null,
    pluginHost: DesktopPluginHost? = null,
    onUpdatePreferences: (((DesktopPreferences) -> DesktopPreferences) -> Unit)? = null,
    onHandoff: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val wsClient = remember { HaAgyWsClient() }
    val serviceClient = remember { HaAgyServiceClient() }
    var activeTab by remember { mutableStateOf("sessions") }
    var snapshot by remember { mutableStateOf(AgySnapshot()) }
    var sessions by remember { mutableStateOf<List<AgyChatSession>>(emptyList()) }
    var fleetCounts by remember { mutableStateOf(AgyFleetCounts()) }
    var triageFilter by remember { mutableStateOf("all") }
    var sourceFilter by remember { mutableStateOf("all") }
    var activeSessionId by remember { mutableStateOf<String?>(null) }
    var messages by remember { mutableStateOf<List<AgyChatMessage>>(emptyList()) }
    var paseoWorkers by remember { mutableStateOf<List<AgyPaseoWorker>>(emptyList()) }
    var backendSource by remember { mutableStateOf("offline") }
    var isSending by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    var execMode by remember {
        val saved = pluginHost?.state?.value?.configs?.get("antigravity")?.options?.get("default_mode")?.toString()
        mutableStateOf(AgyExecutionMode.fromId(saved))
    }
    var relayFallback by remember {
        val saved = pluginHost?.state?.value?.configs?.get("antigravity")?.options?.get("relay_fallback")?.toString()
        mutableStateOf(AgyRelayFallback.fromId(saved))
    }

    fun persistModes(nextMode: AgyExecutionMode, nextRelay: AgyRelayFallback) {
        execMode = nextMode
        relayFallback = nextRelay
        if (pluginHost != null && onUpdatePreferences != null) {
            pluginHost.updatePluginOptions(
                "antigravity",
                mapOf("default_mode" to nextMode.id, "relay_fallback" to nextRelay.id),
                onUpdatePreferences,
            )
        }
        if (hubApi != null) {
            scope.launch {
                runCatching {
                    hubApi.postJson(
                        "/api/agy/modes",
                        JSONObject().put("default_mode", nextMode.id).put("relay_fallback", nextRelay.id),
                    )
                }
            }
        }
    }

    val haConfigured = haUrl.isNotBlank() && haToken.isNotBlank()
    val hubConfigured = hubApi != null

    suspend fun refreshAll() {
        var haOk = false
        if (haConfigured) {
            wsClient.fetchSnapshot(haUrl, haToken).onSuccess { snap ->
                snapshot = snap
                haOk = true
                wsClient.fetchFleetSessions(haUrl, haToken, includeArchived = true).onSuccess { fleet ->
                    sessions = fleet.sessions
                    fleetCounts = fleet.counts
                }.onFailure {
                    snap.instances.firstOrNull()?.entryId?.let { eid ->
                        wsClient.fetchSessions(haUrl, haToken, eid).onSuccess { sessions = it }
                    }
                }
            }.onFailure { status = it.message.orEmpty() }
        }
        var hubOk = false
        if (hubApi != null) {
            runCatching {
                val res = hubApi.getJson("/api/paseo/agents")
                paseoWorkers = AgyHubBridgeClient.parsePaseoWorkers(res.toString())
                hubOk = true
            }
            if (hubApi != null) {
                runCatching {
                    val modes = hubApi.getJson("/api/agy/modes")
                    val modeRaw = modes.optString("default_mode", "").ifBlank { execMode.id }
                    val relayRaw = modes.optString("relay_fallback", "").ifBlank { relayFallback.id }
                    execMode = AgyExecutionMode.fromId(modeRaw)
                    relayFallback = AgyRelayFallback.fromId(relayRaw)
                }
            }
            if (!haOk) {
                runCatching {
                    val quotas = hubApi.getJson("/api/agy/quotas")
                    snapshot = AgyHubBridgeClient.parseHubQuotasToSnapshot(quotas.toString())
                    hubOk = true
                }.onFailure { status = it.message.orEmpty() }
            }
        }
        backendSource = when {
            haOk && hubOk -> "hybrid"
            haOk -> "ha"
            hubOk -> "hub"
            else -> "offline"
        }
    }

    LaunchedEffect(haUrl, haToken, hubApi) { refreshAll() }

    val activeNode = snapshot.instances.firstOrNull()
    val bestSwitch = activeNode?.let { AgyQuotaSmartRanker.recommendBestSwitch(snapshot.accounts, it.activeAccount) }

    Column(modifier = modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Column {
                Text("Antigravity", color = DesktopColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold) // i18n-ignore
                Text("${snapshot.runningCount + paseoWorkers.size} active · ${snapshot.instances.size} node(s) · ${backendSource.uppercase()}", color = DesktopColors.TextMuted, fontSize = 12.sp)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                de.faserf.desktop.ui.handoff.HandoffActionButton(onClick = onHandoff)
                Button(onClick = { scope.launch { refreshAll(); status = "Refreshed" } }) { Text(tr("desk_win_perm_refresh")) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ProviderPill("Sessions (${sessions.size + paseoWorkers.size})", activeTab == "sessions") { activeTab = "sessions" }
            ProviderPill("Fleet (${snapshot.instances.size})", activeTab == "fleet") { activeTab = "fleet" }
            ProviderPill("Node", activeTab == "node") { activeTab = "node" }
        }

        when (activeTab) {
            "sessions" -> DesktopAgentsSessionsTab(
                sessions = sessions,
                fleetCounts = fleetCounts,
                triageFilter = triageFilter,
                sourceFilter = sourceFilter,
                onTriageFilterChange = { triageFilter = it },
                onSourceFilterChange = { sourceFilter = it },
                paseoWorkers = paseoWorkers,
                activeSessionId = activeSessionId,
                messages = messages,
                activeNodeName = activeNode?.remoteName ?: "Fleet",
                isSending = isSending,
                execMode = execMode,
                relayFallback = relayFallback,
                onExecModeChange = { persistModes(it, relayFallback) },
                onRelayFallbackChange = { persistModes(execMode, it) },
                onSelectSession = { sid ->
                    activeSessionId = sid
                    if (haConfigured) scope.launch { wsClient.fetchSessionHistory(haUrl, haToken, sid, activeNode?.entryId).onSuccess { messages = it } }
                },
                onAnswerOption = { s, idx, label ->
                    scope.launch {
                        wsClient.answerSession(haUrl, haToken, s.id, s.nodeEntryId.ifBlank { null }, s.source.wireValue, text = label, optionIndices = listOf(idx))
                            .onSuccess { status = "Answered '$label'"; refreshAll() }
                            .onFailure { status = it.message.orEmpty() }
                    }
                },
                onApproveSession = { s, ok ->
                    scope.launch {
                        wsClient.answerSession(haUrl, haToken, s.id, s.nodeEntryId.ifBlank { null }, s.source.wireValue, approve = ok)
                            .onSuccess { status = if (ok) "Approved" else "Rejected"; refreshAll() }
                            .onFailure { status = it.message.orEmpty() }
                    }
                },
                onNewSession = { activeSessionId = null; messages = emptyList() },
                onSendPrompt = { txt ->
                    scope.launch {
                        isSending = true
                        if (haConfigured) {
                            wsClient.sendPrompt(haUrl, haToken, txt, activeNode?.entryId, activeSessionId)
                                .onSuccess { messages = messages + AgyChatMessage("l_${System.currentTimeMillis()}", "user", txt) }
                                .onFailure { status = it.message.orEmpty() }
                        } else if (hubApi != null) {
                            hubApi.postJson("/api/hmas/dispatch", JSONObject().put("prompt", txt))
                            refreshAll()
                        }
                        isSending = false
                    }
                },
                onStopWorker = { id -> scope.launch { hubApi?.postJson("/api/paseo/agents/$id/stop"); refreshAll() } },
            )
            "fleet" -> DesktopAgentsFleetTab(
                snapshot = snapshot,
                bestSwitch = bestSwitch,
                paseoWorkers = paseoWorkers,
                onWakeNode = { eid -> scope.launch { if (haConfigured) serviceClient.wakeNode(haUrl, haToken, eid) else hubApi?.postJson("/api/agy/nodes/$eid/start"); refreshAll() } },
                onRestartNode = { eid -> scope.launch { if (haConfigured) serviceClient.restartInstance(haUrl, haToken, eid) else hubApi?.postJson("/api/agy/nodes/$eid/restart"); refreshAll() } },
                onSwitchAccount = { email -> scope.launch { if (haConfigured) wsClient.switchAccount(haUrl, haToken, email, activeNode?.entryId) else hubApi?.postJson("/api/agy/switch", JSONObject().put("account", email).put("email", email)); refreshAll() } },
                onDispatchPaseo = { prompt -> scope.launch { hubApi?.postJson("/api/hmas/dispatch", JSONObject().put("prompt", prompt)); refreshAll() } },
                onStopWorker = { id -> scope.launch { hubApi?.postJson("/api/paseo/agents/$id/stop"); refreshAll() } },
            )
            "node" -> DesktopAgentsNodeTab(
                backendSource = backendSource,
                haConfigured = haConfigured,
                hubConfigured = hubConfigured,
                instanceCount = snapshot.instances.size,
                workerCount = paseoWorkers.size,
            )
        }
        if (status.isNotBlank()) Text(status, color = Color(0xFFA78BFA), fontSize = 12.sp)
    }
}
