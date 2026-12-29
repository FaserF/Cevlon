// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings.facets

import app.flick.tv.settings.buildCinemaSection
import app.flick.tv.settings.buildCinemaSubtitlesSection
import de.faserf.cinemaproto.settings.CinemaSettings
import de.faserf.common.JellyfinLibraryBadgeMapper
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone

/**
 * Settings facet mounting Cinema (~49 V3 settings), Subtitles, and Library Badge / mpv.conf dialogs.
 */
object CinemaSettingsPluginFacet : PluginSettingsProvider {
    const val PLUGIN_SLUG = "jellyfin"
    const val SLOT_ID = "facet_cinema_settings"

    override fun placement(): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = "connections",
        mountMode = PluginSettingsMountMode.SUBPAGE,
        order = 20,
        title = "Cinema & Subtitles",
        subtitle = "V3 libmpv/ExoPlayer rendering, HDR/AFR, audio & ASS subtitle styling",
        iconKey = "cinema",
        keywords = listOf("cinema", "jellyfin", "emby", "mpv", "subtitles", "hdr", "afr", "ass"),
    )

    override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> = listOf(
        PluginSettingsContribution(
            id = "cinema_and_subtitles",
            pluginSlug = PLUGIN_SLUG,
            placement = placement(),
            title = "Cinema & Subtitles",
            subtitle = "V3 playback engine, audio/HDR, library badges & subtitles",
            iconKey = "cinema",
            keywords = placement().keywords,
            customSlotId = SLOT_ID,
        ),
    )

    fun buildSubPage(
        cinemaSettings: CinemaSettings,
        libraryBadgeMappingSpec: String,
        onUpdateCinemaSettings: ((CinemaSettings) -> CinemaSettings) -> Unit,
        onOpenCinema: () -> Unit,
        onExportJson: () -> Unit,
        onImportJson: () -> Unit,
        onEditMpvConf: () -> Unit,
        onEditLibraryBadges: () -> Unit,
    ): SettingsEntry.SubPage {
        val cinemaSection = buildCinemaSection(
            cinema = cinemaSettings,
            onUpdate = onUpdateCinemaSettings,
            onOpenCinema = onOpenCinema,
            onExportJson = onExportJson,
            onImportJson = onImportJson,
            onEditMpvConf = onEditMpvConf,
            libraryBadgeMappingSummary = JellyfinLibraryBadgeMapper.formatSummary(libraryBadgeMappingSpec),
            onEditLibraryBadges = onEditLibraryBadges,
        )
        val subtitlesSection = buildCinemaSubtitlesSection(cinemaSettings, onUpdateCinemaSettings)
        val groups: List<SettingsCardGroup> = cinemaSection.groups + subtitlesSection.groups
        return SettingsEntry.SubPage(
            id = "plugin_facet_cinema",
            title = "Cinema & Subtitles",
            summary = "V3 playback, audio/HDR, library badges & ASS subtitles",
            iconKey = "cinema",
            iconTint = SettingsTone.PRIMARY,
            groups = groups,
            keywords = placement().keywords,
        )
    }
}
