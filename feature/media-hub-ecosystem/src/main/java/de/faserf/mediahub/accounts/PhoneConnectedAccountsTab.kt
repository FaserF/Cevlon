// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import de.faserf.common.EcosystemConfigStore
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SessionIsolationMode
import de.faserf.mediacore.auth.SpotifySessionData
import de.faserf.mediacore.auth.YouTubeSessionData
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@Composable
fun PhoneZeroAccountsBanner(
    onOpenAccounts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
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
                if (german) {
                    "Gastmodus aktiv (YouTube Music) – melde dich für Spotify & eigene Playlists an."
                } else {
                    "Guest Mode active (YouTube Music) — sign in for Spotify & personal playlists."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                modifier = Modifier.weight(1f),
            )
            Button(onClick = onOpenAccounts, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)) {
                Text(if (german) "Verbinden" else "Connect", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

@Composable
fun PhoneConnectedAccountsTab(
    configStore: EcosystemConfigStore,
    onOpenSettings: () -> Unit = {},
    musicOnly: Boolean = false,
    onStatusUpdated: (HubAccountsSnapshot) -> Unit = {},
) {
    val client = remember(configStore) { HubAccountsClient(configStore) }
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val vault = remember(ctx) { MusicCredentialVault.forContext(ctx) }

    var snapshot by remember { mutableStateOf<HubAccountsSnapshot?>(null) }
    var localSpotifyConnected by remember { mutableStateOf(vault.readSpotify()?.spDc?.isNotBlank() == true) }
    var localYouTubeConnected by remember { mutableStateOf(vault.readYouTube()?.cookieHeader?.isNotBlank() == true) }
    var loading by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf("") }
    var webViewProvider by remember { mutableStateOf<String?>(null) }
    var manualProvider by remember { mutableStateOf<String?>(null) }
    var manualInput by remember { mutableStateOf("") }
    var linkBothYt by remember { mutableStateOf(true) }
    var activeDevice by remember { mutableStateOf<Pair<String, DeviceFlowStart>?>(null) }

    fun refreshLocalVault() {
        localSpotifyConnected = vault.readSpotify()?.spDc?.isNotBlank() == true
        localYouTubeConnected = vault.readYouTube()?.cookieHeader?.isNotBlank() == true
    }

    fun refresh() {
        refreshLocalVault()
        loading = true
        scope.launch {
            val synced = client.syncWithLocalVault(vault, deviceId = "android_phone")
            refreshLocalVault()
            snapshot = synced.snapshot
            loading = false
            onStatusUpdated(synced.snapshot)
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
                notice = poll.error.ifBlank { if (german) "Geräte-Anmeldung abgebrochen." else "Device login cancelled." }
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
                refreshLocalVault()
                if (!vault.readPrivacy().canMirrorCredentialsToHub) {
                    notice = if (german) {
                        "$prov sicher auf diesem Gerät gespeichert (getrennte Gerätesitzung)."
                    } else {
                        "$prov saved securely on this device (separate per-device isolation)."
                    }
                    refresh()
                    return@ProviderWebViewLoginDialog
                }
                notice = if (german) "Prüfe & synchronisiere $prov mit Hub…" else "Verifying & syncing $prov to Hub…"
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
                        if (german) {
                            "Lokal gespeichert (Hub-Sync fehlgeschlagen: ${res.error})"
                        } else {
                            "Saved on device (Hub sync failed: ${res.error})"
                        }
                    }
                    refresh()
                }
            },
        )
    }

    val snap = snapshot
    val effectiveConnectedCount = HubAccountsClient.PROVIDER_ORDER.count { id ->
        val hubOk = snap?.providers?.get(id)?.connected == true
        val localOk = when (id) {
            "spotify" -> localSpotifyConnected
            "youtube", "youtube_music" -> localYouTubeConnected
            else -> false
        }
        hubOk || localOk
    }

    val visibleProviders = remember(musicOnly) {
        if (musicOnly) listOf("spotify", "youtube_music") else HubAccountsClient.PROVIDER_ORDER
    }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = 12.dp,
            bottom = de.faserf.designsystem.components.LocalBottomBarInsetDp.current + 28.dp,
        ),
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
                            if (german) {
                                "Verknüpfte Konten · $effectiveConnectedCount/${visibleProviders.size}"
                            } else {
                                "Connected Accounts · $effectiveConnectedCount/${visibleProviders.size}"
                            },
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            if (snap?.authenticated == true) {
                                if (german) {
                                    "Synchronisiert mit ${snap.userDisplayName.ifBlank { snap.userId }}"
                                } else {
                                    "Synced to ${snap.userDisplayName.ifBlank { snap.userId }}"
                                }
                            } else {
                                if (german) {
                                    "Lokal gespeichert. Für Geräte-Sync in den Einstellungen mit HA anmelden."
                                } else {
                                    "Saved on-device. Sign in with HA in Settings to sync across devices."
                                }
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    if (snap?.authenticated == false) {
                        TextButton(onClick = onOpenSettings) {
                            Text(if (german) "Einstellungen" else "Settings")
                        }
                    }
                    IconButton(onClick = { refresh() }, enabled = !loading) {
                        Icon(Icons.Rounded.Refresh, contentDescription = if (german) "Konten aktualisieren" else "Refresh accounts")
                    }
                }
            }
        }

        item {
            PrivacyAndTierControlsCard(
                onRecheckTier = {
                    notice = if (german) "Stufe geprüft." else "Tier re-checked."
                    refresh()
                },
                onReloginSeparately = {
                    vault.updatePrivacy {
                        it.copy(
                            sessionIsolationMode = SessionIsolationMode.SEPARATE_PER_DEVICE,
                            allowHubSync = false,
                        )
                    }
                    vault.signOutAll()
                    refreshLocalVault()
                    notice = if (german) {
                        "Lokale Sitzungen gelöscht. Melde dich separat auf diesem Gerät an."
                    } else {
                        "Local sessions cleared. Sign in separately on this device."
                    }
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
                        Text(if (german) "Code auf $prov eingeben:" else "Enter code on $prov:", style = MaterialTheme.typography.labelMedium)
                        Text(flow.userCode, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                        Text(flow.verificationUrl, style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(flow.verificationUrl))) }
                            }) { Text(if (german) "Browser öffnen" else "Open Browser") }
                            OutlinedButton(onClick = { activeDevice = null }) { Text(if (german) "Abbrechen" else "Cancel") }
                        }
                    }
                }
            }
        }

        items(visibleProviders, key = { it }) { id ->
            val st = snap?.providers?.get(id)
            val localConnected = when (id) {
                "spotify" -> localSpotifyConnected
                "youtube", "youtube_music" -> localYouTubeConnected
                else -> false
            }
            val (isConnected, statusLabel) = HubAccountsClient.resolveConnectionLabel(
                hubConnected = st?.connected == true,
                hubDisplay = st?.displayName.orEmpty().ifBlank { st?.username.orEmpty() },
                localConnected = localConnected,
                german = german,
            )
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
                        if (isConnected) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        }
                        Text(statusLabel, style = MaterialTheme.typography.labelSmall)
                    }
                    if (id == "youtube_music" || id == "youtube") {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.fillMaxWidth()) {
                            Text(
                                if (german) "YouTube & YouTube Music gemeinsam verknüpfen" else "Link both YouTube & YouTube Music",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                            )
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
                            }) { Text(if (german) "Geräte-Login" else "Device Login") }
                        } else {
                            Button(onClick = { webViewProvider = id }) {
                                Text(
                                    if (isConnected) {
                                        if (german) "Wechseln" else "Switch"
                                    } else {
                                        if (german) "Anmelden" else "Sign In"
                                    },
                                )
                            }
                            OutlinedButton(onClick = { manualProvider = if (manualProvider == id) null else id; manualInput = "" }) {
                                Text(stringResource(R.string.media_cookie_action))
                            }
                        }
                        if (isConnected) {
                            TextButton(onClick = {
                                scope.launch {
                                    if (id == "spotify") {
                                        vault.clearSpotify()
                                    } else if ((id == "youtube" || id == "youtube_music") && (linkBothYt || snap?.authenticated != true)) {
                                        // MusicCredentialVault stores one shared KEY_YOUTUBE for YouTube & YouTube Music.
                                        vault.clearYouTube()
                                    }
                                    refreshLocalVault()
                                    val hubOk = if (snap?.authenticated == true) client.disconnect(id, "android_phone") else true
                                    notice = if (hubOk) {
                                        if (german) "$label getrennt." else "$label disconnected."
                                    } else {
                                        if (german) "Lokal getrennt (Hub-Trennung fehlgeschlagen)." else "Cleared locally (Hub disconnect failed)."
                                    }
                                    refresh()
                                }
                            }) { Text(if (german) "Trennen" else "Disconnect") }
                        }
                    }
                    if (manualProvider == id) {
                        OutlinedTextField(
                            value = manualInput,
                            onValueChange = { manualInput = it },
                            label = {
                                Text(
                                    if (id == "spotify") {
                                        if (german) "sp_dc-Cookie" else "sp_dc cookie"
                                    } else {
                                        if (german) "Cookie-Header / OAuth-JSON" else "Cookie header / OAuth JSON"
                                    },
                                )
                            },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(enabled = manualInput.isNotBlank(), onClick = {
                            val raw = manualInput.trim()
                            val isJson = raw.startsWith("{")
                            val validatedLocal = if (isJson) {
                                raw
                            } else {
                                HubAccountsClient.extractValidCredential(id, listOf(raw))
                            }
                            if (validatedLocal == null) {
                                notice = if (id == "spotify") {
                                    if (german) "Ungültiges sp_dc-Cookie (min. 16 Zeichen)." else "Invalid sp_dc cookie (min 16 chars)."
                                } else {
                                    if (german) "Keine gültigen YouTube-Auth-Cookies erkannt." else "No valid YouTube auth cookies detected."
                                }
                                return@Button
                            }
                            if (!isJson) {
                                if (id == "spotify") {
                                    val prev = vault.readSpotify()
                                    vault.saveSpotify((prev ?: SpotifySessionData()).copy(spDc = validatedLocal, accessToken = "", expiresAtEpochMs = 0L))
                                } else {
                                    val prev = vault.readYouTube()
                                    vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = validatedLocal))
                                }
                                refreshLocalVault()
                            }
                            if (!isJson && !vault.readPrivacy().canMirrorCredentialsToHub) {
                                notice = if (german) "$label lokal auf diesem Gerät gespeichert." else "$label saved locally on this device."
                                manualProvider = null
                                manualInput = ""
                                refresh()
                                return@Button
                            }
                            scope.launch {
                                val res = client.connectSession(
                                    provider = id,
                                    cookie = if (isJson) "" else validatedLocal,
                                    tokenJson = if (isJson) raw else "",
                                    linkBothYouTube = linkBothYt,
                                    deviceId = "android_phone",
                                )
                                notice = if (res.ok) {
                                    manualProvider = null
                                    manualInput = ""
                                    if (german) "$label verbunden & synchronisiert." else "$label connected & synced."
                                } else {
                                    if (german) {
                                        "Lokal gespeichert (Hub-Sync fehlgeschlagen: ${res.error})"
                                    } else {
                                        "Saved locally (Hub sync failed: ${res.error})"
                                    }
                                }
                                refresh()
                            }
                        }) { Text(if (german) "Prüfen & Speichern" else "Verify & Save") }
                    }
                }
            }
        }
    }
}
