// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PhoneZeroAccountsBanner(
    onOpenAccounts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.85f)),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Rounded.Key, contentDescription = null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
            Text(
                "No accounts linked yet — connect Spotify, YouTube Music, YouTube, or GitHub.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onOpenAccounts, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text("Connect", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
fun PhoneConnectedAccountsTab(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit = {},
    onStatusUpdated: (HubAccountsSnapshot) -> Unit = {},
) {
    val client = remember(configStore) { HubAccountsClient(configStore) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current

    var snapshot by remember { mutableStateOf<HubAccountsSnapshot?>(null) }
    var loading by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var webViewProvider by remember { mutableStateOf<String?>(null) }
    var manualProvider by remember { mutableStateOf<String?>(null) }
    var manualInput by remember { mutableStateOf("") }
    var linkBothYt by remember { mutableStateOf(true) }
    var activeDevice by remember { mutableStateOf<Pair<String, DeviceFlowStart>?>(null) }

    fun refresh() {
        loading = true
        scope.launch {
            val next = client.fetchStatus()
            snapshot = next
            loading = false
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
                client.pollGitHubDeviceFlow(flow.deviceCode, deviceId = "android_phone")
            } else {
                client.pollYouTubeDeviceFlow(flow.deviceCode, linkBothYouTube = linkBothYt, deviceId = "android_phone")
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

    webViewProvider?.let { prov ->
        ProviderWebViewLoginDialog(
            provider = prov,
            onDismiss = { webViewProvider = null },
            onCaptured = { secret ->
                webViewProvider = null
                val vault = de.faserf.mediacore.auth.MusicCredentialVault.forContext(ctx)
                if (!vault.readPrivacy().canMirrorCredentialsToHub) {
                    notice = "$prov saved securely on this device (separate per-device isolation)."
                    refresh()
                    return@ProviderWebViewLoginDialog
                }
                notice = "Verifying & syncing $prov to Hub…"
                scope.launch {
                    val res = client.connectSession(
                        provider = prov,
                        cookie = secret,
                        linkBothYouTube = linkBothYt,
                        deviceId = "android_phone",
                    )
                    notice = if (res.ok) {
                        val linked = res.linkedProviders.joinToString(" & ").ifBlank { prov }
                        if (res.warning.isNotBlank()) "Saved $linked. ${res.warning}" else "$linked connected & synced."
                    } else {
                        res.error.ifBlank { "Saved on device; Hub sync failed." }
                    }
                    refresh()
                }
            },
        )
    }

    val snap = snapshot
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Card(shape = RoundedCornerShape(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "Connected Accounts · ${snap?.connectedCount ?: 0}/${snap?.totalProviders ?: 4}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (snap?.authenticated == true) {
                                "Synced to ${snap.userDisplayName.ifBlank { snap.userId }}"
                            } else {
                                "Sign in with Home Assistant (OIDC) in Settings to sync across devices."
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (snap?.authenticated == false) {
                        TextButton(onClick = onOpenSettings) { Text("Settings") }
                    }
                    IconButton(onClick = { refresh() }, enabled = !loading) {
                        Icon(Icons.Rounded.Refresh, contentDescription = "Refresh accounts")
                    }
                }
            }
        }

        item {
            PrivacyAndTierControlsCard(
                onRecheckTier = {
                    notice = "Tier re-checked."
                    refresh()
                },
                onReloginSeparately = {
                    val vault = de.faserf.mediacore.auth.MusicCredentialVault.forContext(ctx)
                    vault.updatePrivacy {
                        it.copy(
                            sessionIsolationMode = de.faserf.mediacore.auth.SessionIsolationMode.SEPARATE_PER_DEVICE,
                            allowHubSync = false,
                        )
                    }
                    vault.signOutAll()
                    notice = "Local sessions cleared. Sign in separately on this device."
                },
            )
        }

        if (notice.isNotBlank()) {
            item {
                Card(shape = RoundedCornerShape(14.dp)) {
                    Text(notice, modifier = Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        activeDevice?.let { (prov, flow) ->
            item {
                Card(shape = RoundedCornerShape(16.dp)) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Enter code on $prov:", style = MaterialTheme.typography.labelMedium)
                        Text(flow.userCode, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(flow.verificationUrl, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(flow.verificationUrl))) }
                            }) { Text("Open Browser") }
                            OutlinedButton(onClick = { activeDevice = null }) { Text("Cancel") }
                        }
                    }
                }
            }
        }

        items(HubAccountsClient.PROVIDER_ORDER, key = { it }) { id ->
            val st = snap?.providers?.get(id)
            val label = when (id) {
                "spotify" -> "Spotify"
                "youtube_music" -> "YouTube Music"
                "youtube" -> "YouTube"
                else -> "GitHub"
            }
            Card(shape = RoundedCornerShape(18.dp)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (st?.connected == true) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Text(st.displayName.ifBlank { st.username.ifBlank { "Synced" } }, style = MaterialTheme.typography.labelSmall)
                        } else {
                            Text("Not linked", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (id == "youtube_music" || id == "youtube") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                            Text("Link both YouTube & YouTube Music", style = MaterialTheme.typography.bodySmall)
                            Switch(checked = linkBothYt, onCheckedChange = { linkBothYt = it })
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (id == "github") {
                            Button(enabled = snap?.authenticated == true, onClick = {
                                scope.launch {
                                    val started = client.startGitHubDeviceFlow()
                                    if (started.ok) {
                                        activeDevice = "github" to started
                                        runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(started.verificationUrl))) }
                                    } else {
                                        notice = started.error.ifBlank { "GitHub Device Login failed." }
                                    }
                                }
                            }) { Text("Device Login") }
                        } else {
                            Button(onClick = { webViewProvider = id }) {
                                Text(if (st?.connected == true) "Switch" else "Sign In")
                            }
                            OutlinedButton(onClick = {
                                val url = if (id == "spotify") {
                                    "https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
                                } else {
                                    "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
                                }
                                de.faserf.pwaengine.PasskeyAuthTabLauncher.launch(ctx, url)
                            }) {
                                Text("Passkey")
                            }
                            OutlinedButton(onClick = { manualProvider = if (manualProvider == id) null else id; manualInput = "" }) {
                                Text("Cookie")
                            }
                        }
                        if (st?.connected == true) {
                            TextButton(onClick = {
                                scope.launch {
                                    if (client.disconnect(id, "android_phone")) {
                                        notice = "$label disconnected."
                                        refresh()
                                    }
                                }
                            }) { Text("Disconnect") }
                        }
                    }
                    if (manualProvider == id) {
                        OutlinedTextField(
                            value = manualInput,
                            onValueChange = { manualInput = it },
                            label = { Text(if (id == "spotify") "sp_dc cookie" else "Cookie header / OAuth JSON") },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(enabled = manualInput.isNotBlank(), onClick = {
                            scope.launch {
                                val raw = manualInput.trim()
                                val res = client.connectSession(
                                    provider = id,
                                    cookie = if (raw.startsWith("{")) "" else raw,
                                    tokenJson = if (raw.startsWith("{")) raw else "",
                                    linkBothYouTube = linkBothYt,
                                    deviceId = "android_phone",
                                )
                                notice = if (res.ok) "$label connected & synced." else res.error.ifBlank { "Failed." }
                                if (res.ok) { manualProvider = null; manualInput = "" }
                                refresh()
                            }
                        }) { Text("Verify & Save") }
                    }
                }
            }
        }
    }
}
