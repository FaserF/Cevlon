// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.cast

import de.faserf.cast.relay.PhoneStreamRelayServer
import de.faserf.cast.relay.RelayStreamHandle
import de.faserf.cast.relay.RelayUpstreamSource
import de.faserf.common.FaserfLogger
import java.io.Closeable
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface

/**
 * Cast target metadata dispatched from Phone to TV over the paired Cast channel.
 * Contains ONLY the ephemeral LAN relay URL + single-session bearer token — never provider cookies.
 */
data class RelayCastTarget(
    val streamId: String,
    val relayUrl: String,
    val bearerToken: String,
    val expiresAtEpochMs: Long,
)

/**
 * Android coordinator wrapping `cast-core`'s [PhoneStreamRelayServer] so Phone can relay
 * authenticated Spotify/YouTube/Jellyfin streams directly to a paired TV over LAN without
 * sharing account credentials or cookies with the TV or any server.
 */
class PhoneToTvStreamRelay(
    private val server: PhoneStreamRelayServer = PhoneStreamRelayServer(),
) : Closeable {
    @Volatile private var advertisedHost: String = "127.0.0.1"

    fun ensureStarted(): Int {
        val bindAddr = resolvePreferredLanAddress() ?: InetAddress.getLoopbackAddress()
        advertisedHost = bindAddr.hostAddress ?: "127.0.0.1"
        return server.start(bindAddress = InetAddress.getByName("0.0.0.0"), port = 0)
    }

    fun registerAuthenticatedStream(
        upstreamUrl: String,
        upstreamHeaders: Map<String, String>,
        contentType: String = "application/octet-stream",
        ttlMs: Long = RelayUpstreamSource.DEFAULT_TTL_MS,
    ): RelayCastTarget? {
        if (upstreamUrl.isBlank()) return null
        return runCatching {
            ensureStarted()
            val handle: RelayStreamHandle = server.registerStream(
                source = RelayUpstreamSource(
                    upstreamUrl = upstreamUrl,
                    upstreamHeaders = upstreamHeaders,
                    contentType = contentType,
                    ttlMs = ttlMs,
                ),
                advertisedHost = advertisedHost,
            )
            RelayCastTarget(
                streamId = handle.streamId,
                relayUrl = handle.relayUrl,
                bearerToken = handle.bearerToken,
                expiresAtEpochMs = handle.expiresAtEpochMs,
            )
        }.onFailure { err ->
            FaserfLogger.w(TAG, "Failed starting Phone-to-TV stream relay: ${err.message}", err)
        }.getOrNull()
    }

    fun revoke(streamId: String) = server.revokeStream(streamId)
    fun stopAll() = server.stop()
    override fun close() = stopAll()

    companion object {
        private const val TAG = "PhoneToTvStreamRelay"

        fun resolvePreferredLanAddress(): InetAddress? = runCatching {
            val interfaces = NetworkInterface.getNetworkInterfaces()?.toList().orEmpty()
            val candidates = interfaces
                .filter { it.isUp && !it.isLoopback && !it.isVirtual }
                .flatMap { iface -> iface.inetAddresses.toList().map { iface.name to it } }
                .filter { (_, addr) -> addr is Inet4Address && PhoneStreamRelayServer.isPrivateOrLocalAddress(addr) }
            candidates.firstOrNull { (name, _) -> name.startsWith("wlan") || name.startsWith("eth") }?.second
                ?: candidates.firstOrNull()?.second
        }.getOrNull()
    }
}
