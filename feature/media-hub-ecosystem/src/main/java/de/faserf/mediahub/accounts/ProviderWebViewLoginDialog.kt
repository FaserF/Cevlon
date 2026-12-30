// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import android.annotation.SuppressLint
import android.os.Message
import android.webkit.CookieManager
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SpotifySessionData
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.pwaengine.PwaPrivacyAndAuthGuard
import de.faserf.pwaengine.PwaUserAgentProfile

private const val CLEAN_CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

/**
 * WebView-only login dialog for Spotify, YouTube, and YouTube Music.
 * - Uses a clean Chrome UA + strips `X-Requested-With` to avoid `disallowed_useragent`.
 * - Supports OAuth popups (Google/2FA/consent) inside the same WebView via `onCreateWindow`.
 * - Flushes & checks cookies across all provider domains before persisting into [MusicCredentialVault].
 * - Never persists empty/invalid sessions or closes silently without a real auth cookie.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProviderWebViewLoginDialog(
    provider: String,
    onCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val vault = remember(ctx) { MusicCredentialVault.forContext(ctx) }
    val isSpotify = provider == "spotify"
    val (title, loginUrl, cookieDomains) = when (provider) {
        "spotify" -> Triple(
            if (german) "Spotify-Anmeldung" else "Spotify Sign-In",
            "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F",
            HubAccountsClient.SPOTIFY_COOKIE_DOMAINS,
        )
        "youtube" -> Triple(
            if (german) "YouTube-Anmeldung" else "YouTube Sign-In",
            "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F",
            HubAccountsClient.YOUTUBE_COOKIE_DOMAINS,
        )
        else -> Triple(
            if (german) "YouTube Music-Anmeldung" else "YouTube Music Sign-In",
            "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F",
            HubAccountsClient.YOUTUBE_COOKIE_DOMAINS,
        )
    }
    val wipeDomains = remember(cookieDomains) {
        (cookieDomains + listOf("https://accounts.google.com", "https://accounts.spotify.com")).distinct()
    }

    var capturedOnce by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var statusText by remember(provider, german) {
        mutableStateOf(
            if (german) {
                "Melde dich unten an – die Sitzung wird automatisch gespeichert."
            } else {
                "Sign in below — session will be captured automatically."
            },
        )
    }
    var statusError by remember { mutableStateOf(false) }

    fun persistOnDevice(value: String) {
        if (isSpotify) {
            val prev = vault.readSpotify()
            vault.saveSpotify(
                (prev ?: SpotifySessionData()).copy(spDc = value, accessToken = "", expiresAtEpochMs = 0L),
            )
        } else {
            val prev = vault.readYouTube()
            vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = value))
        }
    }

    fun tryCapture(forceFeedback: Boolean = false) {
        if (capturedOnce) return
        runCatching { CookieManager.getInstance().flush() }
        val domainCookies = cookieDomains.map { PwaPrivacyAndAuthGuard.extractCookiesForDomain(it) }
        val valid = HubAccountsClient.extractValidCredential(provider, domainCookies)
        if (valid != null) {
            capturedOnce = true
            statusError = false
            persistOnDevice(valid)
            PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains)
            onCaptured(valid)
        } else if (forceFeedback) {
            statusError = true
            statusText = if (isSpotify) {
                if (german) {
                    "Noch keine Spotify-Sitzung (sp_dc) erkannt. Schließe die Anmeldung ab."
                } else {
                    "Finish signing in — no Spotify session cookie detected yet."
                }
            } else {
                if (german) {
                    "Noch keine YouTube-Sitzung erkannt. Schließe die Anmeldung ab."
                } else {
                    "Finish signing in — no YouTube session cookie detected yet."
                }
            }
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
                        Icon(
                            Icons.Rounded.Close,
                            contentDescription = if (german) "Schließen" else "Close",
                        )
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Button(onClick = { tryCapture(forceFeedback = true) }) {
                        Text(if (german) "Speichern" else "Save")
                    }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (statusError) {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f)
                            } else {
                                MaterialTheme.colorScheme.surfaceContainerHigh
                            },
                        )
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { viewCtx ->
                        WebView(viewCtx).also { webViewRef = it }.apply {
                            PwaPrivacyAndAuthGuard.hardenSettings(
                                settings,
                                uaProfile = PwaUserAgentProfile.MOBILE_CLEAN,
                            )
                            // Ensure Google/Spotify never see "; wv" or "Version/x.y", and allow OAuth popups.
                            settings.userAgentString = CLEAN_CHROME_MOBILE_UA
                            settings.setSupportMultipleWindows(true)
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                                runCatching {
                                    WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                                }
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    if (request != null) PwaPrivacyAndAuthGuard.handlePermissionRequest(request)
                                }

                                override fun onCreateWindow(
                                    view: WebView?,
                                    isDialog: Boolean,
                                    isUserGesture: Boolean,
                                    resultMsg: Message?,
                                ): Boolean {
                                    val mainView = view ?: return false
                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                    val temp = WebView(mainView.context).apply {
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(
                                                popup: WebView?,
                                                request: WebResourceRequest?,
                                            ): Boolean {
                                                val target = request?.url?.toString().orEmpty()
                                                if (target.startsWith("https://")) {
                                                    mainView.loadUrl(target)
                                                }
                                                popup?.destroy()
                                                return true
                                            }
                                        }
                                    }
                                    transport.webView = temp
                                    resultMsg.sendToTarget()
                                    return true
                                }
                            }
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    return scheme != "https" && scheme != "http"
                                }

                                override fun doUpdateVisitedHistory(
                                    view: WebView?,
                                    url: String?,
                                    isReload: Boolean,
                                ) {
                                    super.doUpdateVisitedHistory(view, url, isReload)
                                    val u = url.orEmpty()
                                    val onTarget = (isSpotify && u.contains("open.spotify.com")) ||
                                        (!isSpotify && (
                                            u.contains("music.youtube.com") ||
                                                u.contains("m.youtube.com") ||
                                                u.contains("www.youtube.com")
                                            ))
                                    if (onTarget) tryCapture(forceFeedback = false)
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val u = url.orEmpty()
                                    val onTarget = (isSpotify && u.contains("open.spotify.com")) ||
                                        (!isSpotify && (
                                            u.contains("music.youtube.com") ||
                                                u.contains("m.youtube.com") ||
                                                u.contains("www.youtube.com")
                                            ))
                                    if (onTarget) tryCapture(forceFeedback = false)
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
