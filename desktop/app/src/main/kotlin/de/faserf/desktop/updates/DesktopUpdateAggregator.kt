// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.desktop.updates

import de.faserf.desktop.DesktopProjectIdentity
import de.faserf.desktop.state.DesktopPluginStoreState
import de.faserf.desktop.state.DesktopPreferences
import de.faserf.desktop.ui.WingetCliDriver
import de.faserf.plugin.PluginManifest
import de.faserf.plugin.PluginSettingsTrustPolicy
import de.faserf.pluginhub.PluginHubPluginEntry
import de.faserf.updater.ChangelogParser
import de.faserf.updater.UpdateAutoPolicy
import de.faserf.updater.UpdateCenterPhase
import de.faserf.updater.UpdateCenterState
import de.faserf.updater.UpdateNotifyMode
import de.faserf.updater.UpdateRowItem
import de.faserf.updater.UpdateSettingsState
import de.faserf.updater.VersionPrecedence
import de.faserf.updater.ui.shared.formatUpdateBytes
import org.json.JSONObject

/** Pure helpers for Desktop's unified UpdateEngine aggregator (WinGet, server fleet, plugins). */
object DesktopUpdateAggregator {
    private val WINGET_ROW_SPLIT = Regex("""\s{2,}""")

    fun mapPluginEntries(
        store: DesktopPluginStoreState,
        indexLatestVersions: Map<String, String> = emptyMap(),
    ): Pair<List<PluginHubPluginEntry>, List<PluginHubPluginEntry>> {
        val repoMap = store.fetchedRepoEntries.associateBy { it.slug }
        val all = (store.officialPlugins + store.installedPlugins).distinctBy { it.slug }
        val installed = all.filter { store.configs[it.slug]?.installed ?: true }
        val installedSlugs = installed.map { it.slug }.toSet()

        fun toEntry(manifest: PluginManifest, isInstalled: Boolean): PluginHubPluginEntry {
            val cfg = store.configs[manifest.slug]
            val latest = repoMap[manifest.slug]?.version ?: indexLatestVersions[manifest.slug]
            val hasUpdate = isInstalled && !latest.isNullOrBlank() && VersionPrecedence.isNewer(latest, manifest.version)
            val isEnabled = isInstalled && (cfg?.enabled ?: manifest.defaultEnabled)
            val placement = manifest.settingsPlacement
            val sectionId = if (manifest.schema.isNotEmpty() || manifest.settingsUi.isNotEmpty() || placement != null) {
                placement?.let { PluginSettingsTrustPolicy.enforcePlacement(manifest, it).targetGroup }
                    ?: "connections"
            } else {
                null
            }
            return PluginHubPluginEntry(
                slug = manifest.slug,
                name = manifest.name,
                description = manifest.description,
                version = manifest.version,
                author = manifest.author,
                category = manifest.category,
                installed = isInstalled,
                enabled = isEnabled,
                builtin = manifest.builtin,
                coreProtected = manifest.isProtected,
                hasUpdate = hasUpdate,
                latestVersion = latest,
                healthStatus = if (isEnabled) "healthy" else "disabled",
                settingsSectionId = sectionId,
                isCommunity = PluginSettingsTrustPolicy.isCommunity(manifest),
                iconUrl = null,
            )
        }

        val installedEntries = installed.map { toEntry(it, isInstalled = true) }
        val repoOnlyEntries = store.fetchedRepoEntries
            .filter { it.slug !in installedSlugs }
            .map { entry ->
                PluginHubPluginEntry(
                    slug = entry.slug,
                    name = entry.name.ifBlank { entry.slug },
                    description = entry.description,
                    version = entry.version,
                    author = "",
                    category = "community",
                    installed = false,
                    enabled = false,
                    builtin = false,
                    coreProtected = false,
                    hasUpdate = false,
                    latestVersion = entry.version,
                    isCommunity = true,
                )
            }
        val uninstalledOfficial = all
            .filter { it.slug !in installedSlugs }
            .map { toEntry(it, isInstalled = false) }
        return installedEntries to (uninstalledOfficial + repoOnlyEntries)
    }

    fun buildPluginUpdateRows(installedPlugins: List<PluginHubPluginEntry>): List<UpdateRowItem> =
        installedPlugins.filter { it.hasUpdate && !it.latestVersion.isNullOrBlank() }.map { plugin ->
            UpdateRowItem(
                id = "plugin:${plugin.slug}",
                title = plugin.name,
                subtitle = plugin.description,
                categoryId = "plugins",
                categoryLabel = "Plugins",
                deviceLabel = "Local",
                sourceLabel = if (plugin.builtin) "Plugin Catalog" else "GitHub",
                installedVersion = plugin.version,
                latestVersion = plugin.latestVersion.orEmpty(),
                hasUpdate = true,
                isDetected = true,
                supportsSkip = true,
                payload = plugin.slug,
            )
        }

    fun parseWingetUpgradeOutput(raw: String): List<UpdateRowItem> {
        if (raw.isBlank()) return emptyList()
        val lines = raw.lineSequence().map { it.trimEnd() }.toList()
        val sepIdx = lines.indexOfFirst { it.trim().startsWith("---") }
        if (sepIdx < 0) return emptyList()
        val items = mutableListOf<UpdateRowItem>()
        for (line in lines.drop(sepIdx + 1)) {
            val trimmed = line.trim()
            if (trimmed.isEmpty() || trimmed.endsWith("upgrades available.", ignoreCase = true)) continue
            val cols = trimmed.split(WINGET_ROW_SPLIT).map { it.trim() }.filter { it.isNotEmpty() }
            if (cols.size < 4) continue
            val name = cols[0]
            val id = cols[1]
            if (!WingetCliDriver.isValidPackageId(id)) continue
            val installedVer = cols[2]
            val availableVer = cols[3]
            val source = cols.getOrNull(4).orEmpty().ifBlank { "winget" }
            items.add(
                UpdateRowItem(
                    id = "winget:$id",
                    title = name,
                    subtitle = id,
                    categoryId = "winget",
                    categoryLabel = "WinGet Apps",
                    deviceLabel = "This PC",
                    sourceLabel = source,
                    installedVersion = installedVer,
                    latestVersion = availableVer,
                    hasUpdate = availableVer.isNotBlank() && availableVer != installedVer,
                    isDetected = true,
                    supportsSkip = true,
                    payload = id,
                ),
            )
        }
        return items
    }

    fun parseServerUpdateItems(rawJson: String): List<UpdateRowItem> {
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<UpdateRowItem>()
        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            val id = obj.optString("id").trim()
            if (id.isEmpty()) continue
            val providerId = obj.optString("provider_id").ifBlank { obj.optString("category_id") }
            val categoryId = obj.optString("category_id").ifBlank {
                when {
                    id.startsWith("update.") || providerId.contains("homeassistant") -> "home_assistant"
                    providerId.contains("jellyfin") -> "jellyfin"
                    else -> "fleet"
                }
            }
            val categoryLabel = obj.optString("category_label").ifBlank {
                when (categoryId) {
                    "home_assistant" -> "Home Assistant"
                    "jellyfin" -> "Jellyfin"
                    "plugins" -> "Plugins"
                    else -> "Fleet"
                }
            }
            val entityState = obj.optJSONObject("entity_state")
            val installed = obj.optString("installed_version").ifBlank { entityState?.optString("installed_version").orEmpty() }
            val latest = obj.optString("latest_version").ifBlank { entityState?.optString("latest_version").orEmpty() }
            val skipped = obj.optString("skipped_version").ifBlank { entityState?.optString("skipped_version").orEmpty() }
            val hasUpdate = obj.optBoolean("has_update", latest.isNotBlank() && latest != installed)
            val progressPct = if (obj.has("progress_pct") && !obj.isNull("progress_pct")) obj.optInt("progress_pct") else null
            out.add(
                UpdateRowItem(
                    id = id,
                    title = obj.optString("title").ifBlank { id },
                    subtitle = obj.optString("subtitle"),
                    categoryId = categoryId,
                    categoryLabel = categoryLabel,
                    deviceLabel = obj.optString("device_name").ifBlank { "Server" },
                    sourceLabel = obj.optString("source_label").ifBlank { providerId.ifBlank { "Hub" } },
                    installedVersion = installed,
                    latestVersion = latest,
                    hasUpdate = hasUpdate,
                    isDetected = true,
                    isBusy = obj.optBoolean("is_busy", false) || progressPct != null,
                    isSkipped = skipped.isNotBlank() && skipped == latest,
                    progressPercent = progressPct,
                    error = obj.optString("error").ifBlank { null },
                    supportsBackup = obj.optBoolean("supports_backup", entityState?.optBoolean("can_backup", false) ?: false),
                    supportsSkip = true,
                    supportsOpenUrl = obj.optString("release_url").isNotBlank(),
                    releaseUrl = obj.optString("release_url"),
                    changelogMarkdown = obj.optString("changelog_markdown"),
                    payload = "server",
                ),
            )
        }
        return out
    }

    fun mapSelfOtaState(
        upd: DesktopUpdateState,
        prefs: DesktopPreferences,
        items: List<UpdateRowItem>,
        isCheckingItems: Boolean,
        statusOverride: String? = null,
    ): UpdateCenterState {
        val phase = when (upd.phase) {
            DesktopUpdatePhase.IDLE -> UpdateCenterPhase.IDLE
            DesktopUpdatePhase.CHECKING -> UpdateCenterPhase.CHECKING
            DesktopUpdatePhase.UP_TO_DATE -> UpdateCenterPhase.UP_TO_DATE
            DesktopUpdatePhase.AVAILABLE -> UpdateCenterPhase.AVAILABLE
            DesktopUpdatePhase.DOWNLOADING -> UpdateCenterPhase.DOWNLOADING
            DesktopUpdatePhase.VERIFYING -> UpdateCenterPhase.VERIFYING
            DesktopUpdatePhase.READY -> UpdateCenterPhase.READY
            DesktopUpdatePhase.COUNTDOWN_INSTALL -> UpdateCenterPhase.COUNTDOWN_INSTALL
            DesktopUpdatePhase.INSTALLING -> UpdateCenterPhase.INSTALLING
            DesktopUpdatePhase.ERROR -> UpdateCenterPhase.ERROR
        }
        val entries = upd.available?.changelogMarkdown
            ?.takeIf { it.isNotBlank() }
            ?.let { ChangelogParser.parseMarkdown(it) }
            .orEmpty()
        return UpdateCenterState(
            appTitle = "${DesktopProjectIdentity.displayName} Updates",
            installedVersion = upd.currentVersion,
            channel = upd.channel.toShared(),
            phase = phase,
            availableVersion = upd.available?.version,
            availableReleaseDate = upd.available?.publishedAt,
            downloadSizeLabel = upd.available?.sizeBytes?.takeIf { it > 0L }?.let { formatUpdateBytes(it) },
            sha256Short = upd.available?.sha256?.take(12),
            sha256Full = upd.available?.sha256,
            progressPercent = (upd.progress * 100f).toInt().coerceIn(0, 100),
            downloadedBytes = upd.downloadedBytes,
            totalBytes = upd.totalBytes,
            countdownSeconds = upd.countdownSeconds,
            statusMessage = statusOverride ?: upd.message,
            changelogMarkdown = upd.available?.changelogMarkdown,
            changelogEntries = entries,
            items = items,
            isCheckingItems = isCheckingItems,
            isGerman = false,
            settings = UpdateSettingsState(
                channel = upd.channel.toShared(),
                checkIntervalHours = upd.checkIntervalHours,
                autoPolicy = UpdateAutoPolicy.fromWire(upd.autoPolicy.wire),
                notifyMode = UpdateNotifyMode.fromWire(prefs.updateNotifyMode),
                notificationPermissionGranted = true,
                deferDuringPlayback = prefs.updateDeferDuringPlayback,
                silentInstallEnabled = prefs.updateSilentInstall,
                silentInstallAvailable = true,
                ignoredVersion = prefs.updateSkippedVersion.takeIf { it.isNotBlank() },
                customRepo = prefs.updateCustomRepo,
                customFeedUrl = prefs.updateFeedUrl,
                showCustomRepoFields = true,
                showAddSourceAction = false,
                showMeteredGuard = false,
                isGerman = false,
            ),
        )
    }
}
