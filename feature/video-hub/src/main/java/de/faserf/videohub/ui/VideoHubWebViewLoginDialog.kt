// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.pwaengine.PwaAuthBrowserHelper
import de.faserf.pwaengine.PwaAuthWebViewDialog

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

    PwaAuthWebViewDialog(
        title = if (german) "YouTube-Anmeldung" else "YouTube Sign-In",
        loginUrl = PwaAuthBrowserHelper.YOUTUBE_MOBILE_SIGN_IN_URL,
        profileName = "auth_youtube",
        wipeDomains = wipeDomains,
        saveLabel = if (german) "Speichern" else "Save",
        loadingLabel = if (german) "Lade Anmeldeseite…" else "Loading sign-in page…",
        readyHint = if (german) {
            "Melde dich unten an – die Sitzung wird automatisch gespeichert."
        } else {
            "Sign in below — session will be captured automatically."
        },
        noSessionError = if (german) {
            "Noch keine YouTube-Sitzung erkannt. Schließe die Anmeldung ab."
        } else {
            "Finish signing in — no YouTube session cookie detected yet."
        },
        german = german,
        isTargetUrl = { url ->
            url.contains("m.youtube.com") || url.contains("www.youtube.com") || url.contains("music.youtube.com")
        },
        onAttemptCapture = { cm, _, _ ->
            if (capturedOnce) return@PwaAuthWebViewDialog false
            runCatching { cm.flush() }
            val map = linkedMapOf<String, String>()
            VIDEO_YT_DOMAINS.forEach { domain ->
                runCatching { cm.getCookie(domain).orEmpty() }.getOrDefault("").split(';').forEach { pair ->
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        val name = pair.substring(0, eq).trim()
                        val value = pair.substring(eq + 1).trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) map[name] = value
                    }
                }
            }
            val merged = map.entries.joinToString("; ") { "${it.key}=${it.value}" }
            val hasAuth = map.keys.any { it in VIDEO_YT_AUTH_COOKIES }
            if (!hasAuth) return@PwaAuthWebViewDialog false
            capturedOnce = true
            val prev = vault.readYouTube()
            vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = merged))
            onCaptured()
            true
        },
        onDismiss = onDismiss,
    )
}
