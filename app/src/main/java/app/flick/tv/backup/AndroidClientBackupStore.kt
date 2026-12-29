// SPDX-License-Identifier: MIT
package app.flick.tv.backup

import android.content.Context
import de.faserf.ecosystem.config.EncryptedPrefsFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File

data class AndroidLocalBackupMeta(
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
        fun fromJson(obj: JSONObject): AndroidLocalBackupMeta = AndroidLocalBackupMeta(
            savedAtMs = obj.optLong("savedAtMs", 0L),
            encrypted = obj.optBoolean("encrypted", false),
            containsSecrets = obj.optBoolean("containsSecrets", false),
            deviceId = obj.optString("deviceId", "android"),
            sha256 = obj.optString("sha256", ""),
            sizeBytes = obj.optInt("sizeBytes", 0),
        )
    }
}

data class AndroidGistAuth(
    val token: String,
    val login: String,
    val gistId: String = "",
)

/**
 * App-private local snapshot storage and EncryptedSharedPreferences GitHub Gist auth holder.
 * All Keystore/EncryptedPrefs operations run on [Dispatchers.IO].
 */
class AndroidClientBackupStore(context: Context) {
    private val appContext = context.applicationContext
    private val dir = File(appContext.filesDir, "client_backups")
    private val payloadFile = File(dir, "latest_backup.json")
    private val metaFile = File(dir, "latest_backup.meta.json")

    private fun securePrefs() = EncryptedPrefsFactory.create(appContext, PREFS_NAME)

    fun saveLocal(payloadJson: String, meta: AndroidLocalBackupMeta): AndroidLocalBackupMeta {
        dir.mkdirs()
        val bytes = payloadJson.toByteArray(Charsets.UTF_8)
        val fullMeta = meta.copy(sizeBytes = bytes.size)
        atomicWrite(payloadFile, bytes)
        atomicWrite(metaFile, fullMeta.toJson().toString().toByteArray(Charsets.UTF_8))
        return fullMeta
    }

    fun loadLocal(): String? = runCatching {
        if (payloadFile.isFile) payloadFile.readText(Charsets.UTF_8) else null
    }.getOrNull()

    fun getLocalMeta(): AndroidLocalBackupMeta? = runCatching {
        if (!metaFile.isFile || !payloadFile.isFile) return@runCatching null
        AndroidLocalBackupMeta.fromJson(JSONObject(metaFile.readText(Charsets.UTF_8)))
    }.getOrNull()

    fun deleteLocal(): Boolean {
        val p = if (payloadFile.exists()) payloadFile.delete() else false
        val m = if (metaFile.exists()) metaFile.delete() else false
        return p || m
    }

    suspend fun loadGistAuth(): AndroidGistAuth? = withContext(Dispatchers.IO) {
        val prefs = securePrefs()
        val token = prefs.getString(KEY_TOKEN, "").orEmpty()
        if (token.isBlank()) return@withContext null
        AndroidGistAuth(
            token = token,
            login = prefs.getString(KEY_LOGIN, "").orEmpty(),
            gistId = prefs.getString(KEY_GIST_ID, "").orEmpty(),
        )
    }

    suspend fun saveGistAuth(auth: AndroidGistAuth) = withContext(Dispatchers.IO) {
        securePrefs().edit()
            .putString(KEY_TOKEN, auth.token)
            .putString(KEY_LOGIN, auth.login)
            .putString(KEY_GIST_ID, auth.gistId)
            .apply()
    }

    suspend fun clearGistAuth() = withContext(Dispatchers.IO) {
        securePrefs().edit().remove(KEY_TOKEN).remove(KEY_LOGIN).remove(KEY_GIST_ID).apply()
    }

    private fun atomicWrite(target: File, data: ByteArray) {
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeBytes(data)
        if (!tmp.renameTo(target)) {
            target.writeBytes(data)
            tmp.delete()
        }
    }

    companion object {
        private const val PREFS_NAME = "cevlon_client_backup_gist"
        private const val KEY_TOKEN = "token"
        private const val KEY_LOGIN = "login"
        private const val KEY_GIST_ID = "gist_id"
    }
}
