// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.configbackup.ConfigPlatform
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.DecodedBackupPayload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DesktopConfigBackupTest {
    @Test
    fun roundTripsDesktopPrefsJsonAndZipAndSecrets() {
        val prefs = DesktopPreferences(
            language = "de",
            forceTvMode = true,
            haUrl = "https://ha.example.com",
            mediaHubBaseUrl = "https://hub.example.com",
            omnideskEnabled = true,
        )
        val (doc, jsonBytes) = DesktopConfigBackupAdapter.exportBytes(prefs, asZip = false, passphrase = "test-passphrase")
        assertEquals(ConfigPlatform.WINDOWS_DESKTOP, doc.meta.platform)
        val parsed = DesktopConfigBackupAdapter.parseBytes(jsonBytes)
        val (restored, _) = DesktopConfigBackupAdapter.applyDocument(DesktopPreferences(), parsed, ConfigSection.ALL, "test-passphrase")
        assertEquals("de", restored.language)
        assertTrue(restored.forceTvMode)
        assertTrue(restored.omnideskEnabled)

        val (_, zipBytes) = DesktopConfigBackupAdapter.exportBytes(prefs, asZip = true)
        val zipParsed = DesktopConfigBackupAdapter.parseBytes(zipBytes)
        assertNotNull(zipParsed.meta.contentSha256)
    }

    @Test
    fun importsLegacyRawDesktopSettingsJson() {
        val raw = DesktopPreferences(language = "de", activePreset = "faserf_default").exportJson().toByteArray(Charsets.UTF_8)
        val parsed = DesktopConfigBackupAdapter.parseBytes(raw)
        val (restored, _) = DesktopConfigBackupAdapter.applyDocument(DesktopPreferences(), parsed)
        assertEquals("de", restored.language)
        assertEquals("faserf_default", restored.activePreset)
    }

    @Test
    fun clientBackupEncryptsAllDpapiSecretsAndStripsWhenUnencrypted() {
        val prefs = DesktopPreferences(language = "de", haUrl = "https://ha.example.com")
        val secrets = mapOf(
            "ha_access_token" to "ha-dpapi-secret-token",
            "mqtt_password" to "mqtt-dpapi-pass",
        )

        val enc = DesktopConfigBackupAdapter.exportClientBackupPayload(
            preferences = prefs,
            desktopSecrets = secrets,
            passphrase = "desktop-strong-pass",
        )
        assertTrue(enc.encrypted)
        assertTrue(enc.containsSecrets)
        assertFalse(enc.payloadJson.contains("ha-dpapi-secret-token"))
        assertFalse(enc.payloadJson.contains("mqtt-dpapi-pass"))

        val locked = DesktopConfigBackupAdapter.decodePayload(enc.payloadJson.toByteArray(Charsets.UTF_8), null)
        assertTrue(locked is DecodedBackupPayload.LockedEncrypted)

        val unlocked = DesktopConfigBackupAdapter.decodePayload(enc.payloadJson.toByteArray(Charsets.UTF_8), "desktop-strong-pass")
        assertTrue(unlocked is DecodedBackupPayload.Decrypted)
        val doc = (unlocked as DecodedBackupPayload.Decrypted).document
        val (restoredPrefs, restoredSecrets) = DesktopConfigBackupAdapter.applyDocument(DesktopPreferences(), doc)
        assertEquals("de", restoredPrefs.language)
        assertNotNull(restoredSecrets)
        assertEquals("ha-dpapi-secret-token", restoredSecrets!!.getString("ha_access_token"))
        assertEquals("mqtt-dpapi-pass", restoredSecrets.getString("mqtt_password"))

        val plain = DesktopConfigBackupAdapter.exportClientBackupPayload(
            preferences = prefs,
            desktopSecrets = secrets,
            passphrase = null,
        )
        assertFalse(plain.encrypted)
        assertFalse(plain.containsSecrets)
        assertFalse(plain.payloadJson.contains("ha-dpapi-secret-token"))
        assertFalse(plain.payloadJson.contains("mqtt-dpapi-pass"))
    }

    @Test
    fun localBackupStoreSavesLoadsAndDeletes() {
        val tmp = Files.createTempDirectory("cevlon-desktop-backup-test")
        try {
            val store = DesktopClientBackupStore(tmp)
            assertNull(store.getLocalMeta())
            val meta = store.saveLocal(
                """{"format":"faserf.launcher.config.encrypted"}""",
                DesktopLocalBackupMeta(
                    savedAtMs = 1735500000000L,
                    encrypted = true,
                    containsSecrets = true,
                    deviceId = "pc-1",
                    sha256 = "abc123",
                    sizeBytes = 0,
                ),
            )
            assertTrue(meta.sizeBytes > 10)
            assertEquals("pc-1", store.getLocalMeta()?.deviceId)
            assertTrue(store.loadLocal()!!.contains("encrypted"))
            assertTrue(store.deleteLocal())
            assertNull(store.getLocalMeta())
        } finally {
            tmp.toFile().deleteRecursively()
        }
    }
}
