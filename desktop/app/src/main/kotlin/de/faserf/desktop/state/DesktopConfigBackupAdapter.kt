// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.configbackup.ConfigDiffSummary
import de.faserf.configbackup.ConfigPlatform
import de.faserf.configbackup.ConfigSection
import de.faserf.configbackup.DecodedBackupPayload
import de.faserf.configbackup.FullBackupEnvelopeCodec
import de.faserf.configbackup.LauncherConfigBundle
import de.faserf.configbackup.LauncherConfigCodec
import de.faserf.configbackup.LauncherConfigDiff
import de.faserf.configbackup.LauncherConfigDocument
import de.faserf.configbackup.SecretCrypto
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.InetAddress

/**
 * Full v2 config export/import adapter for Windows Desktop (`de.faserf.configbackup`).
 * Supports selective section restore, AES-256-GCM secrets, JSON & ZIP, and legacy JSON import.
 */
object DesktopConfigBackupAdapter {
    fun deviceId(): String = runCatching {
        LauncherConfigCodec.sanitizeDeviceId(InetAddress.getLocalHost().hostName)
    }.getOrDefault("windows-desktop")

    fun exportDocument(
        preferences: DesktopPreferences,
        appVersion: String = "0.5.0",
        passphrase: String? = null,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
        vaultHostsJson: JSONObject = JSONObject(),
    ): LauncherConfigDocument {
        val prefsObj = JSONObject(preferences.exportJson())
        val desktopObj = JSONObject()
            .put("preferences", prefsObj)
            .put("vaultHosts", vaultHostsJson)
        val sections = JSONObject().put("desktop", desktopObj)
        val initial = LauncherConfigCodec.create(
            platform = ConfigPlatform.WINDOWS_DESKTOP,
            deviceId = deviceId(),
            deviceName = preferences.receiverName.ifBlank { "Windows Desktop" },
            appVersion = appVersion,
            sections = sections,
            includePlaintextSecrets = true,
            includedSections = selectedSections,
        )
        val filtered = LauncherConfigCodec.filterSections(initial, selectedSections)
        return LauncherConfigCodec.create(
            platform = ConfigPlatform.WINDOWS_DESKTOP,
            deviceId = initial.meta.deviceId,
            deviceName = initial.meta.deviceName,
            appVersion = appVersion,
            sections = filtered,
            secretsPassphrase = passphrase,
            includedSections = selectedSections,
        )
    }

    data class ClientBackupPayload(
        val payloadJson: String,
        val encrypted: Boolean,
        val containsSecrets: Boolean,
        val sha256: String,
        val deviceId: String,
        val platform: ConfigPlatform,
    )

    /**
     * Builds a client-only backup payload for Windows Desktop:
     * - With passphrase (>=6 chars): embeds all DPAPI secrets and wraps the entire doc in AES-256-GCM.
     * - Without passphrase: strips all secrets strictly (`redactedSecrets: true`).
     */
    fun exportClientBackupPayload(
        preferences: DesktopPreferences,
        desktopSecrets: Map<String, String>,
        appVersion: String = "0.5.0",
        passphrase: String? = null,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
    ): ClientBackupPayload {
        val cleanPw = passphrase?.trim().orEmpty()
        val prefsObj = JSONObject(preferences.exportJson())
        val desktopObj = JSONObject()
            .put("preferences", prefsObj)
            .put("vaultHosts", JSONObject())
        if (cleanPw.isNotEmpty()) {
            val secretsObj = JSONObject()
            desktopSecrets.forEach { (k, v) ->
                if (v.isNotBlank()) secretsObj.put(k, v)
            }
            if (secretsObj.length() > 0) {
                desktopObj.put("dpapiSecrets", secretsObj)
            }
        }
        val sections = JSONObject().put("desktop", desktopObj)
        val devId = deviceId()
        val devName = preferences.receiverName.ifBlank { "Windows Desktop" }
        val filtered = LauncherConfigCodec.filterSections(
            LauncherConfigCodec.create(
                platform = ConfigPlatform.WINDOWS_DESKTOP,
                deviceId = devId,
                deviceName = devName,
                appVersion = appVersion,
                sections = sections,
                includePlaintextSecrets = true,
                includedSections = selectedSections,
            ),
            selectedSections,
        )
        if (cleanPw.isNotEmpty()) {
            val doc = LauncherConfigCodec.create(
                platform = ConfigPlatform.WINDOWS_DESKTOP,
                deviceId = devId,
                deviceName = devName,
                appVersion = appVersion,
                sections = filtered,
                includePlaintextSecrets = true,
                includedSections = selectedSections,
            )
            val env = FullBackupEnvelopeCodec.encryptDocument(doc, cleanPw)
            return ClientBackupPayload(
                payloadJson = env.toJson().toString(2),
                encrypted = true,
                containsSecrets = env.containsSecrets,
                sha256 = doc.meta.contentSha256,
                deviceId = doc.meta.deviceId,
                platform = doc.meta.platform,
            )
        }
        val scrubbed = LauncherConfigCodec.create(
            platform = ConfigPlatform.WINDOWS_DESKTOP,
            deviceId = devId,
            deviceName = devName,
            appVersion = appVersion,
            sections = filtered,
            includePlaintextSecrets = false,
            includedSections = selectedSections,
        )
        return ClientBackupPayload(
            payloadJson = LauncherConfigCodec.encode(scrubbed, pretty = true),
            encrypted = false,
            containsSecrets = false,
            sha256 = scrubbed.meta.contentSha256,
            deviceId = scrubbed.meta.deviceId,
            platform = scrubbed.meta.platform,
        )
    }

    fun decodePayload(bytes: ByteArray, passphrase: String? = null): DecodedBackupPayload {
        val text = String(bytes, Charsets.UTF_8)
        if (FullBackupEnvelopeCodec.isEncryptedEnvelope(text)) {
            return FullBackupEnvelopeCodec.decodeAny(text, passphrase)
        }
        return DecodedBackupPayload.Plaintext(parseBytes(bytes))
    }

    fun exportBytes(
        preferences: DesktopPreferences,
        asZip: Boolean,
        appVersion: String = "0.5.0",
        passphrase: String? = null,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
    ): Pair<LauncherConfigDocument, ByteArray> {
        val doc = exportDocument(preferences, appVersion, passphrase, selectedSections)
        val out = ByteArrayOutputStream()
        if (asZip) LauncherConfigBundle.writeZip(out, doc, emptyMap())
        else LauncherConfigBundle.writeJson(out, doc, pretty = true)
        return doc to out.toByteArray()
    }

    fun parseBytes(bytes: ByteArray): LauncherConfigDocument {
        val text = String(bytes, Charsets.UTF_8)
        return runCatching { LauncherConfigBundle.read(bytes).document }.getOrElse {
            // Backward compatibility for legacy raw desktop-settings.json exports
            val legacyPrefs = DesktopPreferences.importJson(text)
            exportDocument(legacyPrefs)
        }
    }

    fun previewDiff(incoming: LauncherConfigDocument, current: DesktopPreferences): ConfigDiffSummary =
        LauncherConfigDiff.summarize(incoming, exportDocument(current))

    fun applyDocument(
        current: DesktopPreferences,
        doc: LauncherConfigDocument,
        selectedSections: Set<ConfigSection> = ConfigSection.ALL,
        passphrase: String? = null,
    ): Pair<DesktopPreferences, JSONObject?> {
        val filtered = LauncherConfigCodec.filterSections(doc, selectedSections)
        val prefsObj = filtered.optJSONObject("desktop")?.optJSONObject("preferences")
        val nextPrefs = if (prefsObj != null) DesktopPreferences.importJson(prefsObj.toString()) else current
        val decrypted = if (doc.secretsEnc != null && !passphrase.isNullOrBlank()) {
            runCatching { SecretCrypto.decryptSecrets(doc.secretsEnc!!, passphrase) }.getOrNull()
        } else {
            null
        }
        val dpapiSecrets = filtered.optJSONObject("desktop")?.optJSONObject("dpapiSecrets")
        val mergedSecrets = when {
            decrypted != null && dpapiSecrets != null -> {
                JSONObject(decrypted.toString()).also { out ->
                    val keys = dpapiSecrets.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        out.put(k, dpapiSecrets.opt(k))
                    }
                }
            }
            dpapiSecrets != null -> dpapiSecrets
            else -> decrypted
        }
        return nextPrefs to mergedSecrets
    }
}
