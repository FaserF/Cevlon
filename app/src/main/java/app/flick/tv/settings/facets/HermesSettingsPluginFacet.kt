// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings.facets

import android.content.Context
import app.flick.tv.settings.buildHermesAndAboutSections
import app.flick.tv.updates.UpdateState
import de.faserf.common.EcosystemConfigStore
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone

/**
 * Settings facet wrapping Hermes Core-6 virtual apps, Ares companion, QR pairing, and aliases.
 */
object HermesSettingsPluginFacet : PluginSettingsProvider {
    const val PLUGIN_SLUG = "hermes-jarvis"
    const val SLOT_ID = "facet_hermes_settings"

    override fun placement(): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = "connections",
        mountMode = PluginSettingsMountMode.SUBPAGE,
        order = 30,
        title = "Hermes & Virtual Apps",
        subtitle = "AI provider, Ares companion, pairing, standalone icons & shortcuts",
        iconKey = "hermes",
        keywords = listOf("hermes", "ai", "ares", "gemini", "virtual", "alias", "shortcut", "qr"),
    )

    override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> = listOf(
        PluginSettingsContribution(
            id = "hermes_virtual_apps",
            pluginSlug = PLUGIN_SLUG,
            placement = placement(),
            title = "Hermes & Virtual Apps",
            subtitle = "AI assistant, pairing & domain virtual app aliases",
            iconKey = "hermes",
            keywords = placement().keywords,
            customSlotId = SLOT_ID,
        ),
    )

    fun buildSubPage(
        context: Context,
        configStore: EcosystemConfigStore,
        updateState: UpdateState,
        onOpenHermes: () -> Unit,
        onOpenQrLogin: () -> Unit,
        onOpenUpdates: () -> Unit,
        onOpenDocsUrl: (String) -> Unit,
        onOpenCredits: () -> Unit,
        onMessage: (String) -> Unit,
    ): SettingsEntry.SubPage {
        val hermesSection = buildHermesAndAboutSections(
            context = context,
            configStore = configStore,
            updateState = updateState,
            onOpenHermes = onOpenHermes,
            onOpenQrLogin = onOpenQrLogin,
            onOpenUpdates = onOpenUpdates,
            onOpenDocsUrl = onOpenDocsUrl,
            onOpenCredits = onOpenCredits,
            onMessage = onMessage,
        ).first()
        return SettingsEntry.SubPage(
            id = "plugin_facet_hermes",
            title = "Hermes & Virtual Apps",
            summary = hermesSection.subtitle,
            iconKey = "hermes",
            iconTint = SettingsTone.INFO,
            groups = hermesSection.groups,
            keywords = placement().keywords,
        )
    }
}
