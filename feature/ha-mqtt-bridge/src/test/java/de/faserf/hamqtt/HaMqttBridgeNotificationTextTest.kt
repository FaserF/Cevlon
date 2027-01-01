// SPDX-License-Identifier: MIT
package de.faserf.hamqtt

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HaMqttBridgeNotificationTextTest {
    @Test
    fun connectedIncludesBrokerAndEntityCountInEnAndDe() {
        val (enTitle, enBody) = HaMqttBridgeNotificationHelper.formatTitleAndBody(
            state = BridgeConnectionState.CONNECTED,
            brokerHost = "mqtt.example.org",
            entityCount = 42,
            companionConnected = true,
            isDe = false,
        )
        assertEquals("Connected · mqtt.example.org", enTitle)
        assertEquals("42 entities · Companion OK", enBody)

        val (deTitle, deBody) = HaMqttBridgeNotificationHelper.formatTitleAndBody(
            state = BridgeConnectionState.CONNECTED,
            brokerHost = "mqtt.example.org",
            entityCount = 0,
            companionConnected = false,
            isDe = true,
        )
        assertEquals("Verbunden · mqtt.example.org", deTitle)
        assertEquals("MQTT aktiv · MQTT Bridge", deBody)
    }

    @Test
    fun cellularSleepReconnectingAndOfflineUseExpectedLabels() {
        val (sleepTitle, sleepBody) = HaMqttBridgeNotificationHelper.formatTitleAndBody(
            state = BridgeConnectionState.CELLULAR_SLEEP,
            brokerHost = "ha.example.org",
            entityCount = 0,
            companionConnected = false,
            isDe = false,
        )
        assertEquals("Standby (Cellular Sleep)", sleepTitle)
        assertTrue(sleepBody.contains("ha.example.org"))

        val (recTitle, recBody) = HaMqttBridgeNotificationHelper.formatTitleAndBody(
            state = BridgeConnectionState.RECONNECTING,
            brokerHost = "broker.example.org",
            entityCount = 0,
            companionConnected = false,
            isDe = true,
        )
        assertEquals("Verbindung wird aufgebaut…", recTitle)
        assertTrue(recBody.contains("broker.example.org"))

        val (offTitle, offBody) = HaMqttBridgeNotificationHelper.formatTitleAndBody(
            state = BridgeConnectionState.OFFLINE,
            brokerHost = "",
            entityCount = 0,
            companionConnected = false,
            isDe = false,
        )
        assertEquals("Bridge offline", offTitle)
        assertTrue(offBody.contains("Home Assistant"))
    }

    @Test
    fun dedupKeyIsStableForIdenticalStateAndChangesOnDiff() {
        val k1 = HaMqttBridgeNotificationHelper.buildNotificationDedupKey(BridgeConnectionState.CONNECTED, "mqtt.example.org", 0, true, false)
        val k2 = HaMqttBridgeNotificationHelper.buildNotificationDedupKey(BridgeConnectionState.CONNECTED, " mqtt.example.org ", 0, true, false)
        val k3 = HaMqttBridgeNotificationHelper.buildNotificationDedupKey(BridgeConnectionState.RECONNECTING, "mqtt.example.org", 0, true, false)
        val k4 = HaMqttBridgeNotificationHelper.buildNotificationDedupKey(BridgeConnectionState.CONNECTED, "mqtt.example.org", 0, false, false)
        assertEquals(k1, k2)
        assertNotEquals(k1, k3)
        assertNotEquals(k1, k4)
    }
}
