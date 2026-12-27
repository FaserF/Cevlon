// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.linux

import java.nio.file.Files
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class TvOsBootstrapConfigTest {
    @Test
    fun parsesExtendedBootstrapFields() {
        val dir = Files.createTempDirectory("cevlon-bootstrap-test")
        try {
            val file = dir.resolve("bootstrap.json")
            file.writeText(
                """
                {
                  "hub_url": "https://hub.example.invalid",
                  "media_hub_url": "https://media.example.invalid",
                  "ha_url": "https://ha.example.invalid",
                  "mqtt_host": "mqtt.example.invalid",
                  "mqtt_port": 1884,
                  "mqtt_topic_prefix": "cevlon",
                  "jellyfin_url": "http://jf.example.invalid:8096",
                  "jellyfin_api_key": "test-jf-key",
                  "jellyfin_user_id": "uid-1",
                  "jellyfin_server_name": "Main Jellyfin",
                  "seerr_url": "https://seerr.example.invalid",
                  "seerr_api_key": "test-seerr-key",
                  "tv_companion_host": "192.0.2.10",
                  "tv_companion_port": 8765,
                  "omnidesk_enabled": true,
                  "preset": "faserf_default",
                  "receiver_name": "Test Windows",
                  "language": "de",
                  "skip_oobe": true
                }
                """.trimIndent(),
                Charsets.UTF_8,
            )
            val cfg = TvOsBootstrapConfig.load(explicitPath = file)
            assertNotNull(cfg)
            assertTrue(cfg.isProvisioned)
            assertEquals("https://media.example.invalid", cfg.mediaHubUrl)
            assertEquals("cevlon", cfg.mqttTopicPrefix)
            assertEquals("http://jf.example.invalid:8096", cfg.jellyfinUrl)
            assertEquals("test-jf-key", cfg.jellyfinApiKey)
            assertEquals("uid-1", cfg.jellyfinUserId)
            assertEquals("Main Jellyfin", cfg.jellyfinServerName)
            assertEquals("https://seerr.example.invalid", cfg.seerrUrl)
            assertEquals("test-seerr-key", cfg.seerrApiKey)
            assertEquals("192.0.2.10", cfg.tvCompanionHost)
            assertEquals(true, cfg.omnideskEnabled)
            assertEquals("de", cfg.language)
            assertTrue(cfg.skipOobe)
        } finally {
            dir.toFile().deleteRecursively()
        }
    }

    @Test
    fun resolvesWindowsProgramDataDefaultPath() {
        val path = TvOsBootstrapConfig.windowsDefaultPath { key ->
            if (key == "ProgramData") """C:\ProgramData""" else null
        }
        assertTrue(path.toString().replace('\\', '/').endsWith("ProgramData/FaserF/Cevlon/bootstrap.json"))
    }
}
