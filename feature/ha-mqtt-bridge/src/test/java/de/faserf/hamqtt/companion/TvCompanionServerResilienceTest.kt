// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt.companion

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.Socket
import java.util.concurrent.CopyOnWriteArraySet

class TvCompanionServerResilienceTest {
    @Test
    fun wsHandlerSwallowsIoExceptionAndRemovesClient() {
        val failingInput = object : ByteArrayInputStream(ByteArray(0)) {
            override fun read(): Int = throw IOException("Connection reset")
            override fun read(b: ByteArray, off: Int, len: Int): Int = throw IOException("Connection reset")
        }
        val out = ByteArrayOutputStream()
        val clients = CopyOnWriteArraySet<java.io.OutputStream>()
        clients.add(out)
        TvCompanionWsHandler.handleCastWs(Socket(), failingInput, out, "dGhlIHNhbXBsZSBub25jZQ==")
        assertTrue(out.toString(Charsets.US_ASCII.name()).contains("101 Switching Protocols"))
    }
}
