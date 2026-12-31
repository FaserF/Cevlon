// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SpotifySessionData
import de.faserf.mediacore.auth.YouTubeSessionData
import de.faserf.pwaengine.PwaAuthBrowserHelper
import de.faserf.pwaengine.PwaAuthWebViewDialog
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicBoolean

private const val TAG = "ProviderWebViewLogin"

/**
 * WebView login dialog for Spotify, YouTube, and YouTube Music backed by [PwaAuthWebViewDialog]
 * (isolated `ProfileStore`, dynamic Chrome UA + GREASE `UserAgentMetadata`, `SpotifyLoginTransport`,
 * blank-page paint probing, DNS retry, `intent://` fallback, and Passkey Custom Tab fallback).
 */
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
            PwaAuthBrowserHelper.SPOTIFY_LOGIN_URL,
            HubAccountsClient.SPOTIFY_COOKIE_DOMAINS,
        )
        "youtube" -> Triple(
            if (german) "YouTube-Anmeldung" else "YouTube Sign-In",
            PwaAuthBrowserHelper.YOUTUBE_MOBILE_SIGN_IN_URL,
            HubAccountsClient.YOUTUBE_COOKIE_DOMAINS,
        )
        else -> Triple(
            if (german) "YouTube Music-Anmeldung" else "YouTube Music Sign-In",
            PwaAuthBrowserHelper.YOUTUBE_MUSIC_SIGN_IN_URL,
            HubAccountsClient.YOUTUBE_COOKIE_DOMAINS,
        )
    }
    val wipeDomains = remember(cookieDomains) {
        (cookieDomains + listOf("https://accounts.google.com", "https://accounts.spotify.com")).distinct()
    }
    var capturedOnce by remember { mutableStateOf(false) }

    PwaAuthWebViewDialog(
        title = title,
        loginUrl = loginUrl,
        profileName = "auth_${provider.lowercase()}",
        wipeDomains = wipeDomains,
        saveLabel = if (german) "Speichern" else "Save",
        loadingLabel = if (german) "Lade Anmeldeseite…" else "Loading sign-in page…",
        readyHint = if (german) {
            "Melde dich unten an – die Sitzung wird automatisch gespeichert."
        } else {
            "Sign in below — session will be captured automatically."
        },
        noSessionError = if (isSpotify) {
            if (german) "Noch keine Spotify-Sitzung (sp_dc) erkannt. Schließe die Anmeldung ab."
            else "Finish signing in — no Spotify session cookie detected yet."
        } else {
            if (german) "Noch keine YouTube-Sitzung erkannt. Schließe die Anmeldung ab."
            else "Finish signing in — no YouTube session cookie detected yet."
        },
        german = german,
        enableSpotifyTransport = isSpotify,
        isTargetUrl = { url ->
            (isSpotify && url.contains("open.spotify.com")) ||
                (!isSpotify && (
                    url.contains("music.youtube.com") ||
                        url.contains("m.youtube.com") ||
                        url.contains("www.youtube.com")
                    ))
        },
        onAttemptCapture = { _, _, _ -> false },
        onAttemptCaptureAsync = { cm, wv, _, finish ->
            if (capturedOnce) {
                finish(false)
                return@PwaAuthWebViewDialog
            }
            runCatching { cm.flush() }
            val domainCookies = cookieDomains.map { runCatching { cm.getCookie(it).orEmpty() }.getOrDefault("") }
            val valid = HubAccountsClient.extractValidCredential(provider, domainCookies)
            if (valid == null) {
                finish(false)
                return@PwaAuthWebViewDialog
            }
            capturedOnce = true
            if (isSpotify) {
                val prev = vault.readSpotify()
                vault.saveSpotify((prev ?: SpotifySessionData()).copy(spDc = valid, accessToken = "", expiresAtEpochMs = 0L))
                onCaptured(valid)
                finish(true)
                return@PwaAuthWebViewDialog
            }
            val finalized = AtomicBoolean(false)
            fun completeYouTube(pageIdToken: String) {
                if (!finalized.compareAndSet(false, true)) return
                val prev = vault.readYouTube()
                val nextPageId = pageIdToken.ifBlank { prev?.pageIdToken.orEmpty() }
                vault.saveYouTube((prev ?: YouTubeSessionData()).copy(cookieHeader = valid, pageIdToken = nextPageId))
                onCaptured(valid)
                finish(true)
            }
            if (wv == null) {
                completeYouTube("")
                return@PwaAuthWebViewDialog
            }
            Handler(Looper.getMainLooper()).postDelayed({ completeYouTube("") }, 500L)
            runCatching {
                wv.evaluateJavascript(PwaAuthBrowserHelper.YOUTUBE_PAGE_STATE_JS) { state ->
                    val identity = PwaAuthBrowserHelper.parseYouTubeIdentity(valid, state)
                    val pageId = identity?.let { runCatching { JSONObject(it).optString("pageId") }.getOrDefault("") }.orEmpty()
                    if (identity != null) Log.d(TAG, "Captured ytcfg identity (${identity.length} chars)")
                    completeYouTube(pageId)
                }
            }.onFailure { completeYouTube("") }
        },
        onDismiss = onDismiss,
    )
}
