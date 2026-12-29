// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings.facets

import android.content.Context
import app.flick.tv.settings.buildNewsletterSettingsSubPage
import app.flick.tv.settings.buildRemoteAndMediaSections
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.recommendation.NewsletterUserPreferencesDto
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsChoiceOption
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone
import kotlinx.coroutines.CoroutineScope

/**
 * Settings facet wrapping Music Hub, Newsletter, Recommendations, Spotify Connect,
 * and TV-only Muted Inline Preview controls (`tvInlinePreviewEnabled`, dwell mode, max height).
 */
object MediaHubSettingsPluginFacet : PluginSettingsProvider {
    const val PLUGIN_SLUG = "media-hub"
    const val SLOT_ID = "facet_media_hub_settings"

    override fun placement(): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = "connections",
        mountMode = PluginSettingsMountMode.SUBPAGE,
        order = 15,
        title = "Music, Media & Previews",
        subtitle = "Music Hub, Spotify Connect, Newsletter, Recommendations & TV Inline Previews",
        iconKey = "music",
        keywords = listOf("music", "media", "spotify", "newsletter", "recommendations", "preview", "autoplay", "dwell"),
    )

    override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> = listOf(
        PluginSettingsContribution(
            id = "media_hub_settings",
            pluginSlug = PLUGIN_SLUG,
            placement = placement(),
            title = "Music, Media & Previews",
            subtitle = "Audio providers, newsletters & TV inline video previews",
            iconKey = "music",
            keywords = placement().keywords,
            customSlotId = SLOT_ID,
        ),
    )

    fun buildTvInlinePreviewGroup(configStore: EcosystemConfigStore): SettingsCardGroup {
        val cfg = configStore.current
        return SettingsCardGroup(
            id = "tv_inline_preview_group",
            title = "TV Inline Previews",
            entries = listOf(
                SettingsEntry.Toggle(
                    id = "tv_inline_preview_enabled",
                    title = "Muted Inline Previews on Focus",
                    summary = "Auto-play muted preview clips inside TV hero banner and shelf covers after focus dwell",
                    iconKey = "video",
                    iconTint = SettingsTone.PRIMARY,
                    checked = cfg.tvInlinePreviewEnabled,
                    visibleOn = setOf(SettingsFormFactor.TV),
                    keywords = listOf("preview", "autoplay", "trailer", "muted", "tv"),
                    onCheckedChange = { enabled ->
                        configStore.update { it.copy(tvInlinePreviewEnabled = enabled) }
                    },
                ),
                SettingsEntry.SingleChoice(
                    id = "tv_inline_preview_dwell_mode",
                    title = "Preview Focus Dwell Timing",
                    summary = "Wait time before starting a muted inline preview on TV focus",
                    iconKey = "timer",
                    iconTint = SettingsTone.TEAL,
                    selectedId = cfg.tvInlinePreviewDwellMode.lowercase().ifBlank { "normal" },
                    options = listOf(
                        SettingsChoiceOption("fast", "Fast", "Hero 0.45s · Shelf 0.65s"),
                        SettingsChoiceOption("normal", "Normal", "Hero 0.65s · Shelf 0.9s"),
                        SettingsChoiceOption("relaxed", "Relaxed", "Hero 1.0s · Shelf 1.3s"),
                    ),
                    visibleOn = setOf(SettingsFormFactor.TV),
                    keywords = listOf("dwell", "delay", "preview", "timing"),
                    onSelect = { mode ->
                        configStore.update { it.copy(tvInlinePreviewDwellMode = mode) }
                    },
                ),
                SettingsEntry.SingleChoice(
                    id = "tv_inline_preview_max_height",
                    title = "Preview Max Video Quality",
                    summary = "Cap inline preview resolution to save bandwidth & decoder memory",
                    iconKey = "display",
                    iconTint = SettingsTone.AMBER,
                    selectedId = if (cfg.tvInlinePreviewMaxHeight <= 720) "720" else "0",
                    options = listOf(
                        SettingsChoiceOption("720", "720p HD (Recommended)", "Fast start & low memory footprint"),
                        SettingsChoiceOption("0", "Auto / Uncapped", "Use highest stream height up to 1080p"),
                    ),
                    visibleOn = setOf(SettingsFormFactor.TV),
                    keywords = listOf("quality", "resolution", "720p", "preview"),
                    onSelect = { raw ->
                        val height = raw.toIntOrNull()?.takeIf { it > 0 } ?: 1080
                        configStore.update { it.copy(tvInlinePreviewMaxHeight = height) }
                    },
                ),
            ),
        )
    }

    fun buildSubPage(
        context: Context,
        configStore: EcosystemConfigStore,
        tuningStore: TuningConfigStore,
        ambilightStatusText: String,
        newsletterPrefs: NewsletterUserPreferencesDto,
        newsletterStatus: String,
        coroutineScope: CoroutineScope,
        onNewsletterPrefsChanged: (NewsletterUserPreferencesDto) -> Unit,
        onNewsletterStatusChanged: (String) -> Unit,
        onEditNewsletterEmail: () -> Unit,
        onOpenRemote: () -> Unit,
        onOpenMediaHub: () -> Unit,
        onAmbilightCalibrate: () -> Unit,
        onAmbilightRestore: () -> Unit,
        onMessage: (String) -> Unit,
    ): SettingsEntry.SubPage {
        val raw = buildRemoteAndMediaSections(
            context = context,
            configStore = configStore,
            tuningStore = tuningStore,
            ambilightStatusText = ambilightStatusText,
            onOpenRemote = onOpenRemote,
            onOpenMediaHub = onOpenMediaHub,
            onAmbilightCalibrate = onAmbilightCalibrate,
            onAmbilightRestore = onAmbilightRestore,
        )
        val mediaGroups = raw.lastOrNull()?.groups.orEmpty()
        val newsletterSubPage = buildNewsletterSettingsSubPage(
            configStore = configStore,
            prefs = newsletterPrefs,
            statusLabel = newsletterStatus,
            coroutineScope = coroutineScope,
            onPrefsChanged = onNewsletterPrefsChanged,
            onStatusChanged = onNewsletterStatusChanged,
            onEditEmail = onEditNewsletterEmail,
            onMessage = onMessage,
        )
        val newsletterGroup = SettingsCardGroup(
            id = "media_newsletter_group",
            title = "Media & Cinema · Newsletter",
            entries = listOf(newsletterSubPage),
        )
        val previewGroup = buildTvInlinePreviewGroup(configStore)
        return SettingsEntry.SubPage(
            id = "plugin_facet_media_hub",
            title = "Music, Media & Previews",
            summary = "Audio providers, Spotify Connect, Newsletter & TV Inline Previews",
            iconKey = "music",
            iconTint = SettingsTone.PURPLE,
            groups = listOf(previewGroup) + mediaGroups + newsletterGroup,
            keywords = placement().keywords,
        )
    }
}
