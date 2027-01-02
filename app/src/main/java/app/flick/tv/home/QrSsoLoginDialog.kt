package app.flick.tv.home

import app.flick.tv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme as M3Theme
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import app.flick.tv.security.CredentialSignInResult
import app.flick.tv.security.LauncherCredentialManager
import de.faserf.common.DeviceModeHelper
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.HaAuthManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.net.URI
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

/**
 * Real TV SSO & QR Code sign-in modal:
 * - Uses `haPublicUrl` (e.g. Tailnet HTTPS domain) instead of internal LAN IP when configured
 * - Generates a fresh random 6-char pairing code & OAuth state on every open / "New Code" click
 * - Starts an ephemeral local [TvSsoCallbackServer] that receives the OAuth code, exchanges it
 *   for a real Home Assistant token, and offers a mobile fallback form for manual token entry
 */
@Composable
fun QrSsoLoginDialog(
    configStore: EcosystemConfigStore,
    onAuthenticated: (displayName: String) -> Unit,
    onDismiss: () -> Unit,
) {
    val auth = remember { HaAuthManager(configStore) }
    val context = LocalContext.current
    val cfg = configStore.current
    val scope = rememberCoroutineScope()
    var retryKey by remember { mutableIntStateOf(0) }
    var statusText by remember { mutableStateOf("Starting secure pairing session…") }
    var userCode by remember { mutableStateOf("") }
    var targetHost by remember { mutableStateOf("") }
    var qrUrl by remember { mutableStateOf("") }
    var fallbackUrl by remember { mutableStateOf("") }
    var secondsLeft by remember { mutableIntStateOf(300) }
    var connectedUser by remember { mutableStateOf<String?>(null) }
    var activeServer by remember { mutableStateOf<TvSsoCallbackServer?>(null) }

    DisposableEffect(Unit) {
        onDispose { activeServer?.close() }
    }

    androidx.activity.compose.BackHandler(onBack = onDismiss)
    val qrBitmap = remember(qrUrl) { QrBitmap.generate(qrUrl) }

    LaunchedEffect(retryKey, cfg.haUrl, cfg.haPublicUrl, cfg.mediaHubUrl, cfg.mediaHubPublicUrl) {
        activeServer?.close()
        activeServer = null
        connectedUser = null
        secondsLeft = 300

        val freshCode = auth.generatePairingCode()
        val pkce = auth.generatePkce()
        userCode = freshCode

        val haPublic = cfg.haPublicUrl.trimEnd('/').ifBlank { cfg.haUrl.trimEnd('/') }
        val haExchangeBase = cfg.haUrl.trimEnd('/').ifBlank { haPublic }
        val hubUrl = cfg.mediaHubUrl.trimEnd('/')

        // 1. Optional Media Hub TV pairing endpoint (if supported by backend)
        if (hubUrl.isNotBlank()) {
            val started = auth.startTvQrPairing(hubUrl)
            if (started.isSuccess) {
                val s = started.getOrThrow()
                val hubPublic = cfg.mediaHubPublicUrl.trimEnd('/').ifBlank { hubUrl }
                val rawApprove = s.approveUrl.ifBlank { "$hubPublic/pair?code=${s.userCode}" }
                val approveUrl = rewriteOriginIfNeeded(rawApprove, cfg.mediaHubPublicUrl)
                userCode = s.userCode.ifBlank { freshCode }
                targetHost = safeHost(approveUrl)
                qrUrl = approveUrl
                statusText = "Scan with your phone to sign in to Media Hub & Home Assistant"
                repeat(100) {
                    delay(3_000L)
                    secondsLeft = (secondsLeft - 3).coerceAtLeast(0)
                    val polled = auth.pollTvQrPairing(hubUrl, s.token).getOrNull()
                    if (polled != null) {
                        connectedUser = polled.displayName
                        statusText = "Signed in as ${polled.displayName}"
                        runCatching {
                            de.faserf.common.ServerBootstrapSyncClient.syncAndApply(
                                configStore = configStore,
                                tuningStore = null,
                                isTv = !de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride),
                                force = false,
                            )
                        }
                        onAuthenticated(polled.displayName)
                        return@LaunchedEffect
                    }
                }
                statusText = "Code expired — press New Code to refresh"
                return@LaunchedEffect
            }
        }

        // 2. Direct Home Assistant OAuth2 SSO with ephemeral TV callback server (Tailnet-ready)
        if (haPublic.isNotBlank()) {
            targetHost = safeHost(haPublic)
            lateinit var server: TvSsoCallbackServer
            var computedAuthorizeUrl = ""
            server = TvSsoCallbackServer(
                expectedState = freshCode,
                pairingCode = freshCode,
                authorizeUrlProvider = { computedAuthorizeUrl },
                onCodeReceived = { code ->
                    scope.launch {
                        statusText = "Exchanging authorization code…"
                        val res = auth.exchangeAuthorizationCode(
                            haBaseUrl = haExchangeBase,
                            code = code,
                            clientId = server.baseUrl,
                            codeVerifier = pkce.verifier,
                        )
                        res.fold(
                            onSuccess = { session ->
                                connectedUser = session.displayName
                                statusText = "Signed in as ${session.displayName}"
                                runCatching {
                                    de.faserf.common.ServerBootstrapSyncClient.syncAndApply(
                                        configStore = configStore,
                                        tuningStore = null,
                                        isTv = !de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride),
                                        force = false,
                                    )
                                }
                                onAuthenticated(session.displayName)
                            },
                            onFailure = { err ->
                                statusText = "Token exchange failed: ${err.message}"
                            },
                        )
                    }
                },
                onTokenSubmitted = { token, optionalUrl ->
                    scope.launch {
                        configStore.update { cur ->
                            cur.copy(
                                haToken = token,
                                haUrl = optionalUrl?.trimEnd('/') ?: cur.haUrl,
                            )
                        }
                        connectedUser = "Home Assistant"
                        statusText = "Token saved — Home Assistant connected"
                        runCatching {
                            de.faserf.common.ServerBootstrapSyncClient.syncAndApply(
                                configStore = configStore,
                                tuningStore = null,
                                isTv = !de.faserf.common.DeviceModeHelper.isPhoneMode(context, configStore.current.formFactorOverride),
                                force = false,
                            )
                        }
                        onAuthenticated("Home Assistant")
                    }
                },
            )
            server.start()
            activeServer = server
            computedAuthorizeUrl = auth.buildAuthorizeUrl(
                haBaseUrl = haPublic,
                clientId = server.baseUrl,
                redirectUri = server.redirectUri,
                state = freshCode,
                codeChallenge = pkce.challenge,
            )
            fallbackUrl = server.baseUrl
            qrUrl = computedAuthorizeUrl
            statusText = "Scan with your phone to sign in via $targetHost"

            while (secondsLeft > 0 && connectedUser == null) {
                delay(1_000L)
                secondsLeft--
            }
            if (connectedUser == null) {
                statusText = "Session expired — press New Code to generate a fresh code"
                server.close()
            }
        } else {
            qrUrl = ""
            fallbackUrl = ""
            targetHost = ""
            userCode = ""
            statusText = "Configure your Home Assistant server URL in Settings to enable QR sign-in."
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Brush.radialGradient(listOf(M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.87f), M3Theme.colorScheme.scrim.copy(alpha = 0.96f)))),
        contentAlignment = Alignment.Center,
    ) {
        val badgeLabel = buildString {
            append(stringResource(R.string.ui_ha_sso_badge))
        }
        de.faserf.designsystem.components.AdaptiveQrAuthCard(
            badgeLabel = badgeLabel,
            title = stringResource(R.string.ui_sign_in_qr),
            subtitle = statusText,
            pairingCode = userCode.takeIf { it.isNotBlank() },
            accent = if (connectedUser != null) M3ExpressiveTokens.AccentPositive else M3ExpressiveTokens.AccentPrimary,
            qrContent = { _ ->
                when {
                    connectedUser != null -> Icon(Icons.Default.CheckCircle, "Connected", tint = M3ExpressiveTokens.AccentPositive, modifier = Modifier.size(96.dp))
                    qrBitmap != null -> Image(
                        bitmap = qrBitmap.asImageBitmap(),
                        contentDescription = "QR Sign-In",
                        filterQuality = FilterQuality.None,
                        modifier = Modifier.fillMaxSize(),
                    )
                    else -> Icon(Icons.Default.QrCode2, "QR", tint = M3Theme.colorScheme.surfaceContainerHighest, modifier = Modifier.size(96.dp))
                }
            },
            statusContent = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    if (targetHost.isNotBlank()) {
                        Text(targetHost, color = FaserfDarkColors.Info, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                    }
                    if (connectedUser == null && qrUrl.isNotBlank()) {
                        val mm = secondsLeft / 60
                        val ss = secondsLeft % 60
                        Text(
                            "Expires in %d:%02d".format(mm, ss),
                            color = if (secondsLeft < 45) M3ExpressiveTokens.AccentDanger else M3ExpressiveTokens.OnSurfaceSubtle,
                            fontSize = 11.5.sp,
                        )
                    }
                    if (fallbackUrl.isNotBlank() && connectedUser == null) {
                        Text(
                            "Manual token fallback: $fallbackUrl",
                            color = M3ExpressiveTokens.OnSurfaceSubtle,
                            fontSize = 10.5.sp,
                        )
                    }
                }
            },
            actionsContent = {
                val isPhone = remember(context, cfg.formFactorOverride) {
                    runCatching { DeviceModeHelper.isPhoneMode(context, cfg.formFactorOverride) }.getOrDefault(false)
                }
                val startPasskey: () -> Unit = {
                    scope.launch {
                        statusText = "Waiting for Passkey…"
                        when (val res = LauncherCredentialManager.signInWithPasskey(context, configStore)) {
                            is CredentialSignInResult.Success -> {
                                connectedUser = res.displayName
                                statusText = "Signed in as ${res.displayName}"
                                onAuthenticated(res.displayName)
                            }
                            CredentialSignInResult.Cancelled -> statusText = "Passkey sign-in cancelled"
                            is CredentialSignInResult.Unavailable -> statusText = res.reason
                            is CredentialSignInResult.Failure -> statusText = res.reason
                        }
                    }
                }
                val dismissLabel = if (connectedUser != null) "Done" else "Close"
                if (isPhone) {
                    if (connectedUser == null) {
                        androidx.compose.material3.FilledTonalButton(onClick = startPasskey, shape = RoundedCornerShape(999.dp)) {
                            Icon(Icons.Default.Key, null, modifier = Modifier.size(16.dp))
                            androidx.compose.material3.Text(stringResource(R.string.auth_sign_in_passkey), fontSize = 12.5.sp, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    if (qrUrl.isNotBlank() || connectedUser != null) {
                        androidx.compose.material3.Button(onClick = { retryKey++ }, shape = RoundedCornerShape(999.dp)) {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                            androidx.compose.material3.Text(stringResource(R.string.ui_new_code), fontSize = 12.5.sp, modifier = Modifier.padding(start = 6.dp))
                        }
                    }
                    androidx.compose.material3.OutlinedButton(onClick = onDismiss, shape = RoundedCornerShape(999.dp)) {
                        androidx.compose.material3.Text(dismissLabel, fontSize = 12.5.sp)
                    }
                } else {
                    Surface(
                        onClick = { retryKey++ },
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = M3ExpressiveTokens.AccentPrimary, contentColor = M3ExpressiveTokens.SurfaceBase, focusedContainerColor = Color.White, focusedContentColor = M3ExpressiveTokens.SurfaceBase),
                    ) {
                        Row(Modifier.padding(horizontal = 16.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Icon(Icons.Default.Refresh, null, modifier = Modifier.size(16.dp))
                            Text(stringResource(R.string.ui_new_code), fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Surface(
                        onClick = onDismiss,
                        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                        colors = ClickableSurfaceDefaults.colors(containerColor = M3Theme.colorScheme.surfaceContainerHigh.copy(alpha = 0.33f), contentColor = M3Theme.colorScheme.onSurface, focusedContainerColor = M3Theme.colorScheme.primary, focusedContentColor = M3Theme.colorScheme.onPrimary),
                    ) {
                        Text(dismissLabel, fontSize = 12.5.sp, modifier = Modifier.padding(horizontal = 18.dp, vertical = 9.dp))
                    }
                }
            },
        )
    }
}

private fun safeHost(url: String): String = runCatching { URI(url).host.orEmpty() }.getOrDefault("")

internal fun rewriteOriginIfNeeded(url: String, publicOrigin: String): String {
    val cleanPublic = publicOrigin.trimEnd('/')
    if (cleanPublic.isBlank()) return url
    return runCatching {
        val parsed = URI(url)
        val scheme = parsed.scheme?.lowercase().orEmpty()
        val host = parsed.host.orEmpty()
        if (scheme == "https" && host.isNotBlank() && !isInternalOrLocalHost(host)) {
            return@runCatching url
        }
        val pathAndQuery = buildString {
            append(parsed.rawPath.orEmpty())
            parsed.rawQuery?.let { append('?').append(it) }
        }
        "$cleanPublic$pathAndQuery"
    }.getOrDefault(url)
}

private fun isInternalOrLocalHost(rawHost: String): Boolean {
    val host = rawHost.trim().lowercase().trim('[', ']')
    if (host.isBlank() || host == "localhost" || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".lan")) {
        return true
    }
    if (!host.contains('.') && !host.contains(':')) return true
    if (host == "::1" || host.startsWith("fe80:") || host.startsWith("fc") || host.startsWith("fd")) return true
    val parts = host.split('.')
    if (parts.size == 4 && parts.all { it.toIntOrNull() in 0..255 }) {
        val a = parts[0].toInt()
        val b = parts[1].toInt()
        return a == 10 || a == 127 ||
            (a == 192 && b == 168) ||
            (a == 172 && b in 16..31) ||
            (a == 100 && b in 64..127) ||
            (a == 169 && b == 254)
    }
    return false
}
