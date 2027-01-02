// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import okhttp3.Request
import okhttp3.WebSocket
import okio.ByteString
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerHandoffPingTest {
    private class RecordingWebSocket : WebSocket {
        val sent = mutableListOf<String>()
        override fun request(): Request = Request.Builder().url("ws://localhost/api/ws/playback").build()
        override fun queueSize(): Long = 0L
        override fun send(text: String): Boolean {
            sent.add(text)
            return true
        }
        override fun send(bytes: ByteString): Boolean = false
        override fun close(code: Int, reason: String?): Boolean = true
        override fun cancel() = Unit
    }

    @Test
    fun isPingFrame_detectsServerHeartbeatAndIgnoresOtherEvents() {
        assertTrue(ServerHandoffClient.isPingFrame("""{"type":"ping"}"""))
        assertTrue(ServerHandoffClient.isPingFrame("""{"type":"PING"}"""))
        assertFalse(ServerHandoffClient.isPingFrame("""{"type":"remote_control","action":"pause"}"""))
        assertFalse(ServerHandoffClient.isPingFrame("not-json"))
    }

    @Test
    fun handleHeartbeatPing_repliesWithPongAndIgnoresNonPingFrames() {
        val ws = RecordingWebSocket()

        assertTrue(ServerHandoffClient.handleHeartbeatPing(ws, """{"type":"ping"}"""))
        assertEquals(listOf("""{"type":"pong"}"""), ws.sent)

        assertFalse(ServerHandoffClient.handleHeartbeatPing(ws, """{"type":"remote_control","action":"pause"}"""))
        assertEquals(1, ws.sent.size)
    }
}
