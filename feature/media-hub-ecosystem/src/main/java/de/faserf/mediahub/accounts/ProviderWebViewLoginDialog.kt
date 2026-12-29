// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * Zero-config Spotube-style in-app WebView login dialog for Spotify, YouTube Music, and YouTube.
 * - Strips `; wv)` from the User-Agent so Google Sign-In works smoothly.
 * - Automatically detects `sp_dc` (Spotify) or `SAPISID` / `LOGIN_INFO` (YouTube / YouTube Music).
 * - Clears temporary WebView cookies immediately after capturing the session.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun ProviderWebViewLoginDialog(
    provider: String,
    onCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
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

    var capturedOnce by remember { mutableStateOf(false) }

    fun clearDomainCookies(domain: String) {
        val cm = CookieManager.getInstance()
        val raw = cm.getCookie(domain).orEmpty()
        raw.split(';').forEach { pair ->
            val name = pair.substringBefore('=').trim()
            if (name.isNotEmpty()) cm.setCookie(domain, "$name=; Max-Age=0; Path=/")
        }
        cm.flush()
    }

    fun tryCapture(force: Boolean = false) {
        if (capturedOnce) return
        val cm = CookieManager.getInstance()
        val cookies = cm.getCookie(cookieDomain).orEmpty()
        val altCookies = if (provider != "spotify" && !HubAccountsClient.hasYouTubeAuthCookies(cookies)) {
            cm.getCookie("https://www.youtube.com").orEmpty()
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
            clearDomainCookies(cookieDomain)
            if (provider != "spotify") clearDomainCookies("https://www.youtube.com")
            onCaptured(if (provider == "spotify") HubAccountsClient.extractSpotifySpDc(effective) else effective)
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    IconButton(onClick = onDismiss) {
                        Icon(Icons.Rounded.Close, contentDescription = "Close")
                    }
                    Text(title, style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { tryCapture(force = true) }) {
                        Text("Save")
                    }
                }
                AndroidView(
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            val baseUa = settings.userAgentString.orEmpty()
                            settings.userAgentString = baseUa
                                .replace("; wv", "")
                                .replace(Regex("Version/\\d+\\.\\d+\\s*"), "")
                            CookieManager.getInstance().setAcceptCookie(true)
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean = false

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
                    onRelease = { it.stopLoading(); it.destroy() },
                )
            }
        }
    }
}
