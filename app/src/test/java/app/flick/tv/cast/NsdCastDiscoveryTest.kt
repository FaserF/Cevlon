// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NsdCastDiscoveryTest {
    @Test fun resolveQueueSerializesAndDrainsInOrder() {
        val dispatched = mutableListOf<String>()
        val queue = NsdResolveQueue<String> { item ->
            dispatched.add(item)
            true
        }
        assertTrue(queue.enqueue("LivingRoom", "LivingRoom"))
        assertTrue(queue.enqueue("Bedroom", "Bedroom"))
        assertTrue(queue.enqueue("Kitchen", "Kitchen"))
        // Only the first resolve is allowed in flight at a time (prevents NSD error 3).
        assertEquals(listOf("LivingRoom"), dispatched)

        queue.complete("LivingRoom")
        assertEquals(listOf("LivingRoom", "Bedroom"), dispatched)

        queue.complete("Bedroom")
        assertEquals(listOf("LivingRoom", "Bedroom", "Kitchen"), dispatched)

        queue.complete("Kitchen")
        assertEquals(listOf("LivingRoom", "Bedroom", "Kitchen"), dispatched)
    }

    @Test fun resolveQueueSkipsDuplicatesAndSelfRegisteredNames() {
        val dispatched = mutableListOf<String>()
        val queue = NsdResolveQueue<String> { item ->
            dispatched.add(item)
            true
        }
        queue.registerSelf("My-TV-Receiver")
        assertTrue(queue.isSelf("my-tv-receiver"))
        assertFalse(queue.enqueue("MY-TV-RECEIVER", "self"))
        assertTrue(queue.enqueue("Peer-A", "Peer-A"))
        assertFalse(queue.enqueue("peer-a", "Peer-A-dup"))
        assertEquals(listOf("Peer-A"), dispatched)

        queue.unregisterSelf("my-tv-receiver")
        assertFalse(queue.isSelf("My-TV-Receiver"))
    }

    @Test fun resolveQueueContinuesWhenDispatchFailsSynchronously() {
        val dispatched = mutableListOf<String>()
        val queue = NsdResolveQueue<String> { item ->
            dispatched.add(item)
            item != "BadService"
        }
        assertTrue(queue.enqueue("BadService", "BadService"))
        assertTrue(queue.enqueue("GoodService", "GoodService"))
        assertEquals(listOf("BadService", "GoodService"), dispatched)
    }

    @Test fun nsdCastDiscoveryAllocatesFreshListenersAndAutoStops() {
        val src = java.io.File("src/main/java/app/flick/tv/cast/NsdCastDiscovery.kt")
            .takeIf { it.exists() }
            ?: java.io.File("app/src/main/java/app/flick/tv/cast/NsdCastDiscovery.kt")
        val text = src.readText(Charsets.UTF_8)
        assertTrue(text.contains("fun newDiscoveryListener()"))
        assertTrue(text.contains("fun newRegistrationListener()"))
        assertTrue(text.contains("activeDiscoveryListener"))
        assertTrue(text.contains("activeRegistrationListener"))
        assertTrue(text.contains("AUTO_STOP_TIMEOUT_MS = 120_000L"))
        assertTrue(text.contains("fun refreshNow()"))
        assertTrue(text.contains("deviceType"))
        assertTrue(text.contains("room"))
        assertTrue(text.contains("MulticastLock"))
        assertTrue(text.contains("faserf_cast_nsd"))
        assertTrue(text.contains("NsdResolveCompat.resolve("))
        assertTrue(
            NsdCastDiscovery.DEFAULT_CAPABILITIES.containsAll(
                setOf(
                    "video",
                    "live_tv",
                    "music_queue",
                    "virtual_apps",
                    "web_url",
                    "clipboard",
                    "screen_mirror",
                    "together",
                    "continuity_camera",
                ),
            ),
        )
    }

    @Test fun parseManualHandoffHostHandlesPortsSchemesAndIpv6() {
        assertEquals(ParsedManualHost("192.0.2.10", 8090), parseManualHandoffHost("192.0.2.10", 8090))
        assertEquals(ParsedManualHost("192.0.2.10", 9001), parseManualHandoffHost("http://192.0.2.10:9001/ws", 8090))
        assertEquals(ParsedManualHost("tv.local", 8765), parseManualHandoffHost("ws://tv.local:8765/cast", 8090))
        assertEquals(ParsedManualHost("fe80::1", 8090), parseManualHandoffHost("[fe80::1]", 8090))
        assertEquals(ParsedManualHost("2001:db8::5", 9123), parseManualHandoffHost("[2001:db8::5]:9123", 8090))
        assertEquals(null, parseManualHandoffHost("   ", 8090))
        assertEquals(null, parseManualHandoffHost("bad host name", 8090))
    }

    @Test fun pickPreferredHostAddressPrefersNonLinkLocalIpv4() {
        val addrs = listOf(
            java.net.InetAddress.getByName("127.0.0.1"),
            java.net.InetAddress.getByName("fe80::1"),
            java.net.InetAddress.getByName("169.254.1.2"),
            java.net.InetAddress.getByName("192.0.2.42"),
        )
        assertEquals("192.0.2.42", NsdResolveCompat.pickPreferredHostAddress(addrs))
    }
}
