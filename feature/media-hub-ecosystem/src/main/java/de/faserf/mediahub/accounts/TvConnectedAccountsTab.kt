// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Surface
import androidx.tv.material3.Button
import androidx.tv.material3.OutlinedButton
import androidx.tv.material3.Text
import com.google.zxing.BarcodeFormat
import com.google.zxing.qrcode.QRCodeWriter
import de.faserf.common.EcosystemConfigStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private fun generateQrBitmap(content: String, sizePx: Int = 320): Bitmap? {
    if (content.isBlank()) return null
    return runCatching {
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx)
        val bmp = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.RGB_565)
        for (x in 0 until sizePx) {
            for (y in 0 until sizePx) {
                bmp.setPixel(x, y, if (matrix.get(x, y)) AndroidColor.BLACK else AndroidColor.WHITE)
            }
        }
        bmp
    }.getOrNull()
}

@Composable
fun TvZeroAccountsBanner(
    onOpenAccounts: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Color.White.copy(alpha = 0.08f),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                "No accounts linked yet — scan a QR code in Accounts to link Spotify, YouTube Music, YouTube, or GitHub.",
                fontSize = 14.sp,
                modifier = Modifier.weight(1f).padding(end = 16.dp),
            )
            Button(onClick = onOpenAccounts) { Text(stringResource(R.string.media_open_accounts)) }
        }
    }
}

/**
 * 10-ft D-Pad optimized Connected Accounts screen (zero remote typing).
 * - GitHub & Google (when configured): real Device Flow + scannable QR + auto-polling
 * - Spotify / YouTube / YouTube Music: Phone-Handoff QR (`#media?tab=accounts&connect=<provider>`) with 3s Hub polling
 */
@Composable
fun TvConnectedAccountsTab(
    configStore: EcosystemConfigStore,
    onOpenQrLogin: () -> Unit = {},
    entryFocusRequester: FocusRequester? = null,
    onStatusUpdated: (HubAccountsSnapshot) -> Unit = {},
) {
    val client = remember(configStore) { HubAccountsClient(configStore) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val vault = remember(ctx) { de.faserf.mediacore.auth.MusicCredentialVault.forContext(ctx) }
    val scope = rememberCoroutineScope()

    var snapshot by remember { mutableStateOf<HubAccountsSnapshot?>(null) }
    var notice by remember { mutableStateOf("") }
    var qrOverlay by remember { mutableStateOf<Triple<String, String, String>?>(null) } // title, url, code
    var pollingProvider by remember { mutableStateOf<String?>(null) }
    var activeDevice by remember { mutableStateOf<Pair<String, DeviceFlowStart>?>(null) }

    fun refresh() {
        scope.launch {
            val synced = client.syncWithLocalVault(vault, deviceId = "android_tv")
            snapshot = synced.snapshot
            onStatusUpdated(synced.snapshot)
        }
    }

    LaunchedEffect(Unit) { refresh() }

    // Poll Hub every 3s while Phone-Handoff QR is displayed
    LaunchedEffect(pollingProvider) {
        val prov = pollingProvider ?: return@LaunchedEffect
        repeat(100) {
            delay(3_000L)
            val next = client.fetchStatus()
            snapshot = next
            onStatusUpdated(next)
            if (next.providers[prov]?.connected == true) {
                val synced = client.syncWithLocalVault(vault, deviceId = "android_tv")
                snapshot = synced.snapshot
                onStatusUpdated(synced.snapshot)
                pollingProvider = null
                qrOverlay = null
                notice = "$prov linked from your phone and synced to TV."
                return@LaunchedEffect
            }
        }
        pollingProvider = null
    }

    // Poll Device Flow while GitHub/Google Device Code QR is displayed
    LaunchedEffect(activeDevice) {
        val (prov, flow) = activeDevice ?: return@LaunchedEffect
        val deadline = System.currentTimeMillis() + (flow.expiresInSeconds * 1000L)
        while (System.currentTimeMillis() < deadline && activeDevice?.second?.deviceCode == flow.deviceCode) {
            delay(flow.intervalSeconds * 1000L)
            val poll = if (prov == "github") {
                client.pollGitHubDeviceFlow(flow.deviceCode, deviceId = "android_tv")
            } else {
                client.pollYouTubeDeviceFlow(flow.deviceCode, linkBothYouTube = true, deviceId = "android_tv")
            }
            if (poll.ok && poll.status == "authorized") {
                activeDevice = null
                qrOverlay = null
                notice = "$prov linked (${poll.displayName.ifBlank { "connected" }}) and synced."
                refresh()
                break
            } else if (poll.status != "authorization_pending" && poll.status != "slow_down") {
                activeDevice = null
                qrOverlay = null
                notice = poll.error.ifBlank { "Device login cancelled." }
                break
            }
        }
    }

    val activeQr = qrOverlay
    if (activeQr != null) {
        val (title, url, code) = activeQr
        val bmp = remember(url) { generateQrBitmap(url) }
        Row(
            modifier = Modifier.fillMaxSize().padding(24.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(28.dp),
        ) {
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = title,
                    modifier = Modifier.size(220.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(12.dp),
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold)
                if (code.isNotBlank()) {
                    Text(code, fontSize = 36.sp, fontWeight = FontWeight.ExtraBold)
                }
                Text("Scan with your phone or open:\n$url", fontSize = 14.sp)
                Text(stringResource(R.string.media_waiting_confirmation), fontSize = 12.sp)
                OutlinedButton(onClick = { qrOverlay = null; pollingProvider = null; activeDevice = null }) {
                    Text(stringResource(R.string.media_back))
                }
            }
        }
        return
    }

    val snap = snapshot
    LazyColumn(
        modifier = Modifier.fillMaxSize().focusGroup(),
        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    Text(
                        "Connected Accounts · ${snap?.connectedCount ?: 0}/${snap?.totalProviders ?: 4}",
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        if (snap?.authenticated == true) {
                            "Launcher User: ${snap.userDisplayName.ifBlank { snap.userId }}"
                        } else {
                            "Sign in with Home Assistant (QR) first to sync accounts to this TV."
                        },
                        fontSize = 13.sp,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (snap?.authenticated == false) {
                        Button(onClick = onOpenQrLogin) { Text(stringResource(R.string.media_sign_in_ha_qr)) }
                    }
                    OutlinedButton(
                        onClick = { refresh() },
                        modifier = if (entryFocusRequester != null) Modifier.focusRequester(entryFocusRequester) else Modifier,
                    ) { Text(stringResource(R.string.media_refresh)) }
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
                    qrOverlay = null
                    pollingProvider = null
                    activeDevice = null
                    notice = "Use Device Code + QR to sign in separately on this TV."
                },
            )
        }

        if (notice.isNotBlank()) {
            item { Text(notice, fontSize = 13.sp, fontWeight = FontWeight.SemiBold) }
        }

        items(HubAccountsClient.PROVIDER_ORDER, key = { it }) { id ->
            val st = snap?.providers?.get(id)
            val label = when (id) {
                "spotify" -> "Spotify"
                "youtube_music" -> "YouTube Music"
                "youtube" -> "YouTube"
                else -> "GitHub"
            }
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = Color.White.copy(alpha = 0.08f),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(18.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(label, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (st?.connected == true) "Connected · ${st.displayName.ifBlank { st.username.ifBlank { "Synced" } }}" else "Not linked yet",
                            fontSize = 13.sp,
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (id == "github") {
                            Button(onClick = {
                                scope.launch {
                                    val started = client.startGitHubDeviceFlow()
                                    if (started.ok) {
                                        activeDevice = "github" to started
                                        qrOverlay = Triple("GitHub Device Login", started.verificationUrl, started.userCode)
                                    } else {
                                        notice = started.error.ifBlank { "GitHub Device Login unavailable." }
                                    }
                                }
                            }) { Text(stringResource(R.string.media_device_code_qr)) }
                        } else {
                            if ((id == "youtube" || id == "youtube_music") && snap?.youtubeOAuthConfigured == true) {
                                Button(onClick = {
                                    scope.launch {
                                        val started = client.startYouTubeDeviceFlow()
                                        if (started.ok) {
                                            activeDevice = "youtube" to started
                                            val qrUrl = de.faserf.pwaengine.PasskeyAuthTabLauncher.buildTvActivationQrPayload(
                                                started.verificationUrl,
                                                started.userCode,
                                            )
                                            qrOverlay = Triple("Google Device Login (Passkey)", qrUrl, started.userCode)
                                        } else {
                                            notice = started.error.ifBlank { "Google Device Login unavailable." }
                                        }
                                    }
                                }) { Text(stringResource(R.string.media_device_code)) }
                            }
                            Button(onClick = {
                                val hubPub = snap?.hubPublicUrl?.ifBlank { configStore.current.mediaHubPublicUrl.ifBlank { configStore.current.mediaHubUrl } }.orEmpty()
                                val url = HubAccountsClient.buildTvHandoffUrl(hubPub, id)
                                if (url.isNotBlank()) {
                                    pollingProvider = id
                                    qrOverlay = Triple("Connect $label on Phone", url, "")
                                } else {
                                    notice = "Hub URL not configured on TV."
                                }
                            }) { Text(stringResource(R.string.media_link_phone_qr)) }
                        }
                        if (st?.connected == true) {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    if (client.disconnect(id, "android_tv")) {
                                        notice = "$label disconnected."
                                        refresh()
                                    }
                                }
                            }) { Text(stringResource(R.string.media_disconnect)) }
                        }
                    }
                }
            }
        }
    }
}
