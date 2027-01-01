// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InternalMediaCommandBridgeTest {
    @Test
    fun `active player takes priority over default handler and falls back on false`() {
        val calls = mutableListOf<String>()
        val owner = Any()
        InternalMediaCommandBridge.register { action, pos, delta, speed ->
            calls.add("default:$action:$pos:$delta:$speed")
            true
        }
        InternalMediaCommandBridge.registerActivePlayer(owner) { action, _, delta, _ ->
            if (action == "seek_delta") {
                calls.add("active:$action:$delta")
                true
            } else {
                false
            }
        }
        try {
            assertTrue(InternalMediaCommandBridge.dispatch("seek_delta", deltaMs = 15_000L))
            assertTrue(InternalMediaCommandBridge.dispatch("play_pause"))
            InternalMediaCommandBridge.unregisterActivePlayer(owner)
            assertTrue(InternalMediaCommandBridge.dispatch("seek_delta", deltaMs = -5_000L))
            assertEquals(
                listOf(
                    "active:seek_delta:15000",
                    "default:play_pause:0:0:1.0",
                    "default:seek_delta:0:-5000:1.0",
                ),
                calls,
            )
            InternalMediaCommandBridge.unregister()
            assertFalse(InternalMediaCommandBridge.dispatch("play"))
        } finally {
            InternalMediaCommandBridge.unregisterActivePlayer(owner)
            InternalMediaCommandBridge.unregister()
        }
    }
}
