// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import app.flick.tv.BuildConfig
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.settings.facets.PrivateDnsSettingsPluginFacet
import app.flick.tv.updates.LauncherOtaSettings
import de.faserf.feature.privatedns.PrivateDnsTileController
import de.faserf.feature.privatedns.PrivateDnsTileSettingsCard
import de.faserf.hamqtt.FleetUpdateOrchestrator
import de.faserf.pluginhub.PluginHubTab
import de.faserf.pluginhub.UnifiedPluginAndUpdateHub
import de.faserf.pluginstore.PluginHubBridge as StorePluginHubBridge
import de.faserf.pluginstore.PluginStoreController
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsSchema
import de.faserf.settingsui.SettingsTopPillarId
import de.faserf.updater.UpdateAutoPolicy
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdateNotifyMode
import de.faserf.updater.UpdatePreferencesStore
import de.faserf.updater.UpdateSettingsState
import de.faserf.updater.VersionPrecedence
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/**
 * Renders declarative [de.faserf.settingsui.SettingsEntry.CustomSlot] views embedded inside
 * [UnifiedFaserfSettingsHost] (including the unified `plugins_updates_hub` and Private DNS card).
 */
@Composable
internal fun UnifiedFaserfCustomSlotContent(
    slotKey: String,
    context: Context,
    eco: FaserfEcosystemHost?,
    isTv: Boolean,
    initialHubTabWire: String?,
    scope: CoroutineScope,
    onOpenDocsUrl: (String) -> Unit,
    onOpenStore: (() -> Unit)? = null,
    onOpenPluginSettings: (String) -> Unit,
    onMessage: (String) -> Unit,
) {
    when (slotKey) {
        PLUGINS_UPDATES_HUB_SLOT -> {
            if (eco == null) return
            val orchestrator = remember(context) { FleetUpdateOrchestrator.getOrCreate(context) }
            val storeController = eco.pluginStoreController
            val updateItems by orchestrator.allItems.collectAsState()
            val isChecking by orchestrator.isChecking.collectAsState()
            val storeState by storeController.uiState.collectAsState()
            val otaPrefs = remember(context) { UpdatePreferencesStore(context) }
            val otaSettings = remember(context) { LauncherOtaSettings(context) }
            val updateSettingsState = remember(otaPrefs, otaSettings, updateItems) {
                val isDev = UpdatePreferencesStore.isPrereleaseVersion(BuildConfig.VERSION_NAME)
                UpdateSettingsState(
                    channel = if (isDev) UpdateChannel.DEV else otaSettings.channel,
                    channelLockedReason = if (isDev) "Dev builds automatically track the Dev channel" else null,
                    checkIntervalHours = otaSettings.checkIntervalHours,
                    autoPolicy = UpdateAutoPolicy.fromWire(otaSettings.autoUpdatePolicy.wire),
                    notifyMode = UpdateNotifyMode.fromWire(otaSettings.notifyMode.wire),
                    deferDuringPlayback = otaSettings.deferDuringPlayback,
                    silentInstallEnabled = otaSettings.silentInstallEnabled,
                    wifiOnlyMeteredGuard = otaPrefs.wifiOnlyMeteredGuard,
                    ignoredVersion = otaPrefs.ignoredVersion,
                    showAddSourceAction = true,
                    showMeteredGuard = true,
                )
            }
            val resolvedInitialTab = remember(initialHubTabWire) {
                PluginHubTab.fromWire(initialHubTabWire) ?: PluginHubTab.UPDATES
            }
            var activeTab by remember(resolvedInitialTab) { mutableStateOf(resolvedInitialTab) }
            var searchQuery by remember { mutableStateOf("") }
            var selectedCategory by remember { mutableStateOf("all") }
            val hubState = remember(
                updateItems, isChecking, storeState, updateSettingsState, activeTab, searchQuery, selectedCategory,
            ) {
                StorePluginHubBridge.buildState(
                    controller = storeController,
                    updateEngine = orchestrator.updateEngine(),
                    activeTab = activeTab,
                    appTitle = "Plugins & Updates",
                    installedVersion = BuildConfig.VERSION_NAME,
                    buildLabel = BuildConfig.TARGET_ABI,
                    settings = updateSettingsState,
                    searchQuery = searchQuery,
                    selectedCategory = selectedCategory,
                )
            }
            val callbacks = remember(storeController, orchestrator, scope, onOpenStore) {
                StorePluginHubBridge.buildCallbacks(
                    controller = storeController,
                    scope = scope,
                    onTabSelected = { activeTab = it },
                    onSearchChanged = { searchQuery = it },
                    onCategoryChanged = { selectedCategory = it },
                    onCheckUpdates = { scope.launch { orchestrator.checkAll() } },
                    onRunUpdateItem = { orchestrator.runUpdate(it) },
                    onSkipItem = { orchestrator.skipItem(it) },
                    onClearSkipItem = { orchestrator.clearSkipItem(it) },
                    onRefreshItem = { orchestrator.refreshItem(it) },
                    onLoadReleaseNotes = { orchestrator.loadReleaseNotes(it) },
                    itemsProvider = { orchestrator.allItems.value },
                    onOpenPluginSettings = { entry -> onOpenPluginSettings(entry.slug) },
                    onOpenAiStudio = onOpenStore,
                    onOpenUrl = onOpenDocsUrl,
                    onMessage = onMessage,
                )
            }
            UnifiedPluginAndUpdateHub(
                state = hubState,
                callbacks = callbacks,
                isTv = isTv,
                showHeader = false,
                bottomContentPadding = 36.dp + de.faserf.designsystem.components.LocalBottomBarInsetDp.current,
                modifier = Modifier.fillMaxSize(),
            )
        }
        PrivateDnsSettingsPluginFacet.SLOT_ID -> {
            val tileController = remember(context) { PrivateDnsTileController.create(context) }
            PrivateDnsTileSettingsCard(
                tileController = tileController,
                onToggleResult = { result ->
                    val msg = when (result) {
                        is de.faserf.privatedns.PrivateDnsApplyResult.Success -> "Private DNS: ${result.state.mode}"
                        is de.faserf.privatedns.PrivateDnsApplyResult.ElevationRequired -> result.reason
                        is de.faserf.privatedns.PrivateDnsApplyResult.Failure -> result.error
                    }
                    onMessage(msg)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        }
        BACKUP_RESTORE_CARD_SLOT -> {
            app.flick.tv.backup.PhoneBackupRestoreCard(modifier = Modifier.fillMaxWidth())
        }
    }
}

internal const val PLUGINS_UPDATES_HUB_SLOT = "plugins_updates_hub"
internal const val BACKUP_RESTORE_CARD_SLOT = "phone_backup_restore_card"

internal fun resolvePluginsUpdatesBadgeCount(
    updateItemsCount: Int,
    controller: PluginStoreController?,
    trackedPluginSlugs: Set<String> = emptySet(),
): Int {
    val st = controller?.uiState?.value ?: return updateItemsCount
    val installedBySlug = st.plugins
        .filter { it.installed && it.isEnabled }
        .associateBy { it.slug }
    val pluginUpdates = st.availableRemotePackages.count { pkg ->
        val slug = pkg.manifest.slug
        if (slug in trackedPluginSlugs) return@count false
        val local = installedBySlug[slug] ?: return@count false
        VersionPrecedence.isNewer(pkg.manifest.version, local.manifest.version)
    }
    return updateItemsCount + pluginUpdates
}

internal fun resolvePluginSettingsTarget(schema: SettingsSchema, slug: String): Pair<String, String?> {
    val clean = slug.trim().lowercase()
    val prefix = "plugin:$clean:"
    fun findEntryId(groups: List<SettingsCardGroup>): String? {
        for (group in groups) {
            for (entry in group.entries) {
                if (entry.id.startsWith(prefix, ignoreCase = true) || entry.id.equals("plugin:$clean", ignoreCase = true)) {
                    return entry.id
                }
                if (entry is SettingsEntry.SubPage) {
                    val nested = findEntryId(entry.groups)
                    if (nested != null) return nested
                }
            }
        }
        return null
    }
    for (section in schema.sections) {
        if (section.pluginSlug.equals(clean, ignoreCase = true) || section.id.startsWith(prefix, ignoreCase = true)) {
            return section.id to null
        }
        val matchingGroup = section.groups.firstOrNull {
            it.pluginSlug.equals(clean, ignoreCase = true) || it.id.startsWith(prefix, ignoreCase = true)
        }
        if (matchingGroup != null) {
            return section.id to matchingGroup.entries.firstOrNull()?.id
        }
        val matchingEntryId = findEntryId(section.groups)
        if (matchingEntryId != null) {
            return section.id to matchingEntryId
        }
    }
    return SettingsTopPillarId.CONNECTIONS.wireId to "plugin:$clean"
}
