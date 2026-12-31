// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import de.faserf.cast.handoff.HandoffContentKind
import de.faserf.cast.handoff.UniversalHandoffPayload
import de.faserf.cast.relay.PhoneStreamRelayServer
import de.faserf.common.FaserfRuntimeConfig
import java.io.BufferedOutputStream
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.URI
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneStreamRelayBridgeTest {
    @Test
    fun relaysAuthenticatedStreamWithBearerTokenAndStripsCredentialsFromUrl() {
        val body = "hello-cevlon-audio".toByteArray(Charsets.UTF_8)
        val seenAuthHeader = AtomicReference<String?>(null)
        val seenEmbyHeader = AtomicReference<String?>(null)
        val seenPath = AtomicReference<String?>(null)
        val upstream = ServerSocket().apply {
            reuseAddress = true
            bind(InetSocketAddress(InetAddress.getLoopbackAddress(), 0))
        }
        val pool = Executors.newSingleThreadExecutor()
        pool.execute {
            runCatching {
                upstream.accept().use { sock ->
                    val reader = sock.getInputStream().bufferedReader(Charsets.ISO_8859_1)
                    val reqLine = reader.readLine().orEmpty()
                    seenPath.set(reqLine.split(' ').getOrNull(1))
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                        if (line.startsWith("Authorization:", ignoreCase = true)) {
                            seenAuthHeader.set(line.substringAfter(':').trim())
                        }
                        if (line.startsWith("X-Emby-Token:", ignoreCase = true)) {
                            seenEmbyHeader.set(line.substringAfter(':').trim())
                        }
                    }
                    val out = BufferedOutputStream(sock.getOutputStream())
                    val hdr = "HTTP/1.1 200 OK\r\nContent-Type: audio/mpeg\r\nContent-Length: ${body.size}\r\nConnection: close\r\n\r\n"
                    out.write(hdr.toByteArray(Charsets.ISO_8859_1))
                    out.write(body)
                    out.flush()
                }
            }
        }
        val bridge = PhoneStreamRelayBridge(
            server = PhoneStreamRelayServer(allowAllLanSubnets = false),
            bindAddressProvider = { InetAddress.getLoopbackAddress() },
            advertisedHostProvider = { "127.0.0.1" },
        )
        try {
            val payload = UniversalHandoffPayload(
                kind = HandoffContentKind.MUSIC_AUDIO,
                title = "Secret Track",
                streamUrl = "http://127.0.0.1:${upstream.localPort}/audio.mp3?api_key=jf_secret_123&quality=high",
                contentType = "audio/mpeg",
            )
            val relayed = bridge.relayPayloadIfNeeded(
                payload = payload,
                cfg = FaserfRuntimeConfig(mediaHubUrl = "http://127.0.0.1:${upstream.localPort}", mediaHubToken = "hub_tok_999"),
            )
            assertNotNull(relayed)
            val handle = relayed!!.handle
            assertFalse(handle.relayUrl.contains("jf_secret_123"))
            assertFalse(handle.relayUrl.contains("hub_tok_999"))
            assertFalse(handle.relayUrl.contains(handle.bearerToken))
            assertTrue(handle.relayUrl.startsWith("http://127.0.0.1:"))
            assertEquals(handle.relayUrl, relayed.sanitizedPayload.streamUrl)

            // Missing Bearer token -> 401
            val unauth = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection)
            assertEquals(401, unauth.responseCode)
            unauth.disconnect()

            // Valid Bearer token -> 200 with upstream headers kept private on Phone side
            val authed = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer ${handle.bearerToken}")
            }
            assertEquals(200, authed.responseCode)
            assertEquals("hello-cevlon-audio", authed.inputStream.readBytes().toString(Charsets.UTF_8))
            authed.disconnect()
            assertEquals("/audio.mp3?quality=high", seenPath.get())
            assertEquals("Bearer hub_tok_999", seenAuthHeader.get())
            assertEquals("jf_secret_123", seenEmbyHeader.get())

            // Revoke stream -> 404
            bridge.revokeStream(handle.streamId)
            val revoked = (URI(handle.relayUrl).toURL().openConnection() as HttpURLConnection).apply {
                setRequestProperty("Authorization", "Bearer ${handle.bearerToken}")
            }
            assertEquals(404, revoked.responseCode)
            revoked.disconnect()

            // Unauthenticated stream with no provider match -> not relayed
            val plain = UniversalHandoffPayload(
                kind = HandoffContentKind.MUSIC_AUDIO,
                title = "Public",
                streamUrl = "https://cdn.example.org/public.mp3",
            )
            assertNull(bridge.relayPayloadIfNeeded(plain, FaserfRuntimeConfig()))
        } finally {
            bridge.stop()
            assertFalse(bridge.isRunning)
            runCatching { upstream.close() }
            pool.shutdownNow()
        }
    }
}
