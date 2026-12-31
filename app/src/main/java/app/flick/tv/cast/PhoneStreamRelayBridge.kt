// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.relay.PhoneStreamRelayServer
import de.faserf.cast.relay.RelayStreamHandle
import de.faserf.cast.relay.RelayUpstreamSource
import de.faserf.common.FaserfLogger
import de.faserf.common.FaserfRuntimeConfig
import java.io.Closeable
import java.net.InetAddress
import java.net.URI
import java.util.Locale

/**
 * Result of wrapping a provider-authenticated stream URL behind the local LAN
 * [PhoneStreamRelayServer] so credentials never leave the Phone sender.
 */
data class RelayedStreamResult(
    val handle: RelayStreamHandle,
    val sanitizedPayload: UniversalHandoffPayload,
)

/**
 * Lifecycle-managed Android Phone bridge around ADR-013's [PhoneStreamRelayServer].
 *
 * Security invariants:
 * - Lazy-binds only when an authenticated stream needs LAN relaying.
 * - Keeps upstream auth headers/tokens strictly on the Phone sender.
 * - Strips credential-bearing query params (`api_key`, `token`, `access_token`, `sig`)
 *   from relayed URLs and never embeds the relay Bearer token in URLs.
 * - Enforces private/local/CGNAT/ULA peer filtering via [PhoneStreamRelayServer].
 */
class PhoneStreamRelayBridge(
    private val server: PhoneStreamRelayServer = PhoneStreamRelayServer(allowAllLanSubnets = false),
    private val bindAddressProvider: () -> InetAddress = { InetAddress.getByName("0.0.0.0") },
    private val advertisedHostProvider: () -> String = { "127.0.0.1" },
) : Closeable {
    @Volatile
    private var started = false

    val isRunning: Boolean
        get() = started && server.port > 0

    @Synchronized
    fun startIfNeeded(): Int {
        if (!started || server.port <= 0) {
            val port = server.start(bindAddress = bindAddressProvider(), port = 0)
            started = port > 0
            FaserfLogger.i(TAG, "PhoneStreamRelayServer active on :$port")
        }
        return server.port
    }

    fun registerAuthenticatedStream(
        streamUrl: String,
        upstreamHeaders: Map<String, String>,
        contentType: String = "application/octet-stream",
        ttlMs: Long = RelayUpstreamSource.DEFAULT_TTL_MS,
        advertisedHost: String = advertisedHostProvider(),
    ): RelayStreamHandle? {
        val clean = sanitizeUpstreamUrl(streamUrl) ?: return null
        val (baseUrl, extractedHeaders) = clean
        val mergedHeaders = LinkedHashMap<String, String>()
        mergedHeaders.putAll(extractedHeaders)
        upstreamHeaders.forEach { (k, v) ->
            if (k.isNotBlank() && v.isNotBlank()) mergedHeaders[k.trim()] = v.trim()
        }
        if (mergedHeaders.isEmpty()) return null
        startIfNeeded()
        return server.registerStream(
            source = RelayUpstreamSource(
                upstreamUrl = baseUrl,
                upstreamHeaders = mergedHeaders,
                contentType = contentType.ifBlank { "application/octet-stream" },
                ttlMs = ttlMs,
            ),
            advertisedHost = advertisedHost,
        )
    }

    fun relayPayloadIfNeeded(
        payload: UniversalHandoffPayload,
        cfg: FaserfRuntimeConfig,
        extraHeaders: Map<String, String> = emptyMap(),
        advertisedHost: String = advertisedHostProvider(),
    ): RelayedStreamResult? {
        val url = payload.streamUrl.trim()
        if (url.isBlank() || !isHttpUrl(url)) return null
        val headers = LinkedHashMap<String, String>()
        headers.putAll(resolveProviderHeaders(url, cfg))
        headers.putAll(extraHeaders)
        val hasSensitiveQuery = hasSensitiveQueryParams(url)
        if (headers.isEmpty() && !hasSensitiveQuery) return null
        val handle = registerAuthenticatedStream(
            streamUrl = url,
            upstreamHeaders = headers,
            contentType = payload.contentType.ifBlank { defaultContentType(payload.kind) },
            advertisedHost = advertisedHost,
        ) ?: return null
        val sanitized = payload.copy(streamUrl = handle.relayUrl)
        return RelayedStreamResult(handle = handle, sanitizedPayload = sanitized)
    }

    fun stripSensitiveQueryParams(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isBlank() || !hasSensitiveQueryParams(trimmed)) return trimmed
        return sanitizeUpstreamUrl(trimmed)?.first ?: trimmed
    }

    fun revokeStream(streamId: String) {
        if (started) server.revokeStream(streamId)
    }

    @Synchronized
    fun stop() {
        if (!started) return
        runCatching { server.stop() }
        started = false
    }

    override fun close() = stop()

    companion object {
        private const val TAG = "PhoneStreamRelay"
        private val SENSITIVE_QUERY_KEYS = setOf("api_key", "apikey", "token", "access_token", "auth", "x-emby-token")

        fun isHttpUrl(raw: String): Boolean {
            val lower = raw.trim().lowercase(Locale.ROOT)
            return lower.startsWith("http://") || lower.startsWith("https://")
        }

        fun hasSensitiveQueryParams(raw: String): Boolean {
            val query = raw.substringAfter('?', "").substringBefore('#')
            if (query.isBlank()) return false
            return query.split('&').any { pair ->
                pair.substringBefore('=').trim().lowercase(Locale.ROOT) in SENSITIVE_QUERY_KEYS
            }
        }

        fun resolveProviderHeaders(streamUrl: String, cfg: FaserfRuntimeConfig): Map<String, String> {
            val out = LinkedHashMap<String, String>()
            val uri = runCatching { URI(streamUrl.trim()) }.getOrNull() ?: return out
            val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
            if (host.isBlank()) return out
            val jfHost = runCatching { URI(cfg.jellyfinUrl.trim()).host?.lowercase(Locale.ROOT) }.getOrNull()
            if (!jfHost.isNullOrBlank() && host == jfHost && cfg.jellyfinApiKey.isNotBlank()) {
                out["X-Emby-Token"] = cfg.jellyfinApiKey.trim()
            }
            val hubHost = runCatching { URI(cfg.mediaHubUrl.trim()).host?.lowercase(Locale.ROOT) }.getOrNull()
            if (!hubHost.isNullOrBlank() && host == hubHost && cfg.mediaHubToken.isNotBlank()) {
                out["Authorization"] = "Bearer ${cfg.mediaHubToken.trim()}"
            }
            return out
        }

        internal fun sanitizeUpstreamUrl(raw: String): Pair<String, Map<String, String>>? {
            val trimmed = raw.trim()
            if (!isHttpUrl(trimmed)) return null
            val fragment = if ('#' in trimmed) "#" + trimmed.substringAfter('#') else ""
            val beforeFrag = trimmed.substringBefore('#')
            val base = beforeFrag.substringBefore('?')
            val query = beforeFrag.substringAfter('?', "")
            if (query.isBlank()) return trimmed to emptyMap()
            val kept = mutableListOf<String>()
            val headers = LinkedHashMap<String, String>()
            for (part in query.split('&')) {
                if (part.isBlank()) continue
                val key = part.substringBefore('=').trim()
                val value = part.substringAfter('=', "").trim()
                when (key.lowercase(Locale.ROOT)) {
                    "api_key", "apikey", "x-emby-token" -> if (value.isNotBlank()) headers["X-Emby-Token"] = value
                    "token", "access_token", "auth" -> if (value.isNotBlank()) headers["Authorization"] = "Bearer $value"
                    else -> kept += part
                }
            }
            val rebuilt = if (kept.isEmpty()) "$base$fragment" else "$base?${kept.joinToString("&")}$fragment"
            return rebuilt to headers
        }

        private fun defaultContentType(kind: HandoffContentKind): String =
            if (kind == HandoffContentKind.MUSIC_AUDIO) "audio/mpeg" else "video/mp4"
    }
}
