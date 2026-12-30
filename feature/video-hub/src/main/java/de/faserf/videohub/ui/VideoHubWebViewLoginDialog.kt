// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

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
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.pwaengine.PwaPrivacyAndAuthGuard
import de.faserf.pwaengine.PwaUserAgentProfile

private const val VIDEO_CLEAN_CHROME_UA =
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

private val VIDEO_YT_DOMAINS = listOf(
    "https://m.youtube.com",
    "https://www.youtube.com",
    "https://music.youtube.com",
    "https://youtube.com",
)
private val VIDEO_YT_AUTH_COOKIES = setOf(
    "SAPISID",
    "__Secure-3PAPISID",
    "__Secure-1PAPISID",
    "__Secure-3PSID",
    "__Secure-1PSID",
    "LOGIN_INFO",
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun VideoHubWebViewLoginDialog(
    onCaptured: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val vault = remember(ctx) { MusicCredentialVault.forContext(ctx) }
    val wipeDomains = remember { (VIDEO_YT_DOMAINS + "https://accounts.google.com").distinct() }
    var capturedOnce by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var statusText by remember(german) {
        mutableStateOf(
            if (german) "Melde dich unten an – die Sitzung wird automatisch gespeichert."
            else "Sign in below — session will be captured automatically.",
        )
    }
    var statusError by remember { mutableStateOf(false) }

    fun mergeYouTubeCookies(): String {
        val cm = CookieManager.getInstance()
        runCatching { cm.flush() }
        val map = linkedMapOf<String, String>()
        VIDEO_YT_DOMAINS.forEach { domain ->
            cm.getCookie(domain).orEmpty().split(';').forEach { pair ->
                val eq = pair.indexOf('=')
                if (eq > 0) {
                    val name = pair.substring(0, eq).trim()
                    val value = pair.substring(eq + 1).trim()
                    if (name.isNotEmpty() && value.isNotEmpty()) map[name] = value
                }
            }
        }
        return map.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }

    fun tryCapture(forceFeedback: Boolean) {
        if (capturedOnce) return
        val merged = mergeYouTubeCookies()
        val hasAuth = merged.split(';').any { pair ->
            val eq = pair.indexOf('=')
            eq > 0 && pair.substring(0, eq).trim() in VIDEO_YT_AUTH_COOKIES && pair.substring(eq + 1).trim().isNotEmpty()
        }
        if (hasAuth) {
            capturedOnce = true
            val prev = vault.readYouTube()
            vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = merged))
            PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains)
            onCaptured()
        } else if (forceFeedback) {
            statusError = true
            statusText = if (german) {
                "Noch keine YouTube-Sitzung erkannt. Schließe die Anmeldung ab."
            } else {
                "Finish signing in — no YouTube session cookie detected yet."
            }
        }
    }

    Dialog(
        onDismissRequest = { PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains); onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains); onDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = if (german) "Schließen" else "Close")
                    }
                    Text(if (german) "YouTube-Anmeldung" else "YouTube Sign-In", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    Button(onClick = { tryCapture(forceFeedback = true) }) { Text(if (german) "Speichern" else "Save") }
                }
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (statusError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(if (statusError) MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f) else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                )
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { viewCtx ->
                        WebView(viewCtx).also { webViewRef = it }.apply {
                            PwaPrivacyAndAuthGuard.hardenSettings(settings, uaProfile = PwaUserAgentProfile.MOBILE_CLEAN)
                            settings.userAgentString = VIDEO_CLEAN_CHROME_UA
                            settings.setSupportMultipleWindows(true)
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                                runCatching { WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet()) }
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
                                override fun onPermissionRequest(request: PermissionRequest?) {
                                    if (request != null) PwaPrivacyAndAuthGuard.handlePermissionRequest(request)
                                }

                                override fun onCreateWindow(view: WebView?, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message?): Boolean {
                                    val mainView = view ?: return false
                                    val transport = resultMsg?.obj as? WebView.WebViewTransport ?: return false
                                    val temp = WebView(mainView.context).apply {
                                        webViewClient = object : WebViewClient() {
                                            override fun shouldOverrideUrlLoading(popup: WebView?, request: WebResourceRequest?): Boolean {
                                                val target = request?.url?.toString().orEmpty()
                                                if (target.startsWith("https://")) mainView.loadUrl(target)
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
                                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    return scheme != "https" && scheme != "http"
                                }

                                override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                    super.doUpdateVisitedHistory(view, url, isReload)
                                    val u = url.orEmpty()
                                    if (u.contains("m.youtube.com") || u.contains("www.youtube.com") || u.contains("music.youtube.com")) {
                                        tryCapture(forceFeedback = false)
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val u = url.orEmpty()
                                    if (u.contains("m.youtube.com") || u.contains("www.youtube.com") || u.contains("music.youtube.com")) {
                                        tryCapture(forceFeedback = false)
                                    }
                                }
                            }
                            loadUrl("https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F")
                        }
                    },
                    onRelease = { PwaPrivacyAndAuthGuard.wipeSessionData(it, wipeDomains); it.stopLoading(); it.destroy(); if (webViewRef === it) webViewRef = null },
                )
            }
        }
    }
}
