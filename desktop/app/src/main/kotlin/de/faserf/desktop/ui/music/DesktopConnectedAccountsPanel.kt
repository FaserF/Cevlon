// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.ui.music

import de.faserf.desktop.i18n.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.desktop.state.DesktopAccountsHubSnapshot
import de.faserf.desktop.state.DesktopAccountsSyncClient
import de.faserf.desktop.state.DesktopAppController
import de.faserf.desktop.state.DesktopDeviceFlowStart
import de.faserf.desktop.state.DesktopUiState
import de.faserf.desktop.ui.DesktopColors
import de.faserf.desktop.shell.FaserfGlassCard
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.net.URI

private fun openSystemBrowser(url: String) {
    runCatching {
        if (url.isNotBlank() && Desktop.isDesktopSupported()) {
            Desktop.getDesktop().browse(URI(url))
        }
    }
}

@Composable
fun DesktopZeroAccountsBanner(onOpenAccounts: () -> Unit) {
    FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "No accounts linked yet — connect Spotify, YouTube Music, YouTube, or GitHub to sync across all devices.",
                color = DesktopColors.TextPrimary,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f).padding(end = 12.dp),
            )
            Button(onClick = onOpenAccounts) { Text(tr("desk_ui_open_accounts")) }
        }
    }
}

@Composable
fun DesktopConnectedAccountsPanel(
    state: DesktopUiState,
    controller: DesktopAppController,
    onStatusUpdated: (DesktopAccountsHubSnapshot) -> Unit = {},
) {
    val client = remember(controller) { DesktopAccountsSyncClient(controller.hubApi) }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var snapshot by remember { mutableStateOf<DesktopAccountsHubSnapshot?>(null) }
    var notice by remember { mutableStateOf("") }
    var expanded by remember { mutableStateOf<String?>(null) }
    var draft by remember { mutableStateOf("") }
    var linkBothYt by remember { mutableStateOf(true) }
    var activeDevice by remember { mutableStateOf<Pair<String, DesktopDeviceFlowStart>?>(null) }
    var showLocalVault by remember { mutableStateOf(false) }

    fun refresh() {
        scope.launch {
            val next = client.fetchStatus()
            snapshot = next
            onStatusUpdated(next)
        }
    }

    LaunchedEffect(Unit) { refresh() }

    LaunchedEffect(activeDevice) {
        val (prov, flow) = activeDevice ?: return@LaunchedEffect
        val deadline = System.currentTimeMillis() + (flow.expiresInSeconds * 1000L)
        while (System.currentTimeMillis() < deadline && activeDevice?.second?.deviceCode == flow.deviceCode) {
            delay(flow.intervalSeconds * 1000L)
            val poll = if (prov == "github") {
                client.pollGitHubDeviceFlow(flow.deviceCode)
            } else {
                client.pollYouTubeDeviceFlow(flow.deviceCode, linkBothYt)
            }
            if (poll.ok && poll.status == "authorized") {
                activeDevice = null
                notice = "$prov linked (${poll.displayName.ifBlank { "connected" }}) and synced."
                refresh()
                break
            } else if (poll.status != "authorization_pending" && poll.status != "slow_down") {
                activeDevice = null
                notice = poll.error.ifBlank { "Device login cancelled." }
                break
            }
        }
    }

    val snap = snapshot
    Column(
        modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        "Connected Accounts · ${snap?.connectedCount ?: 0}/${snap?.totalProviders ?: 4}",
                        color = DesktopColors.TextPrimary,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        if (snap?.authenticated == true) {
                            "Synced to Launcher user ${snap.userDisplayName.ifBlank { snap.userId }} across all devices."
                        } else {
                            "Sign in with Home Assistant (OIDC) on Hub to sync accounts."
                        },
                        color = DesktopColors.TextMuted,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        val hubBase = state.preferences.resolvedMediaHubBaseUrl.trimEnd('/')
                        if (hubBase.isNotBlank()) openSystemBrowser("$hubBase/#media?tab=accounts")
                    }) { Text(tr("desk_ui_open_hub")) }
                    OutlinedButton(onClick = { refresh() }) { Text(tr("desk_ui_sync")) }
                }
            }
        }

        if (notice.isNotBlank()) {
            Text(notice, color = DesktopColors.AccentSecondary, style = MaterialTheme.typography.bodySmall)
        }

        activeDevice?.let { (prov, flow) ->
            FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Enter this code on $prov (${flow.verificationUrl}):", color = DesktopColors.TextMuted, style = MaterialTheme.typography.labelMedium)
                    Text(flow.userCode, color = DesktopColors.Accent, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { clipboard.setText(AnnotatedString(flow.userCode)) }) { Text(tr("desk_ui_copy_code")) }
                        Button(onClick = { openSystemBrowser(flow.verificationUrl) }) { Text(tr("desk_ui_open_browser")) }
                        TextButton(onClick = { activeDevice = null }) { Text(tr("desk_ui_cancel")) }
                    }
                }
            }
        }

        DesktopAccountsSyncClient.PROVIDER_ORDER.forEach { id ->
            val st = snap?.providers?.get(id)
            val label = when (id) {
                "spotify" -> "Spotify"
                "youtube_music" -> "YouTube Music"
                "youtube" -> "YouTube"
                else -> "GitHub"
            }
            val openUrl = when (id) {
                "spotify" -> "https://open.spotify.com"
                "youtube_music" -> "https://music.youtube.com"
                "youtube" -> "https://www.youtube.com"
                else -> "https://github.com/login/device"
            }
            FaserfGlassCard(modifier = Modifier.fillMaxWidth()) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Column {
                            Text(label, color = DesktopColors.TextPrimary, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                if (st?.connected == true) "Connected · ${st.displayName.ifBlank { st.username.ifBlank { "Synced" } }}" else "Not linked",
                                color = if (st?.connected == true) DesktopColors.AccentSecondary else DesktopColors.TextMuted,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (id == "github") {
                                Button(enabled = snap?.authenticated == true, onClick = {
                                    scope.launch {
                                        val started = client.startGitHubDeviceFlow()
                                        if (started.ok) {
                                            activeDevice = "github" to started
                                            openSystemBrowser(started.verificationUrl)
                                        } else notice = started.error
                                    }
                                }) { Text(tr("desk_ui_device_login")) }
                            }
                            if (id == "spotify" && snap?.spotifyOAuthConfigured == true) {
                                Button(onClick = {
                                    scope.launch {
                                        val (ok, urlOrErr) = client.startSpotifyOAuth()
                                        if (ok) openSystemBrowser(urlOrErr) else notice = urlOrErr
                                    }
                                }) { Text(tr("desk_ui_spotify_oauth")) }
                            }
                            if ((id == "youtube" || id == "youtube_music") && snap?.youtubeOAuthConfigured == true) {
                                Button(onClick = {
                                    scope.launch {
                                        val started = client.startYouTubeDeviceFlow()
                                        if (started.ok) {
                                            activeDevice = "youtube" to started
                                            openSystemBrowser(started.verificationUrl)
                                        } else notice = started.error
                                    }
                                }) { Text(tr("desk_ui_device_code")) }
                            }
                            OutlinedButton(onClick = { expanded = if (expanded == id) null else id; draft = "" }) {
                                Text(if (id == "github") "Token" else "Session Login")
                            }
                            if (st?.connected == true) {
                                TextButton(onClick = {
                                    scope.launch {
                                        if (client.disconnect(id)) {
                                            notice = "$label disconnected from synced devices."
                                            refresh()
                                        }
                                    }
                                }) { Text(tr("desk_ui_disconnect")) }
                            }
                        }
                    }

                    if (expanded == id) {
                        if (id == "youtube" || id == "youtube_music") {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(checked = linkBothYt, onCheckedChange = { linkBothYt = it })
                                Text(tr("desk_ui_link_both_yt"), color = DesktopColors.TextPrimary, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        OutlinedTextField(
                            value = draft,
                            onValueChange = { draft = it },
                            label = { Text(if (id == "spotify") "sp_dc cookie or header" else if (id == "github") "GitHub Token" else "Cookie header / OAuth JSON") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(enabled = draft.isNotBlank() && snap?.authenticated == true, onClick = {
                                scope.launch {
                                    val raw = draft.trim()
                                    val res = client.connectSession(
                                        provider = id,
                                        cookie = if (raw.startsWith("{")) "" else raw,
                                        tokenJson = if (raw.startsWith("{")) raw else "",
                                        linkBothYouTube = linkBothYt,
                                    )
                                    notice = if (res.ok) "${res.linkedProviders.joinToString(" & ")} connected & synced." else res.error
                                    if (res.ok) { expanded = null; draft = "" }
                                    refresh()
                                }
                            }) { Text(tr("desk_ui_verify_sync")) }
                            OutlinedButton(onClick = { openSystemBrowser(openUrl) }) { Text("Open $label") }
                        }
                    }
                }
            }
        }

        TextButton(onClick = { showLocalVault = !showLocalVault }) {
            Text(if (showLocalVault) "Hide Local Provider Vault (SoundCloud, Jellyfin)" else "Show Local Provider Vault (SoundCloud, Jellyfin)")
        }
        if (showLocalVault) {
            MusicVaultPanel(state, controller)
        }
    }
}
