// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings.facets

import android.content.Context
import app.flick.tv.settings.VideoFilterField
import app.flick.tv.settings.buildVideoBackendSection
import de.faserf.common.EcosystemConfigStore
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone
import kotlinx.coroutines.CoroutineScope

/**
 * Settings facet wrapping the Video Hub backend, SponsorBlock, quality/audio groups, and filter dialog.
 */
object VideoSettingsPluginFacet : PluginSettingsProvider {
    const val PLUGIN_SLUG = "video-hub"
    const val SLOT_ID = "facet_video_settings"

    override fun placement(): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = "connections",
        mountMode = PluginSettingsMountMode.SUBPAGE,
        order = 25,
        title = "Video Hub & SponsorBlock",
        subtitle = "4-tier Video Bridge, quality presets, YouTube OAuth & SponsorBlock",
        iconKey = "video",
        keywords = listOf("video", "youtube", "smarttube", "morphe", "sponsorblock", "quality"),
    )

    override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> = listOf(
        PluginSettingsContribution(
            id = "video_hub",
            pluginSlug = PLUGIN_SLUG,
            placement = placement(),
            title = "Video Hub & SponsorBlock",
            subtitle = "Video engine, SponsorBlock categories & external bridge",
            iconKey = "video",
            keywords = placement().keywords,
            customSlotId = SLOT_ID,
        ),
    )

    internal fun buildSubPage(
        context: Context,
        configStore: EcosystemConfigStore,
        coroutineScope: CoroutineScope,
        onOpenVideo: () -> Unit,
        onEditVideoFilter: (VideoFilterField) -> Unit,
        onMessage: (String) -> Unit,
    ): SettingsEntry.SubPage {
        val section = buildVideoBackendSection(
            context = context,
            configStore = configStore,
            coroutineScope = coroutineScope,
            onOpenVideo = onOpenVideo,
            onEditVideoFilter = onEditVideoFilter,
            onMessage = onMessage,
        )
        return SettingsEntry.SubPage(
            id = "plugin_facet_video_hub",
            title = "Video Hub & SponsorBlock",
            summary = section.subtitle,
            iconKey = "video",
            iconTint = SettingsTone.CORAL,
            groups = section.groups,
            keywords = placement().keywords,
        )
    }
}
