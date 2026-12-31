// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.shortshub.providers

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.pwaengine.PwaAuthBrowserHelper
import de.faserf.pwaengine.PwaAuthWebViewDialog
import de.faserf.pwaengine.PwaSessionBridge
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
 */
@Composable
fun ProviderLoginWebViewSheet(
    provider: ShortProvider,
    onCookiesCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val german = LocalConfiguration.current.locales.get(0)?.language == "de"
    val loginUrl = when (provider) {
        ShortProvider.INSTAGRAM -> EmergencyMediaService.INSTAGRAM_REELS.loginUrl
        ShortProvider.TIKTOK -> EmergencyMediaService.TIKTOK_FEED.loginUrl
        ShortProvider.YOUTUBE -> PwaAuthBrowserHelper.YOUTUBE_SHORTS_SIGN_IN_URL
    }
    val cookieDomains = when (provider) {
        ShortProvider.INSTAGRAM -> listOf("https://www.instagram.com", "https://instagram.com")
        ShortProvider.TIKTOK -> listOf("https://www.tiktok.com", "https://tiktok.com")
        ShortProvider.YOUTUBE -> listOf("https://m.youtube.com", "https://www.youtube.com", "https://youtube.com")
    }
    val wipeDomains = remember(cookieDomains) { (cookieDomains + "https://accounts.google.com").distinct() }

    PwaAuthWebViewDialog(
        title = if (german) "${provider.displayName}-Anmeldung" else "${provider.displayName} Login",
        loginUrl = loginUrl,
        profileName = "auth_shorts_${provider.name.lowercase()}",
        wipeDomains = wipeDomains,
        saveLabel = stringResource(R.string.shorts_save),
        loadingLabel = if (german) "Lade Anmeldeseite…" else "Loading sign-in page…",
        readyHint = if (german) {
            "Melde dich an (oder nutze Passkey) und tippe auf Speichern."
        } else {
            "Sign in (or tap Passkey), then tap Save."
        },
        noSessionError = if (german) {
            "Keine gültige Sitzung erkannt. Schließe die Anmeldung zuerst ab."
        } else {
            "No valid session detected yet. Finish signing in first."
        },
        german = german,
        blockTrackers = true,
        onAttemptCapture = { cm, _, _ ->
            runCatching { cm.flush() }
            val map = linkedMapOf<String, String>()
            cookieDomains.forEach { domain ->
                runCatching { cm.getCookie(domain).orEmpty() }.getOrDefault("").split(';').forEach { pair ->
                    val eq = pair.indexOf('=')
                    if (eq > 0) {
                        val name = pair.substring(0, eq).trim()
                        val value = pair.substring(eq + 1).trim()
                        if (name.isNotEmpty() && value.isNotEmpty()) map[name] = value
                    }
                }
            }
            val cookies = map.entries.joinToString("; ") { "${it.key}=${it.value}" }
            val valid = cookies.isNotBlank() && (
                provider != ShortProvider.YOUTUBE || map.keys.any { it in YOUTUBE_AUTH_COOKIE_NAMES }
                )
            if (!valid) return@PwaAuthWebViewDialog false
            onCookiesCaptured(cookies)
            onDismiss()
            true
        },
        onDismiss = onDismiss,
    )
}
