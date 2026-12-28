// SPDX-License-Identifier: MIT
package de.faserf.hamqtt.updates

import de.faserf.common.EcosystemConfigStore
import de.faserf.updater.JellyfinServerEndpoint
import de.faserf.updater.JellyfinUpdateProvider
import de.faserf.updater.JellyfinUpdateProviderConfig
import de.faserf.updater.NativeUpdateProvider
import okhttp3.OkHttpClient

/**
 * Native Android wrapper around repo-template's [JellyfinUpdateProvider].
 * Merges all configured multi-server Cinema Jellyfin profiles with [EcosystemConfigStore]
 * fallback and optional plugin-level overrides.
 */
internal object JellyfinNativeUpdateProvider {
    fun create(
        configStore: EcosystemConfigStore,
        http: OkHttpClient,
        serversProvider: () -> List<JellyfinServerEndpoint> = { emptyList() },
        optionsProvider: () -> JellyfinUpdaterOptions = { JellyfinUpdaterOptions() },
    ): NativeUpdateProvider = JellyfinUpdateProvider(http) {
        val cfg = configStore.current
        val opts = optionsProvider()
        val combined = buildList {
            if (opts.jellyfinUrlOverride.isNotBlank() && opts.apiKeyOverride.isNotBlank()) {
                add(
                    JellyfinServerEndpoint(
                        serverId = "override",
                        name = "Jellyfin",
                        baseUrl = opts.jellyfinUrlOverride,
                        apiKey = opts.apiKeyOverride,
                    ),
                )
            }
            val vaultServers = serversProvider()
            addAll(vaultServers)
            if (vaultServers.isEmpty() && cfg.jellyfinUrl.isNotBlank() && cfg.jellyfinApiKey.isNotBlank()) {
                add(
                    JellyfinServerEndpoint(
                        serverId = "primary",
                        name = "Jellyfin",
                        baseUrl = cfg.jellyfinUrl,
                        apiKey = cfg.jellyfinApiKey,
                    ),
                )
            }
        }
        JellyfinUpdateProviderConfig(
            servers = JellyfinUpdateProvider.deduplicateServers(combined),
            checkServerUpdate = opts.checkServerUpdate,
            autoRestartAfterUpdate = opts.autoRestartAfterUpdate,
            includeUpToDate = opts.includeUpToDate,
            pluginExcludeGlobs = opts.pluginExcludeGlobs,
        )
    }
}

data class JellyfinUpdaterOptions(
    val checkServerUpdate: Boolean = true,
    val autoRestartAfterUpdate: Boolean = false,
    val includeUpToDate: Boolean = false,
    val pluginExcludeGlobs: List<String> = emptyList(),
    val jellyfinUrlOverride: String = "",
    val apiKeyOverride: String = "",
)
