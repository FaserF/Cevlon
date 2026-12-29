// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopCache
import org.json.JSONObject
import java.nio.file.Files
import java.nio.file.Path

data class DesktopLocalBackupMeta(
    val savedAtMs: Long,
    val encrypted: Boolean,
    val containsSecrets: Boolean,
    val deviceId: String,
    val sha256: String,
    val sizeBytes: Int,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("savedAtMs", savedAtMs)
        .put("encrypted", encrypted)
        .put("containsSecrets", containsSecrets)
        .put("deviceId", deviceId)
        .put("sha256", sha256)
        .put("sizeBytes", sizeBytes)

    companion object {
        fun fromJson(obj: JSONObject): DesktopLocalBackupMeta = DesktopLocalBackupMeta(
            savedAtMs = obj.optLong("savedAtMs", 0L),
            encrypted = obj.optBoolean("encrypted", false),
            containsSecrets = obj.optBoolean("containsSecrets", false),
            deviceId = obj.optString("deviceId", "windows-desktop"),
            sha256 = obj.optString("sha256", ""),
            sizeBytes = obj.optInt("sizeBytes", 0),
        )
    }
}

data class DesktopGistMeta(
    val login: String = "",
    val gistId: String = "",
)

/**
 * Local appdata snapshot storage and non-secret GitHub Gist metadata store.
 * The GitHub Gist OAuth token itself is stored in Windows DPAPI via [DesktopAppController.persistSecretAsync].
 */
class DesktopClientBackupStore(
    dataDir: Path = DesktopCache.dataDirectory(),
) {
    private val backupDir: Path = dataDir.resolve("client-backups")
    private val payloadFile: Path = backupDir.resolve("latest_backup.json")
    private val metaFile: Path = backupDir.resolve("latest_backup.meta.json")
    private val gistMetaFile: Path = backupDir.resolve("gist-meta.json")

    fun saveLocal(payloadJson: String, meta: DesktopLocalBackupMeta): DesktopLocalBackupMeta {
        DesktopCache.createPrivateDirectories(backupDir)
        val bytes = payloadJson.toByteArray(Charsets.UTF_8)
        val fullMeta = meta.copy(sizeBytes = bytes.size)
        atomicWrite(payloadFile, bytes)
        atomicWrite(metaFile, fullMeta.toJson().toString().toByteArray(Charsets.UTF_8))
        return fullMeta
    }

    fun loadLocal(): String? = runCatching {
        if (Files.isRegularFile(payloadFile)) Files.readString(payloadFile, Charsets.UTF_8) else null
    }.getOrNull()

    fun getLocalMeta(): DesktopLocalBackupMeta? = runCatching {
        if (!Files.isRegularFile(metaFile) || !Files.isRegularFile(payloadFile)) return@runCatching null
        DesktopLocalBackupMeta.fromJson(JSONObject(Files.readString(metaFile, Charsets.UTF_8)))
    }.getOrNull()

    fun deleteLocal(): Boolean {
        val p = Files.deleteIfExists(payloadFile)
        val m = Files.deleteIfExists(metaFile)
        return p || m
    }

    fun loadGistMeta(): DesktopGistMeta = runCatching {
        if (!Files.isRegularFile(gistMetaFile)) return@runCatching DesktopGistMeta()
        val obj = JSONObject(Files.readString(gistMetaFile, Charsets.UTF_8))
        DesktopGistMeta(
            login = obj.optString("login", ""),
            gistId = obj.optString("gistId", ""),
        )
    }.getOrDefault(DesktopGistMeta())

    fun saveGistMeta(meta: DesktopGistMeta) {
        runCatching {
            DesktopCache.createPrivateDirectories(backupDir)
            val json = JSONObject().put("login", meta.login).put("gistId", meta.gistId)
            atomicWrite(gistMetaFile, json.toString().toByteArray(Charsets.UTF_8))
        }
    }

    fun clearGistMeta() {
        runCatching { Files.deleteIfExists(gistMetaFile) }
    }

    private fun atomicWrite(target: Path, bytes: ByteArray) {
        val tmp = target.resolveSibling(".${target.fileName}.tmp")
        Files.write(tmp, bytes)
        runCatching {
            Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
        }.getOrElse {
            Files.write(target, bytes)
            Files.deleteIfExists(tmp)
        }
    }

    companion object {
        const val GIST_TOKEN_SECRET_KEY = "github_gist_backup_token"
    }
}
