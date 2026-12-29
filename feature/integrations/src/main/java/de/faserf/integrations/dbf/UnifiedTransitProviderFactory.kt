// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.transit.BahnvorhersageClient
import de.faserf.transit.DbfTransitClient
import de.faserf.transit.UnifiedTransitRepository

/**
 * Builds the consolidated [UnifiedTransitRepository] backed by encrypted [EcosystemConfigStore]
 * with zero silent fallback to public servers.
 */
object UnifiedTransitProviderFactory {
    fun build(configStore: EcosystemConfigStore): UnifiedTransitRepository = build { configStore.current }

    fun build(cfgProvider: () -> FaserfRuntimeConfig): UnifiedTransitRepository {
        val dbfClient = DbfTransitClient(
            baseUrlProvider = { cfgProvider().dbfBaseUrl },
            defaultDataSourceProvider = { cfgProvider().dbfDataSource.ifBlank { DbfTransitClient.DATA_SOURCE_AUTO } },
        )
        val bvClient = BahnvorhersageClient(
            baseUrlProvider = { cfgProvider().bahnvorhersageBaseUrl },
        )
        return UnifiedTransitRepository(
            dbfClient = dbfClient,
            bahnvorhersageClient = bvClient,
        )
    }
}
