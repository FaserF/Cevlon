// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerHandoffPingTest {
    @Test
    fun isPingFrame_detectsServerHeartbeatAndIgnoresOtherEvents() {
        assertTrue(ServerHandoffClient.isPingFrame("""{"type":"ping"}"""))
        assertTrue(ServerHandoffClient.isPingFrame("""{"type":"PING"}"""))
        assertFalse(ServerHandoffClient.isPingFrame("""{"type":"remote_control","action":"pause"}"""))
        assertFalse(ServerHandoffClient.isPingFrame("not-json"))
    }
}
