// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import de.faserf.desktop.DesktopLog
import de.faserf.desktop.state.DesktopPluginHost
import de.faserf.desktop.state.DesktopPluginStoreState
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.WingetCliDriver
import de.faserf.pluginhub.PluginHubTab
import de.faserf.pluginhub.PluginHubUiState
import de.faserf.updater.UpdateRowItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder

/**
 * Full Desktop UpdateEngine combining Self-OTA, Plugins catalog, WinGet apps,
 * and server-side Home Assistant & Jellyfin updates (`/api/v1/updates/items`).
 */
class DesktopUnifiedUpdateEngine(
    private val http: OkHttpClient,
    private val updateManager: DesktopUpdateManager,
    private val pluginHost: DesktopPluginHost,
    private val prefsProvider: () -> DesktopPreferences,
    private val tokenProvider: () -> String,
    private val wingetRunner: (suspend (List<String>) -> Result<String>)? = null,
    private val pluginUpgrader: (suspend (String) -> Result<String>)? = null,
) {
    private val _wingetItems = MutableStateFlow<List<UpdateRowItem>>(emptyList())
    private val _serverItems = MutableStateFlow<List<UpdateRowItem>>(emptyList())
    private val _skippedLocalIds = MutableStateFlow<Set<String>>(emptySet())
    private val _isCheckingItems = MutableStateFlow(false)
    private val _errorMessage = MutableStateFlow<String?>(null)
    private val _statusOverride = MutableStateFlow<String?>(null)
    private val _activeTab = MutableStateFlow(PluginHubTab.UPDATES)
    private val _searchQuery = MutableStateFlow("")
    private val _selectedCategory = MutableStateFlow("all")
    private val _isSyncing = MutableStateFlow(false)

    fun selectTab(tab: PluginHubTab) { _activeTab.value = tab }
    fun setSearchQuery(query: String) { _searchQuery.value = query }
    fun setCategory(category: String) { _selectedCategory.value = category }

    fun buildUiState(
        upd: DesktopUpdateState,
        prefs: DesktopPreferences,
        store: DesktopPluginStoreState,
    ): PluginHubUiState {
        val indexLatest = pluginHost.repositoryIndex?.plugins?.associate { it.slug to it.version }.orEmpty()
        val (installed, marketplace) = DesktopUpdateAggregator.mapPluginEntries(store, indexLatest)
        val skipped = _skippedLocalIds.value
        val pluginRows = DesktopUpdateAggregator.buildPluginUpdateRows(installed)
        val merged = (pluginRows + _wingetItems.value + _serverItems.value)
            .distinctBy { it.id.lowercase() }
            .map { row -> if (row.id in skipped) row.copy(isSkipped = true) else row }
        val center = DesktopUpdateAggregator.mapSelfOtaState(
            upd = upd,
            prefs = prefs,
            items = merged,
            isCheckingItems = _isCheckingItems.value,
            statusOverride = _statusOverride.value,
        )
        return PluginHubUiState(
            activeTab = _activeTab.value,
            updateCenterState = center,
            installedPlugins = installed,
            marketplacePlugins = marketplace,
            isCheckingUpdates = _isCheckingItems.value || upd.phase == DesktopUpdatePhase.CHECKING,
            isSyncing = _isSyncing.value,
            searchQuery = _searchQuery.value,
            selectedCategory = _selectedCategory.value,
            errorMessage = _errorMessage.value,
            lastSyncedLabel = store.syncSummary,
        )
    }

    suspend fun checkAll() {
        updateManager.checkNow(userInitiated = true, replaceInFlight = true)
        _isCheckingItems.value = true
        _errorMessage.value = null
        try {
            val prefs = prefsProvider()
            val baseUrl = prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl }.trim().trimEnd('/')
            val token = tokenProvider().trim()
            if (baseUrl.isNotBlank() && token.isNotBlank()) {
                fetchServerItems(baseUrl, token)
                    .onSuccess { _serverItems.value = it }
                    .onFailure { err ->
                        DesktopLog.w(TAG, err) { "Failed fetching /api/v1/updates/items" }
                        _errorMessage.value = err.message
                    }
            }
            if (WingetCliDriver.isWindowsHost() || wingetRunner != null) {
                val cmd = listOf("winget", "upgrade", "--accept-source-agreements")
                val res = wingetRunner?.invoke(cmd) ?: WingetCliDriver.runCommand(cmd)
                res.onSuccess { out -> _wingetItems.value = DesktopUpdateAggregator.parseWingetUpgradeOutput(out) }
                    .onFailure { err -> DesktopLog.w(TAG, err) { "WinGet upgrade check failed" } }
            }
        } finally {
            _isCheckingItems.value = false
        }
    }

    suspend fun installItem(item: UpdateRowItem): Result<String> = when {
        item.id.startsWith("winget:") -> {
            val pkgId = item.id.removePrefix("winget:")
            runCatching {
                val cmd = WingetCliDriver.buildUpgradeCommand(pkgId)
                val res = wingetRunner?.invoke(cmd) ?: WingetCliDriver.runCommand(cmd)
                val out = res.getOrThrow()
                _wingetItems.update { list -> list.filterNot { it.id == item.id } }
                _statusOverride.value = "Updated ${item.title}"
                out
            }
        }
        item.id.startsWith("plugin:") -> {
            val slug = (item.payload as? String)?.takeIf { it.isNotBlank() && it != "server" } ?: item.id.removePrefix("plugin:")
            val res = pluginUpgrader?.invoke(slug)
                ?: pluginHost.upgradePlugin(slug).map { manifest ->
                    "Updated '${manifest.name}' to ${manifest.version}"
                }
            res.onSuccess { msg ->
                _errorMessage.value = null
                _statusOverride.value = msg.ifBlank { "Updated ${item.title}" }
            }.onFailure { err ->
                _errorMessage.value = err.message
                _statusOverride.value = "Failed updating ${item.title}: ${err.message}"
            }
        }
        item.payload == "server" -> postServerItemAction(item.id, "install", """{"backup":true}""")
            .onSuccess { _statusOverride.value = "Triggered update for ${item.title}" }
        else -> Result.failure(UnsupportedOperationException("Unsupported update source for ${item.title} (${item.id})"))
    }

    suspend fun skipItem(item: UpdateRowItem) {
        if (item.payload == "server") {
            postServerItemAction(item.id, "skip", "{}")
        }
        _skippedLocalIds.update { it + item.id }
    }

    suspend fun clearSkipItem(item: UpdateRowItem) {
        if (item.payload == "server") {
            postServerItemAction(item.id, "clear-skip", "{}")
        }
        _skippedLocalIds.update { it - item.id }
    }

    suspend fun refreshItem(item: UpdateRowItem) {
        if (item.payload == "server") {
            postServerItemAction(item.id, "refresh", "{}")
            checkAll()
        }
    }

    suspend fun loadReleaseNotes(item: UpdateRowItem): String? {
        if (item.changelogMarkdown.isNotBlank()) return item.changelogMarkdown
        if (item.payload != "server") return null
        val prefs = prefsProvider()
        val baseUrl = prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl }.trim().trimEnd('/')
        val token = tokenProvider().trim()
        if (baseUrl.isBlank() || token.isBlank()) return null
        return withContext(Dispatchers.IO) {
            runCatching {
                val enc = URLEncoder.encode(item.id, Charsets.UTF_8)
                val req = Request.Builder()
                    .url("$baseUrl/api/v1/updates/items/$enc/release-notes")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) return@use null
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    obj.optString("release_notes").ifBlank { obj.optString("markdown").ifBlank { null } }
                }
            }.getOrNull()
        }
    }

    suspend fun syncPlugins() {
        val prefs = prefsProvider()
        val baseUrl = prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl }.trim()
        val token = tokenProvider().trim()
        if (baseUrl.isBlank() || token.isBlank()) {
            _statusOverride.value = "Configure hub URL and token in Connections to sync plugins."
            return
        }
        _isSyncing.value = true
        try {
            pluginHost.syncFleetPlugins(baseUrl, token)
        } finally {
            _isSyncing.value = false
        }
    }

    private suspend fun fetchServerItems(baseUrl: String, token: String): Result<List<UpdateRowItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val req = Request.Builder()
                    .url("$baseUrl/api/v1/updates/items")
                    .header("Accept", "application/json")
                    .header("Authorization", "Bearer $token")
                    .get()
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    DesktopUpdateAggregator.parseServerUpdateItems(resp.body?.string().orEmpty())
                }
            }
        }

    private suspend fun postServerItemAction(itemId: String, action: String, jsonBody: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val prefs = prefsProvider()
                val baseUrl = prefs.launcherAccountBaseUrl.ifBlank { prefs.mediaHubBaseUrl }.trim().trimEnd('/')
                val token = tokenProvider().trim()
                require(baseUrl.isNotBlank() && token.isNotBlank()) { "Hub connection not configured" }
                val enc = URLEncoder.encode(itemId, Charsets.UTF_8)
                val req = Request.Builder()
                    .url("$baseUrl/api/v1/updates/items/$enc/$action")
                    .header("Authorization", "Bearer $token")
                    .post(jsonBody.toRequestBody(JSON_TYPE))
                    .build()
                http.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw IOException("HTTP ${resp.code}")
                    resp.body?.string().orEmpty()
                }
            }
        }

    private companion object {
        const val TAG = "DesktopUnifiedUpdateEngine"
        val JSON_TYPE = "application/json; charset=utf-8".toMediaType()
    }
}
