// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.state

import de.faserf.desktop.DesktopLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.InetAddress

/** Known secret keys warmed asynchronously into [DesktopAppController.secretCache] on startup. */
internal val KNOWN_DESKTOP_SECRET_KEYS: List<String> = listOf(
    "ha_access_token",
    "ha_device_secret",
    "launcher_bearer_token",
    "mqtt_password",
    "seerr_api_key",
    "gemini_api_key",
    "omnidesk_api_token",
    "github_gist_backup_token",
    "music_vault_spotify",
    "music_vault_youtube",
    "music_vault_apple",
    "music_vault_tidal",
    "music_vault_deezer",
    "music_vault_soundcloud",
    "music_vault_subsonic",
)

internal fun DesktopAppController.warmKnownSecretsAsync() {
    controllerScope.launch(Dispatchers.IO) {
        var updated = false
        for (key in KNOWN_DESKTOP_SECRET_KEYS) {
            if (secretCache.containsKey(key)) continue
            val value = runCatching { secretStore.get(key)?.toString(Charsets.UTF_8) }.getOrNull()
            if (value != null) {
                secretCache[key] = value
                updated = true
            }
        }
        if (updated) bumpSecretsVersion()
    }
}

internal suspend fun DesktopAppController.getSecretAsync(key: String): String =
    secretCache[key] ?: withContext(Dispatchers.IO) {
        val loaded = runCatching { secretStore.get(key)?.toString(Charsets.UTF_8) }.getOrNull().orEmpty()
        if (loaded.isNotEmpty()) {
            secretCache[key] = loaded
            bumpSecretsVersion()
        }
        loaded
    }

internal fun DesktopAppController.requestSecretWarm(key: String) {
    if (secretCache.containsKey(key)) return
    controllerScope.launch(Dispatchers.IO) {
        val loaded = runCatching { secretStore.get(key)?.toString(Charsets.UTF_8) }.getOrNull()
        secretCache[key] = loaded.orEmpty()
        if (!loaded.isNullOrEmpty()) bumpSecretsVersion()
    }
}

internal fun DesktopAppController.persistSecretAsync(key: String, value: String) {
    val clean = value.trim()
    if (clean.isBlank()) {
        secretCache.remove(key)
    } else {
        secretCache[key] = clean
    }
    bumpSecretsVersion()
    controllerScope.launch(Dispatchers.IO) {
        runCatching {
            if (clean.isBlank()) secretStore.delete(key) else secretStore.put(key, clean.toByteArray(Charsets.UTF_8))
        }.onFailure { err -> DesktopLog.w("DesktopAppController", err) { "Failed to persist secret '$key'" } }
    }
}

/** Cached local hostname resolver avoiding blocking DNS calls on the UI thread. */
object DesktopHostnameCache {
    @Volatile private var cached: String? = null

    fun currentOrDefault(default: String = "windows-desktop"): String = cached ?: default

    suspend fun resolveAsync(default: String = "windows-desktop"): String {
        cached?.let { return it }
        val resolved = withContext(Dispatchers.IO) {
            runCatching { InetAddress.getLocalHost().hostName.ifBlank { default } }.getOrDefault(default)
        }
        cached = resolved
        return resolved
    }
}
