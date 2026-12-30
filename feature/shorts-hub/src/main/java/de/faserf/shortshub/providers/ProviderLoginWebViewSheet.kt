// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import android.annotation.SuppressLint
import android.os.Message
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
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
import androidx.compose.material.icons.rounded.Key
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.pwaengine.PasskeyAuthTabLauncher
import de.faserf.pwaengine.PwaPrivacyAndAuthGuard
import de.faserf.pwaengine.PwaSessionBridge
import de.faserf.pwaengine.PwaUserAgentProfile
import de.faserf.shorts.ShortProvider
import de.faserf.shortshub.R

private val YOUTUBE_AUTH_COOKIE_NAMES = setOf(
    "SAPISID",
    "__Secure-3PAPISID",
    "__Secure-1PAPISID",
    "__Secure-3PSID",
    "__Secure-1PSID",
    "LOGIN_INFO",
)

/** Maps [EmergencyMediaService] Shorts/Reels/TikTok services to [EncryptedProviderSessionVault]. */
class ShortsVaultPwaSessionBridge(
    private val sessionVault: EncryptedProviderSessionVault,
    private val youtubeCookieLoader: () -> String = { "" },
    private val youtubeCookieSaver: (String) -> Unit = {},
) : PwaSessionBridge {
    override fun loadCookies(service: EmergencyMediaService): String = when (service) {
        EmergencyMediaService.INSTAGRAM_REELS -> sessionVault.getCookieHeader(ShortProvider.INSTAGRAM)
        EmergencyMediaService.TIKTOK_FEED -> sessionVault.getCookieHeader(ShortProvider.TIKTOK)
        EmergencyMediaService.YOUTUBE_SHORTS,
        EmergencyMediaService.YOUTUBE_MOBILE,
        EmergencyMediaService.YOUTUBE_TV,
        EmergencyMediaService.YOUTUBE_MUSIC,
        -> youtubeCookieLoader()
        EmergencyMediaService.SPOTIFY -> ""
    }

    override fun onCookiesUpdated(service: EmergencyMediaService, cookies: String) {
        val clean = cookies.trim()
        if (clean.isEmpty()) return
        when (service) {
            EmergencyMediaService.INSTAGRAM_REELS -> sessionVault.saveCookies(ShortProvider.INSTAGRAM, clean)
            EmergencyMediaService.TIKTOK_FEED -> sessionVault.saveCookies(ShortProvider.TIKTOK, clean)
            EmergencyMediaService.YOUTUBE_SHORTS,
            EmergencyMediaService.YOUTUBE_MOBILE,
            EmergencyMediaService.YOUTUBE_TV,
            EmergencyMediaService.YOUTUBE_MUSIC,
            -> youtubeCookieSaver(clean)
            EmergencyMediaService.SPOTIFY -> Unit
        }
    }
}

/**
 * Privacy-hardened opt-in login dialog shared with `repo-template/pwa-engine-core`.
 * - Delegates WebSettings hardening, `X-Requested-With` stripping, tracker blocking, and
 *   origin-scoped cookie wipe to [PwaPrivacyAndAuthGuard].
 * - Provides 1-tap Chrome Custom Tab escalation via [PasskeyAuthTabLauncher] for native Passkeys.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProviderLoginWebViewSheet(
    provider: ShortProvider,
    onCookiesCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val loginUrl = when (provider) {
        ShortProvider.INSTAGRAM -> EmergencyMediaService.INSTAGRAM_REELS.loginUrl
        ShortProvider.TIKTOK -> EmergencyMediaService.TIKTOK_FEED.loginUrl
        ShortProvider.YOUTUBE -> EmergencyMediaService.YOUTUBE_SHORTS.loginUrl
    }
    val cookieDomains = when (provider) {
        ShortProvider.INSTAGRAM -> listOf("https://www.instagram.com", "https://instagram.com")
        ShortProvider.TIKTOK -> listOf("https://www.tiktok.com", "https://tiktok.com")
        ShortProvider.YOUTUBE -> listOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com")
    }
    val wipeDomains = remember(cookieDomains) { (cookieDomains + "https://accounts.google.com").distinct() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var statusText by remember {
        mutableStateOf(
            if (german) "Melde dich an (oder nutze Passkey) und tippe auf Speichern." else "Sign in (or tap Passkey), then tap Save.",
        )
    }
    var statusError by remember { mutableStateOf(false) }

    fun mergeDomainCookies(): String {
        runCatching { CookieManager.getInstance().flush() }
        val map = linkedMapOf<String, String>()
        cookieDomains.forEach { domain ->
            PwaPrivacyAndAuthGuard.extractCookiesForDomain(domain).split(';').forEach { pair ->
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

    fun cleanupAndClose() {
        PwaPrivacyAndAuthGuard.wipeSessionData(webViewRef, wipeDomains)
        onDismiss()
    }

    Dialog(
        onDismissRequest = ::cleanupAndClose,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(onClick = ::cleanupAndClose) {
                        Icon(Icons.Rounded.Close, contentDescription = if (german) "Schließen" else "Close")
                    }
                    Text(
                        text = if (german) "${provider.displayName}-Anmeldung" else "${provider.displayName} Login",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(onClick = { PasskeyAuthTabLauncher.launch(context, loginUrl) }) {
                        Icon(
                            Icons.Rounded.Key,
                            contentDescription = if (german) "Passkey im Browser" else "Passkey browser login",
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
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
                            cleanupAndClose()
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
                        WebView(ctx).also { webViewRef = it }.apply {
                            PwaPrivacyAndAuthGuard.hardenSettings(
                                settings = settings,
                                uaProfile = PwaUserAgentProfile.MOBILE_CLEAN,
                                enableMediaPlayback = false,
                            )
                            settings.setSupportMultipleWindows(true)
                            settings.javaScriptCanOpenWindowsAutomatically = true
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
                                override fun shouldInterceptRequest(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): WebResourceResponse? =
                                    if (PwaPrivacyAndAuthGuard.isBlockedUri(request?.url)) {
                                        PwaPrivacyAndAuthGuard.emptyBlockedResponse()
                                    } else {
                                        null
                                    }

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
                    onRelease = {
                        PwaPrivacyAndAuthGuard.wipeSessionData(it, wipeDomains)
                        it.stopLoading()
                        it.destroy()
                        webViewRef = null
                    },
                )
            }
        }
    }
}
