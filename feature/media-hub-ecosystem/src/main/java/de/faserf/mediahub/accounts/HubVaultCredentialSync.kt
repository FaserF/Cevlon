// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.accounts

import android.content.Context
import de.faserf.common.FaserfLogger
import de.faserf.mediacore.auth.AccountTier
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.mediacore.auth.SessionIsolationMode
import de.faserf.mediacore.auth.SpotifySessionData
import de.faserf.mediacore.auth.YouTubeSessionData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject

private const val SYNC_TAG = "HubVaultSync"
private const val PREFS_SYNC = "faserf_hub_vault_sync"
private const val KEY_V2_DEFAULT_HUB_SYNC = "v2_default_hub_sync_enabled"

/**
 * One-time migration enabling encrypted Hub vault sync by default so Phone & TV
 * automatically share Spotify/YouTube sessions unless the user later opts out.
 */
fun ensureHubSyncDefaultMigrated(context: Context, vault: MusicCredentialVault) {
    val prefs = context.getSharedPreferences(PREFS_SYNC, Context.MODE_PRIVATE)
    if (prefs.getBoolean(KEY_V2_DEFAULT_HUB_SYNC, false)) return
    vault.updatePrivacy {
        it.copy(
            allowHubSync = true,
            sessionIsolationMode = SessionIsolationMode.SHARED_WITH_HUB_OPT_IN,
        )
    }
    prefs.edit().putBoolean(KEY_V2_DEFAULT_HUB_SYNC, true).apply()
}

/** Counts distinct connected accounts across both local encrypted vault and Hub status. */
fun effectiveLinkedAccountCount(
    vault: MusicCredentialVault,
    snapshot: HubAccountsSnapshot?,
): Int {
    val ids = linkedSetOf<String>()
    if (vault.readSpotify()?.hasSession == true) ids.add("spotify")
    if (vault.readYouTube()?.hasSession == true) ids.add("youtube_music")
    snapshot?.providers?.forEach { (k, v) ->
        if (v.connected) {
            ids.add(if (k == "youtube") "youtube_music" else k)
        }
    }
    return ids.size
}

/** Runs default migration, bidirectional vault sync, and returns effective connected count. */
suspend fun HubAccountsClient.syncAndCountLinkedAccounts(
    context: Context,
    deviceId: String,
): Int {
    val vault = MusicCredentialVault.forContext(context)
    ensureHubSyncDefaultMigrated(context, vault)
    val res = syncWithLocalVault(vault, deviceId)
    return effectiveLinkedAccountCount(vault, res.snapshot.takeIf { res.snapshot.ok })
}

data class SyncedProviderSecret(
    val enabled: Boolean,
    val spDc: String = "",
    val cookieHeader: String = "",
    val accessToken: String = "",
    val refreshToken: String = "",
    val displayName: String = "",
    val avatarUrl: String = "",
    val isPremium: Boolean = false,
)

data class SyncedVaultSecrets(
    val ok: Boolean,
    val revision: Int = 0,
    val spotify: SyncedProviderSecret? = null,
    val youtube: SyncedProviderSecret? = null,
    val error: String = "",
)

data class HubVaultSyncResult(
    val snapshot: HubAccountsSnapshot,
    val vaultUpdated: Boolean,
    val pushedProviders: List<String> = emptyList(),
    val pulledProviders: List<String> = emptyList(),
)

/**
 * Pure JSON parser for `GET /api/v1/accounts/sync?include_secrets=true`.
 * Never logs raw credential strings.
 */
internal fun parseSyncAccountsSecrets(rawJson: String): SyncedVaultSecrets {
    return runCatching {
        val root = JSONObject(rawJson)
        val accounts = root.optJSONObject("accounts") ?: JSONObject()
        val rev = root.optInt("revision", 0)

        fun parseProvider(key: String): SyncedProviderSecret? {
            val obj = accounts.optJSONObject(key) ?: return null
            if (obj.optBoolean("deleted", false) || !obj.optBoolean("enabled", false)) return null
            val creds = obj.optJSONObject("credentials") ?: JSONObject()
            val meta = obj.optJSONObject("metadata") ?: JSONObject()
            val oauthJson = creds.optString("oauth_json")
            val oauthAccess = if (oauthJson.isNotBlank()) {
                runCatching { JSONObject(oauthJson).optString("access_token") }.getOrDefault("")
            } else ""
            val oauthRefresh = if (oauthJson.isNotBlank()) {
                runCatching { JSONObject(oauthJson).optString("refresh_token") }.getOrDefault("")
            } else ""
            val product = meta.optString("product").lowercase()
            return SyncedProviderSecret(
                enabled = true,
                spDc = HubAccountsClient.extractSpotifySpDc(creds.optString("sp_dc")),
                cookieHeader = creds.optString("cookie").trim(),
                accessToken = creds.optString("access_token").ifBlank { oauthAccess }.trim(),
                refreshToken = creds.optString("refresh_token").ifBlank { oauthRefresh }.trim(),
                displayName = obj.optString("display_name").trim(),
                avatarUrl = meta.optString("avatar_url").trim(),
                isPremium = product == "premium" || product == "duo" || product == "family" || product == "student",
            )
        }

        val sp = parseProvider("spotify")?.takeIf { it.spDc.length >= 16 || it.accessToken.isNotBlank() }
        val yt = (parseProvider("youtube_music") ?: parseProvider("youtube"))
            ?.takeIf { it.cookieHeader.isNotBlank() || it.accessToken.isNotBlank() || it.refreshToken.isNotBlank() }
        SyncedVaultSecrets(ok = true, revision = rev, spotify = sp, youtube = yt)
    }.getOrElse { exc ->
        SyncedVaultSecrets(ok = false, error = exc.message ?: "Invalid sync payload")
    }
}

/**
 * Applies pulled Hub secrets into the encrypted local [MusicCredentialVault].
 * Returns the list of provider keys whose local session changed.
 */
internal fun applySyncedSecretsToVault(
    vault: MusicCredentialVault,
    secrets: SyncedVaultSecrets,
): List<String> {
    if (!secrets.ok) return emptyList()
    val updated = mutableListOf<String>()

    secrets.spotify?.let { sp ->
        val prev = vault.readSpotify()
        val nextSpDc = sp.spDc.ifBlank { prev?.spDc.orEmpty() }
        val nextAccess = sp.accessToken.ifBlank { prev?.accessToken.orEmpty() }
        val nextName = sp.displayName.ifBlank { prev?.displayName.orEmpty() }
        val nextAvatar = sp.avatarUrl.ifBlank { prev?.avatarUrl.orEmpty() }
        val changed = prev == null ||
            (nextSpDc.isNotBlank() && prev.spDc != nextSpDc) ||
            (nextAccess.isNotBlank() && prev.accessToken != nextAccess) ||
            (nextName.isNotBlank() && prev.displayName != nextName)
        if (changed && (nextSpDc.isNotBlank() || nextAccess.isNotBlank())) {
            vault.saveSpotify(
                (prev ?: SpotifySessionData()).copy(
                    spDc = nextSpDc,
                    accessToken = nextAccess,
                    expiresAtEpochMs = if (sp.accessToken.isNotBlank() && prev?.accessToken != sp.accessToken) 0L else (prev?.expiresAtEpochMs ?: 0L),
                    displayName = nextName,
                    avatarUrl = nextAvatar,
                    isPremium = sp.isPremium || (prev?.isPremium == true),
                    tier = if (sp.isPremium) AccountTier.PREMIUM else (prev?.tier ?: AccountTier.UNKNOWN),
                ),
            )
            updated.add("spotify")
        }
    }

    secrets.youtube?.let { yt ->
        val prev = vault.readYouTube()
        val nextCookie = yt.cookieHeader.ifBlank { prev?.cookieHeader.orEmpty() }
        val nextAccess = yt.accessToken.ifBlank { prev?.accessToken.orEmpty() }
        val nextRefresh = yt.refreshToken.ifBlank { prev?.refreshToken.orEmpty() }
        val nextName = yt.displayName.ifBlank { prev?.displayName.orEmpty() }
        val nextAvatar = yt.avatarUrl.ifBlank { prev?.avatarUrl.orEmpty() }
        val changed = prev == null ||
            (nextCookie.isNotBlank() && prev.cookieHeader != nextCookie) ||
            (nextAccess.isNotBlank() && prev.accessToken != nextAccess) ||
            (nextRefresh.isNotBlank() && prev.refreshToken != nextRefresh) ||
            (nextName.isNotBlank() && prev.displayName != nextName)
        if (changed && (nextCookie.isNotBlank() || nextAccess.isNotBlank() || nextRefresh.isNotBlank())) {
            vault.saveYouTube(
                (prev ?: YouTubeSessionData()).copy(
                    cookieHeader = nextCookie,
                    accessToken = nextAccess,
                    refreshToken = nextRefresh,
                    displayName = nextName,
                    avatarUrl = nextAvatar,
                ),
            )
            updated.add("youtube_music")
        }
    }

    return updated
}

/**
 * Bidirectional encrypted sync between on-device [MusicCredentialVault] and Launcher Hub
 * (`/api/v1/accounts/sync?include_secrets=true`).
 * - Pulls synced Hub Spotify/YouTube sessions into empty or stale local vaults (TV auto-sync).
 * - Pushes local-only sessions up to Hub when `canMirrorCredentialsToHub` is enabled (Phone -> Hub).
 */
suspend fun HubAccountsClient.syncWithLocalVault(
    vault: MusicCredentialVault,
    deviceId: String,
): HubVaultSyncResult = withContext(Dispatchers.IO) {
    var status = fetchStatus()
    if (!status.ok || !status.authenticated) {
        return@withContext HubVaultSyncResult(snapshot = status, vaultUpdated = false)
    }

    val pushed = mutableListOf<String>()
    val canMirror = vault.readPrivacy().canMirrorCredentialsToHub
    if (canMirror) {
        val localSp = vault.readSpotify()?.spDc.orEmpty().trim()
        val localSpToken = vault.readSpotify()?.accessToken.orEmpty().trim()
        val hubSpConnected = status.providers["spotify"]?.connected == true
        if ((localSp.length >= 16 || localSpToken.isNotBlank()) && !hubSpConnected) {
            val res = connectSession(
                provider = "spotify",
                cookie = localSp,
                accessToken = localSpToken,
                deviceId = deviceId,
            )
            if (res.ok) pushed.add("spotify")
        }
        val localYt = vault.readYouTube()?.cookieHeader.orEmpty().trim()
        val hubYtConnected = status.providers["youtube_music"]?.connected == true ||
            status.providers["youtube"]?.connected == true
        if (HubAccountsClient.hasYouTubeAuthCookies(localYt) && !hubYtConnected) {
            val res = connectSession(
                provider = "youtube_music",
                cookie = localYt,
                linkBothYouTube = true,
                deviceId = deviceId,
            )
            if (res.ok) pushed.add("youtube_music")
        }
        if (pushed.isNotEmpty()) {
            status = fetchStatus()
        }
    }

    val pulled = mutableListOf<String>()
    val base = baseUrl()
    val privacy = vault.readPrivacy()
    val canPull = !privacy.incognitoMode && privacy.sessionIsolationMode != SessionIsolationMode.SEPARATE_PER_DEVICE
    if (base.isNotBlank() && canPull) {
        runCatching {
            val req = Request.Builder()
                .url("$base/api/v1/accounts/sync?include_secrets=true")
                .get()
                .withAuth()
                .build()
            http.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                    val body = resp.body?.string().orEmpty()
                    val parsed = parseSyncAccountsSecrets(body)
                    pulled.addAll(applySyncedSecretsToVault(vault, parsed))
                } else {
                    FaserfLogger.w(SYNC_TAG, "Account secrets pull returned HTTP ${resp.code}")
                }
            }
        }.onFailure { exc ->
            FaserfLogger.w(SYNC_TAG, "Account secrets pull failed", exc)
        }
    }

    HubVaultSyncResult(
        snapshot = status,
        vaultUpdated = pulled.isNotEmpty(),
        pushedProviders = pushed,
        pulledProviders = pulled,
    )
}
