// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings.facets

import android.content.Context
import app.flick.tv.settings.buildCastConnectCardGroups
import app.flick.tv.settings.buildServersAndCastSection
import de.faserf.cast.crypto.CastPairedPeer
import de.faserf.common.EcosystemConfigStore
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/**
 * Settings facet wrapping Jellyfin/Emby Servers, Cast Connect paired devices, and Virtual Android config.
 */
object ServersAndCastSettingsPluginFacet : PluginSettingsProvider {
    const val PLUGIN_SLUG = "cast-connect"
    const val SLOT_ID = "facet_servers_cast_settings"

    override fun placement(): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = "connections",
        mountMode = PluginSettingsMountMode.SUBPAGE,
        order = 10,
        title = "Servers, Cast & Devices",
        subtitle = "Jellyfin/Emby servers, paired Cast devices & Virtual Android",
        iconKey = "devices",
        keywords = listOf("servers", "jellyfin", "emby", "cast", "pair", "virtual android", "ecdh"),
    )

    override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> = listOf(
        PluginSettingsContribution(
            id = "servers_and_cast",
            pluginSlug = PLUGIN_SLUG,
            placement = placement(),
            title = "Servers, Cast & Devices",
            subtitle = "Media servers, Cast pairing & Virtual Android",
            iconKey = "devices",
            keywords = placement().keywords,
            customSlotId = SLOT_ID,
        ),
    )

    fun buildSubPage(
        context: Context,
        configStore: EcosystemConfigStore,
        castBoundPort: Int,
        pairedPeers: List<CastPairedPeer>,
        onUnpairCastPeer: (String) -> Unit,
        onOpenCinema: () -> Unit,
        onOpenQrLogin: () -> Unit,
        onEditVirtualAndroid: () -> Unit,
        onOpenVirtualAndroid: () -> Unit,
        onMessage: (String) -> Unit,
        onOpenPixelAiSettings: () -> Unit = {},
    ): SettingsEntry.SubPage {
        val servers = buildServersAndCastSection(
            configStore = configStore,
            castBoundPort = castBoundPort,
            pairedPeers = pairedPeers,
            onUnpairCastPeer = onUnpairCastPeer,
            onOpenCinema = onOpenCinema,
            onOpenQrLogin = onOpenQrLogin,
            onEditVirtualAndroid = onEditVirtualAndroid,
            onOpenVirtualAndroid = onOpenVirtualAndroid,
            onOpenPixelAiSettings = onOpenPixelAiSettings,
        )
        val castGroups = buildCastConnectCardGroups(
            context = context,
            configStore = configStore,
            visibleOn = SettingsEntry.ALL_FORM_FACTORS,
            onMessage = onMessage,
        )
        return SettingsEntry.SubPage(
            id = "plugin_facet_servers_cast",
            title = "Servers, Cast & Devices",
            summary = servers.subtitle,
            iconKey = "devices",
            iconTint = SettingsTone.TEAL,
            groups = servers.groups + castGroups,
            keywords = placement().keywords,
        )
    }
}
