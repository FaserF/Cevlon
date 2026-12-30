// SPDX-License-Identifier: MIT
package de.faserf.integrations

import android.webkit.WebSettings
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * Enables AndroidX WebKit WebAuthn (passkeys) and sanitizes embedded WebView headers/User-Agent
 * for OIDC and Home Assistant login flows inside Virtual Android and HA PWA WebViews.
 */
internal object WebViewPasskeySupport {
    private val VERSION_TOKEN = Regex("Version/\\d+\\.\\d+\\s*")
    private val MULTI_SPACE = Regex("\\s{2,}")

    /** Removes WebView markers (`; wv`, `Version/x.y`) while keeping the rest of the UA intact. */
    fun sanitizeUserAgent(rawUa: String?): String {
        val raw = rawUa?.trim().orEmpty()
        if (raw.isEmpty()) return ""
        return raw
            .replace("; wv", "")
            .replace(VERSION_TOKEN, "")
            .replace(MULTI_SPACE, " ")
            .trim()
    }

    /** Configures passkey (`WEB_AUTHENTICATION_SUPPORT_FOR_APP`), header, and UA settings. */
    fun configurePasskeyAndOidc(settings: WebSettings) {
        val cleanUa = sanitizeUserAgent(settings.userAgentString)
        if (cleanUa.isNotEmpty()) {
            settings.userAgentString = cleanUa
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            runCatching {
                WebSettingsCompat.setRequestedWithHeaderOriginAllowList(settings, emptySet())
            }
        }
        if (WebViewFeature.isFeatureSupported(WebViewFeature.WEB_AUTHENTICATION)) {
            runCatching {
                WebSettingsCompat.setWebAuthenticationSupport(
                    settings,
                    WebSettingsCompat.WEB_AUTHENTICATION_SUPPORT_FOR_APP,
                )
            }
        }
    }
}
