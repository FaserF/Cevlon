// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import android.annotation.SuppressLint
import android.os.Message
import android.webkit.CookieManager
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.R

private const val CLEAN_CHROME_MOBILE_UA =
    "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/133.0.0.0 Mobile Safari/537.36"

private val YOUTUBE_AUTH_COOKIE_NAMES = setOf(
    "SAPISID",
    "__Secure-3PAPISID",
    "__Secure-1PAPISID",
    "__Secure-3PSID",
    "__Secure-1PSID",
    "LOGIN_INFO",
)

/**
 * Isolated opt-in login dialog for YouTube Shorts, Instagram Reels & TikTok.
 * - Uses clean Chrome Mobile UA + strips `X-Requested-With` to avoid Google `disallowed_useragent`.
 * - Supports OAuth popups via `onCreateWindow`.
 * - Flushes & validates cookies before saving and clears temporary WebView cookie state afterwards.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProviderLoginWebViewSheet(
    provider: ShortProvider,
    onCookiesCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val loginUrl = when (provider) {
        ShortProvider.INSTAGRAM -> "https://www.instagram.com/accounts/login/"
        ShortProvider.TIKTOK -> "https://www.tiktok.com/login"
        ShortProvider.YOUTUBE -> "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fm.youtube.com%2F"
    }
    val cookieDomains = when (provider) {
        ShortProvider.INSTAGRAM -> listOf("https://www.instagram.com", "https://instagram.com")
        ShortProvider.TIKTOK -> listOf("https://www.tiktok.com", "https://tiktok.com")
        ShortProvider.YOUTUBE -> listOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com")
    }
    var statusText by remember {
        mutableStateOf(
            if (german) "Melde dich unten an und tippe auf Speichern." else "Sign in below, then tap Save.",
        )
    }
    var statusError by remember { mutableStateOf(false) }

    fun mergeDomainCookies(): String {
        val cm = CookieManager.getInstance()
        runCatching { cm.flush() }
        val map = linkedMapOf<String, String>()
        cookieDomains.forEach { domain ->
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

    fun hasValidSession(cookies: String): Boolean {
        if (cookies.isBlank()) return false
        if (provider == ShortProvider.YOUTUBE) {
            return cookies.split(';').any { pair ->
                val name = pair.substringBefore('=').trim()
                val value = pair.substringAfter('=', "").trim()
                name in YOUTUBE_AUTH_COOKIE_NAMES && value.isNotEmpty()
            }
        }
        return true
    }

    fun wipeCookies() {
        val cm = CookieManager.getInstance()
        (cookieDomains + "https://accounts.google.com").distinct().forEach { domain ->
            cm.getCookie(domain).orEmpty().split(';').forEach { pair ->
                val name = pair.substringBefore('=').trim()
                if (name.isNotEmpty()) {
                    cm.setCookie(domain, "$name=; Max-Age=0; Path=/; Secure")
                    cm.setCookie(domain, "$name=; Max-Age=0; Path=/")
                }
            }
        }
        cm.flush()
    }

    Dialog(
        onDismissRequest = { wipeCookies(); onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = { wipeCookies(); onDismiss() }) {
                        Icon(Icons.Rounded.Close, contentDescription = if (german) "Schließen" else "Close")
                    }
                    Text(
                        text = if (german) "${provider.displayName}-Anmeldung" else "${provider.displayName} Login",
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Button(
                        onClick = {
                            val cookies = mergeDomainCookies()
                            if (!hasValidSession(cookies)) {
                                statusError = true
                                statusText = if (german) {
                                    "Keine gültige Sitzung erkannt. Schließe die Anmeldung zuerst ab."
                                } else {
                                    "No valid session detected yet. Finish signing in first."
                                }
                                return@Button
                            }
                            onCookiesCaptured(cookies)
                            wipeCookies()
                            onDismiss()
                        },
                    ) {
                        Text(stringResource(R.string.shorts_save))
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
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
                            settings.userAgentString = CLEAN_CHROME_MOBILE_UA
                            settings.setSupportMultipleWindows(true)
                            settings.javaScriptCanOpenWindowsAutomatically = true
                            if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
                                runCatching {
                                    WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
                                }
                            }
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webChromeClient = object : WebChromeClient() {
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
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase().orEmpty()
                                    return scheme != "https" && scheme != "http"
                                }
                            }
                            loadUrl(loginUrl)
                        }
                    },
                    onRelease = { wipeCookies(); it.stopLoading(); it.destroy() },
                )
            }
        }
    }
}
