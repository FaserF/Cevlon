// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.service

import de.faserf.mediacore.network.MusicStreamHttpPolicy

/** Thin delegate to centralized [MusicStreamHttpPolicy] in `de.faserf:media-core`. */
object MusicStreamAuthPolicy {
    fun resolveHeadersForRequest(
        requestUrl: String,
        explicitHeaders: Map<String, String> = emptyMap(),
        hasExplicitAuthorization: Boolean = false,
        mediaHubUrl: String,
        mediaHubToken: String,
        jellyfinUrl: String = "",
        jellyfinToken: String = "",
        extraJellyfinOrigins: Map<String, String> = emptyMap(),
    ): Map<String, String> = MusicStreamHttpPolicy.resolveHeadersForRequest(
        requestUrl = requestUrl,
        explicitHeaders = explicitHeaders,
        hasExplicitAuthorization = hasExplicitAuthorization,
        mediaHubUrl = mediaHubUrl,
        mediaHubToken = mediaHubToken,
        jellyfinUrl = jellyfinUrl,
        jellyfinToken = jellyfinToken,
        extraJellyfinOrigins = extraJellyfinOrigins,
    )

    fun cdnHeaderScope(rawUrl: String): String? = MusicStreamHttpPolicy.cdnHeaderScope(rawUrl)

    fun stripAuthHeaders(headers: Map<String, String>): Map<String, String> =
        MusicStreamHttpPolicy.stripAuthHeaders(headers)

    internal fun extractOrigin(rawUrl: String): String? = MusicStreamHttpPolicy.extractOrigin(rawUrl)
}
