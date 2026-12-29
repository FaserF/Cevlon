// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.omnidesk

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.util.concurrent.CopyOnWriteArrayList

class OmniDeskClientTest {
    @Test
    fun `dispatches keyboard ambilight logitech and pc commands`() = runTest {
        val seenPaths = CopyOnWriteArrayList<String>()
        val seenProfiles = CopyOnWriteArrayList<Int>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        server.createContext("/") { ex ->
            seenPaths.add(ex.requestURI.path)
            if (ex.requestURI.path == "/api/profile") {
                seenProfiles.add(JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8)).getInt("profile"))
            }
            val body = when (ex.requestURI.path) {
                "/api/status" -> JSONObject()
                    .put("lighting_owner", "screen_ambilight")
                    .put("active_profile", 1)
                    .put("polling_hz", 8000)
                    .put("pc", JSONObject().put("cpu_usage_pct", 18.5).put("ram_usage_pct", 42.0).put("disk_free_gb", 240.0))
                "/api/devices" -> JSONObject().put(
                    "keyboards",
                    org.json.JSONArray().put(
                        JSONObject()
                            .put("id", "tk75")
                            .put("model_name", "GamaKay TK75 HE V2")
                            .put("online", true)
                            .put("has_screen", true)
                            .put("has_hall_effect", true),
                    ),
                )
                "/api/serial_ports" -> JSONObject().put(
                    "ports",
                    org.json.JSONArray().put(JSONObject().put("port_name", "COM3").put("port_type", "USB")),
                )
                "/api/ambilight/status" -> JSONObject().put("power", true).put("mode", "ambilight").put("desk_glow", true)
                "/api/logitech/status" -> JSONObject().put("ok", true).put(
                    "mouse",
                    JSONObject().put("name", "MX Master 3").put("online", true).put("battery_pct", 82).put("current_dpi", 1600),
                )
                else -> JSONObject().put("ok", true)
            }.toString().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.set("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }
        server.start()
        try {
            val client = OmniDeskClient(baseUrlProvider = { "http://127.0.0.1:$port" })
            val status = client.fetchFullStatus()
            assertTrue(status.daemonOnline)
            assertEquals(OmniDeskLightingMode.SCREEN_AMBILIGHT, status.lightingMode)
            assertEquals(1, status.keyboards.size)
            assertEquals(82, status.logitech.batteryPct)
            assertEquals(18.5f, status.pc.cpuUsagePct)
            assertEquals(listOf("COM3"), client.listSerialPorts())

            assertTrue(client.setLightingSource(OmniDeskLightingMode.AUDIO_RHYTHM))
            assertTrue(client.setMainLight("always_on", "#112233", 75))
            assertTrue(client.setMonitorAmbilightPower(true))
            assertTrue(client.setMonitorAmbilightColor("#00FF88", 60))
            assertTrue(client.setMonitorAmbilightStandby("solid", "#FFFFFF", 25))
            assertTrue(client.notifyMonitorStrip("#FF5500", 2, true))
            assertTrue(client.pushScreenCard("Test", "Hello"))
            assertTrue(client.setHallEffectConfig(HallEffectConfig(1.2f, true), applyAll = true))
            assertTrue(client.bindKeyAction(1, false, 14, "ha_trigger", 3))
            assertTrue(client.setProfile(0))
            assertTrue(client.setProfile(3))
            assertEquals(listOf(1, 4), seenProfiles)
            assertTrue(client.setLogitechDpi(2000))
            assertTrue(client.setPcCaseLight(true, "#38BDF8"))
            assertTrue(seenPaths.containsAll(listOf("/api/lighting/source", "/api/lighting/main", "/api/ambilight/power", "/api/ambilight/color", "/api/ambilight/standby", "/api/ambilight/notify", "/api/screen/card", "/api/he/config", "/api/keymap/bind", "/api/profile", "/api/logitech/dpi", "/api/pc/case_light")))
        } finally {
            server.stop(0)
        }
    }
}
