// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SpotifySessionData
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.pwaengine.PasskeyAuthTabLauncher
import de.faserf.pwaengine.PwaPrivacyAndAuthGuard
import de.faserf.pwaengine.PwaUserAgentProfile

/**
 * Privacy-hardened login dialog delegating 100% of WebView hardening, ad/tracker blocking,
 * cookie wiping, and Passkey Custom Tab escalation to `repo-template`'s `pwa-engine-core`.
 * - Saves captured credentials straight into Keystore-encrypted [MusicCredentialVault].
 * - Offers a 1-tap "Passkey" Chrome Custom Tab escalation for third-party Google/Spotify Passkeys.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProviderWebViewLoginDialog(
    provider: String,
    onCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val vault = remember(ctx) { MusicCredentialVault.forContext(ctx) }
    val (title, loginUrl, cookieDomain) = when (provider) {
        "spotify" -> Triple(
            "Spotify Sign-In",
            "https://accounts.spotify.com/en/login?continue=https%3A%2F%2Fopen.spotify.com%2F",
            "https://open.spotify.com",
        )
        "youtube" -> Triple(
            "YouTube Sign-In",
            "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F",
            "https://www.youtube.com",
        )
        else -> Triple(
            "YouTube Music Sign-In",
            "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F",
            "https://music.youtube.com",
        )
    }
    val wipeDomains = remember(cookieDomain) {
        listOf(cookieDomain, "https://www.youtube.com", "https://accounts.google.com", "https://accounts.spotify.com")
    }

    var capturedOnce by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    fun persistOnDevice(value: String) {
        if (provider == "spotify") {
            val prev = vault.readSpotify()
            vault.saveSpotify(
                (prev ?: SpotifySessionData()).copy(spDc = value, accessToken = "", expiresAtEpochMs = 0L),
            )
        } else {
            val prev = vault.readYouTube()
            vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = value))
        }
    }

    fun tryCapture(force: Boolean = false) {
        if (capturedOnce) return
        val cookies = PwaPrivacyAndAuthGuard.extractCookiesForDomain(cookieDomain)
        val altCookies = if (provider != "spotify" && !HubAccountsClient.hasYouTubeAuthCookies(cookies)) {
            PwaPrivacyAndAuthGuard.extractCookiesForDomain("https://www.youtube.com")
        } else {
            ""
        }
        val effective = if (altCookies.isNotBlank()) altCookies else cookies
        val matched = if (provider == "spotify") {
            HubAccountsClient.extractSpotifySpDc(effective).length >= 16
        } else {
            HubAccountsClient.hasYouTubeAuthCookies(effective)
        }
        if (matched || (force && effective.isNotBlank())) {
            capturedOnce = true
            val capturedValue = if (provider == "spotify") HubAccountsClient.extractSpotifySpDc(effective) else effective
            persistOnDevice(capturedValue)
            PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains)
            onCaptured(capturedValue)
        }
    }

    Dialog(
        onDismissRequest = {
            PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains)
            onDismiss()
        },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(
                        onClick = {
                            PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains)
                            onDismiss()
                        },
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { PasskeyAuthTabLauncher.launch(ctx, loginUrl) }) {
                        Icon(Icons.Rounded.Key, contentDescription = null, modifier = Modifier.size(16.dp))
                        Text(" Passkey")
                    }
                    Button(onClick = { tryCapture(force = true) }) {
                        Text("Save")
                    }
                }
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { viewCtx ->
                        WebView(viewCtx).also { webViewRef = it }.apply {
                            PwaPrivacyAndAuthGuard.hardenSettings(settings, uaProfile = PwaUserAgentProfile.MOBILE_CLEAN)
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    if (request != null) PwaPrivacyAndAuthGuard.handlePermissionRequest(request)
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? =
                                    if (PwaPrivacyAndAuthGuard.isBlockedUri(request?.url)) {
                                        PwaPrivacyAndAuthGuard.emptyBlockedResponse()
                                    } else {
                                        super.shouldInterceptRequest(view, request)
                                    }

                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean = PwaPrivacyAndAuthGuard.isBlockedUri(request?.url)

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val u = url.orEmpty()
                                    val onTarget = (provider == "spotify" && u.contains("open.spotify.com")) ||
                                        (provider != "spotify" && (u.contains("music.youtube.com") || u.contains("m.youtube.com") || u.contains("www.youtube.com")))
                                    if (onTarget) tryCapture(force = false)
                                }
                            }
                            loadUrl(loginUrl)
                        }
                    },
                    onRelease = {
                        PwaPrivacyAndAuthGuard.wipeSessionData(it, wipeDomains)
                        it.stopLoading()
                        it.destroy()
                        if (webViewRef === it) webViewRef = null
                    },
                )
            }
        }
    }
}
