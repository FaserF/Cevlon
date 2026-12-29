// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings.facets

import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone

/**
 * Settings facet exposing Private DNS quick-tile & auto-switch controls.
 * Wraps `de.faserf.feature.privatedns.PrivateDnsTileSettingsCard` via [SLOT_ID].
 */
object PrivateDnsSettingsPluginFacet : PluginSettingsProvider {
    const val PLUGIN_SLUG = "private-dns"
    const val SLOT_ID = "facet_private_dns_settings"

    override fun placement(): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = "connections",
        mountMode = PluginSettingsMountMode.SUBPAGE,
        order = 40,
        title = "Private DNS",
        subtitle = "DNS-over-TLS quick tile, profiles & Wi-Fi auto-switch",
        iconKey = "shield",
        keywords = listOf("dns", "private dns", "dot", "adblock", "wifi", "privacy"),
    )

    override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> = listOf(
        PluginSettingsContribution(
            id = "private_dns",
            pluginSlug = PLUGIN_SLUG,
            placement = placement(),
            title = "Private DNS",
            subtitle = "DNS profiles & auto-switch monitor",
            iconKey = "shield",
            keywords = placement().keywords,
            customSlotId = SLOT_ID,
        ),
    )

    fun buildSubPage(onOpenPrivateDns: () -> Unit): SettingsEntry.SubPage = SettingsEntry.SubPage(
        id = "plugin_facet_private_dns",
        title = "Private DNS",
        summary = "DNS-over-TLS quick tile, profiles & Wi-Fi auto-switch",
        iconKey = "shield",
        iconTint = SettingsTone.TEAL,
        keywords = placement().keywords,
        groups = listOf(
            SettingsCardGroup(
                id = "private_dns_slot_group",
                title = "DNS Controls",
                entries = listOf(
                    SettingsEntry.Action(
                        id = "private_dns_open_overlay",
                        title = "Open Private DNS Manager",
                        summary = "Configure DoT hostnames, quick tile & Wi-Fi rules",
                        iconKey = "shield",
                        iconTint = SettingsTone.TEAL,
                        onClick = onOpenPrivateDns,
                    ),
                    SettingsEntry.CustomSlot(
                        id = "private_dns_card_slot",
                        title = "Quick Tile Settings",
                        summary = "Interactive Private DNS tile configuration",
                        iconKey = "shield",
                        slotKey = SLOT_ID,
                    ),
                ),
            ),
        ),
    )
}
