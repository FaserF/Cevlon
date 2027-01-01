// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.provision

import de.faserf.cinemaproto.vault.MediaServerConfig
import de.faserf.cinemaproto.vault.MediaServerKind
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

internal object AdbProvisioningPolicy {
    val ALLOWED_CALLER_UIDS: Set<Int> = setOf(0, 2000)
    const val TEMP_DIR_PREFIX: String = "/data/local/tmp/"

    fun isCallerUidAllowed(uid: Int): Boolean = uid in ALLOWED_CALLER_UIDS

    fun isAllowedTempPath(canonicalPath: String): Boolean {
        if (!canonicalPath.startsWith(TEMP_DIR_PREFIX)) return false
        if (canonicalPath.length <= TEMP_DIR_PREFIX.length) return false
        if (canonicalPath.contains("/../") || canonicalPath.endsWith("/..")) return false
        return true
    }

    fun resolveAllowedTempFile(rawPath: String?): File? {
        val trimmed = rawPath?.trim().orEmpty()
        if (trimmed.isEmpty()) return null
        val candidate = File(trimmed)
        val canonical = runCatching { candidate.canonicalFile }.getOrNull() ?: return null
        if (!isAllowedTempPath(canonical.path)) return null
        if (!canonical.isFile) return null
        return canonical
    }

    fun normalizeHubBaseUrl(rawUrl: String?): String? {
        val trimmed = rawUrl?.trim()?.trimEnd('/').orEmpty()
        if (trimmed.isEmpty()) return null
        val lower = trimmed.lowercase(Locale.ROOT)
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        return trimmed
    }

    fun parseCinemaServers(array: JSONArray?): List<MediaServerConfig> {
        if (array == null) return emptyList()
        val result = mutableListOf<MediaServerConfig>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            parseCinemaServer(obj)?.let(result::add)
        }
        return result
    }

    private fun parseCinemaServer(obj: JSONObject): MediaServerConfig? {
        val rawUrls = mutableListOf<String>()
        val arr = obj.optJSONArray("base_urls")
        if (arr != null) {
            for (j in 0 until arr.length()) {
                val u = arr.optString(j).trim().trimEnd('/')
                if (u.isNotEmpty()) rawUrls.add(u)
            }
        }
        val singleUrl = obj.optString("url").trim().trimEnd('/')
        if (singleUrl.isNotEmpty()) rawUrls.add(singleUrl)
        val baseUrls = rawUrls.distinct()
        if (baseUrls.isEmpty()) return null

        val primary = obj.optString("preferred_url").trim().trimEnd('/').ifEmpty { baseUrls.first() }
        val rawId = obj.optString("id").trim()
        val id = rawId.ifEmpty { "prov_" + Integer.toHexString(primary.lowercase(Locale.ROOT).hashCode()) }
        val name = obj.optString("name").trim().ifEmpty { "Media Server" }
        val kind = MediaServerKind.fromWire(obj.optString("kind").ifEmpty { "jellyfin" })
        val userId = obj.optString("user_id").trim().ifEmpty { null }
        val userName = obj.optString("user_name").trim().ifEmpty { null }
        val token = obj.optString("token").trim().ifEmpty {
            obj.optString("api_key").trim().ifEmpty { null }
        }
        val seerrUrl = obj.optString("seerr_url").trim().trimEnd('/').ifEmpty { null }
        val seerrApiKey = obj.optString("seerr_api_key").trim().ifEmpty { null }
        val deviceId = obj.optString("device_id").trim()

        return if (deviceId.isNotEmpty()) {
            MediaServerConfig(
                id = id,
                name = name,
                kind = kind,
                baseUrls = baseUrls,
                userId = userId,
                userName = userName,
                deviceId = deviceId,
                token = token,
                preferredUrl = primary,
                seerrUrl = seerrUrl,
                seerrApiKey = seerrApiKey,
            )
        } else {
            MediaServerConfig(
                id = id,
                name = name,
                kind = kind,
                baseUrls = baseUrls,
                userId = userId,
                userName = userName,
                token = token,
                preferredUrl = primary,
                seerrUrl = seerrUrl,
                seerrApiKey = seerrApiKey,
            )
        }
    }
}
