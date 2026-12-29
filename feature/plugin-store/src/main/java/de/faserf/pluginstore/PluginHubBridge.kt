// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.pluginstore

import de.faserf.pluginhub.PluginHubAndroidAdapters
import de.faserf.pluginhub.PluginHubCallbacks
import de.faserf.pluginhub.PluginHubPluginEntry
import de.faserf.pluginhub.PluginHubTab
import de.faserf.pluginhub.PluginHubUiState
import de.faserf.updater.ManagedUpdateItem
import de.faserf.updater.UpdateEngine
import de.faserf.updater.UpdateRowItem
import de.faserf.updater.UpdateSettingsState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Helper adapting [PluginStoreController] + [UpdateEngine] into [PluginHubUiState] and
 * [PluginHubCallbacks] so Settings can embed [de.faserf.pluginhub.UnifiedPluginAndUpdateHub].
 */
object PluginHubBridge {
    fun buildState(
        controller: PluginStoreController,
        updateEngine: UpdateEngine,
        activeTab: PluginHubTab = PluginHubTab.UPDATES,
        appTitle: String = "Updates",
        installedVersion: String = "",
        buildLabel: String = "",
        settings: UpdateSettingsState = UpdateSettingsState(),
        searchQuery: String = "",
        selectedCategory: String = "all",
    ): PluginHubUiState {
        val storeState = controller.uiState.value
        val marketplaceEntries = storeState.availableRemotePackages.map { pkg ->
            val m = pkg.manifest
            val installedCard = storeState.plugins.firstOrNull { it.slug == m.slug }
            PluginHubPluginEntry(
                slug = m.slug,
                name = m.name,
                description = m.description,
                version = m.version,
                author = m.author,
                category = m.category,
                installed = installedCard?.installed ?: false,
                enabled = installedCard?.isEnabled ?: false,
                builtin = m.builtin,
                coreProtected = m.coreProtected,
                isCommunity = !m.builtin,
            )
        }
        return PluginHubAndroidAdapters.buildUiState(
            updateEngine = updateEngine,
            registry = controller.registry,
            configStore = controller.configStore,
            activeTab = activeTab,
            appTitle = appTitle,
            installedVersion = installedVersion,
            buildLabel = buildLabel,
            settings = settings,
            platform = controller.currentPlatform,
            marketplacePlugins = marketplaceEntries,
            isSyncing = storeState.isSyncing,
            searchQuery = searchQuery,
            selectedCategory = selectedCategory,
            errorMessage = storeState.errorMessage,
        )
    }

    fun buildCallbacks(
        controller: PluginStoreController,
        scope: CoroutineScope,
        onTabSelected: (PluginHubTab) -> Unit,
        onSearchChanged: (String) -> Unit,
        onCategoryChanged: (String) -> Unit,
        onCheckUpdates: () -> Unit,
        onRunUpdateItem: suspend (ManagedUpdateItem) -> Unit,
        onSkipItem: suspend (ManagedUpdateItem) -> Unit,
        onClearSkipItem: suspend (ManagedUpdateItem) -> Unit,
        onRefreshItem: suspend (ManagedUpdateItem) -> Unit,
        onLoadReleaseNotes: (suspend (ManagedUpdateItem) -> String?)? = null,
        itemsProvider: () -> List<ManagedUpdateItem>,
        onOpenSelfOtaSettings: () -> Unit = {},
        onOpenPluginSettings: (PluginHubPluginEntry) -> Unit = {},
        onOpenAiStudio: (() -> Unit)? = null,
        onOpenAudioExtensions: (() -> Unit)? = null,
        onOpenUrl: (String) -> Unit = {},
        onMessage: (String) -> Unit = {},
    ): PluginHubCallbacks {
        fun findItem(row: UpdateRowItem): ManagedUpdateItem? =
            itemsProvider().firstOrNull { it.id == row.id }

        return PluginHubCallbacks(
            onTabSelected = onTabSelected,
            onCheckUpdates = onCheckUpdates,
            onUpdateItem = { row ->
                findItem(row)?.let { item -> scope.launch { onRunUpdateItem(item) } }
            },
            onUpdateAll = { rows ->
                scope.launch {
                    rows.mapNotNull(::findItem).forEach { onRunUpdateItem(it) }
                }
            },
            onSkipItem = { row -> findItem(row)?.let { item -> scope.launch { onSkipItem(item) } } },
            onClearSkipItem = { row -> findItem(row)?.let { item -> scope.launch { onClearSkipItem(item) } } },
            onRefreshItem = { row -> findItem(row)?.let { item -> scope.launch { onRefreshItem(item) } } },
            onLoadReleaseNotes = onLoadReleaseNotes?.let { loader ->
                { row -> findItem(row)?.let { loader(it) } }
            },
            onOpenSelfOtaSettings = onOpenSelfOtaSettings,
            onInstallSelfOta = {
                itemsProvider().firstOrNull { it.kind == de.faserf.updater.UpdateTargetKind.LAUNCHER }
                    ?.let { item -> scope.launch { onRunUpdateItem(item) } }
            },
            onTogglePlugin = { entry, enabled ->
                controller.setEnabled(entry.slug, enabled)
            },
            onInstallPlugin = { entry ->
                val remote = controller.uiState.value.availableRemotePackages
                    .firstOrNull { it.manifest.slug == entry.slug }
                if (remote != null) {
                    controller.requestInstallRemotePackage(remote.repo.htmlUrl, remote)
                } else {
                    controller.reinstallPlugin(entry.slug)
                }
            },
            onUninstallPlugin = { entry ->
                controller.uninstallPlugin(entry.slug)
            },
            onReinstallPlugin = { entry ->
                controller.reinstallPlugin(entry.slug)
            },
            onOpenPluginSettings = onOpenPluginSettings,
            onAddCustomRepo = { url ->
                scope.launch {
                    controller.addGitHubRepository(url)
                    onMessage("Added plugin repo: $url")
                }
            },
            onOpenAiStudio = onOpenAiStudio,
            onOpenAudioExtensions = onOpenAudioExtensions,
            onSyncNow = {
                scope.launch {
                    controller.syncWithMediaHub()
                        .onSuccess { onMessage("Plugin sync complete ($it updated)") }
                        .onFailure { onMessage("Sync failed: ${it.message}") }
                }
            },
            onSearchChanged = onSearchChanged,
            onCategoryChanged = onCategoryChanged,
            onOpenUrl = onOpenUrl,
        )
    }
}
