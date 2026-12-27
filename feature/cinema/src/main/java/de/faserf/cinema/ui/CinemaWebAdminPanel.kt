// SPDX-License-Identifier: MIT
package de.faserf.cinema.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import de.faserf.integration.EmbeddedPwaChrome
import de.faserf.integration.PwaLaunchSpec

/**
 * Auto-authenticated embedded PWA escape hatch for Jellyfin Web/Admin Dashboard
 * and Seerr Web/Admin settings — keeps full official PWA parity without bloating native UI.
 */
@Composable
fun JellyfinWebAdminPanel(
    serverUrl: String,
    accessToken: String = "",
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val cleanBase = serverUrl.trim().trimEnd('/')
    val tok = accessToken.trim()
    val headers = if (tok.isNotEmpty()) mapOf(
        "X-Emby-Token" to tok,
        "Authorization" to "MediaBrowser Client=\"Cevlon\", Device=\"Cevlon\", DeviceId=\"cevlon-admin\", Version=\"1.0\", Token=\"$tok\"",
    ) else emptyMap()
    EmbeddedPwaChrome(
        spec = PwaLaunchSpec(
            url = "$cleanBase/web/index.html",
            title = "Jellyfin Web / Admin",
            authHeaders = headers,
        ),
        modifier = modifier,
        onClose = onClose,
    )
}

@Composable
fun SeerrWebAdminPanel(
    serverUrl: String,
    apiKey: String = "",
    modifier: Modifier = Modifier,
    onClose: (() -> Unit)? = null,
) {
    val cleanBase = serverUrl.trim().trimEnd('/')
    val headers = if (apiKey.isNotBlank()) mapOf("X-Api-Key" to apiKey.trim()) else emptyMap()
    EmbeddedPwaChrome(
        spec = PwaLaunchSpec(
            url = cleanBase,
            title = "Seerr Web / Admin",
            authHeaders = headers,
        ),
        modifier = modifier,
        onClose = onClose,
    )
}
