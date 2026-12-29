// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings.facets

import android.content.Context
import app.flick.tv.settings.buildRemoteAndMediaSections
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.TuningConfigStore
import de.faserf.plugin.LauncherPluginHost
import de.faserf.plugin.PluginSettingsContribution
import de.faserf.plugin.PluginSettingsMountMode
import de.faserf.plugin.PluginSettingsPlacement
import de.faserf.plugin.PluginSettingsProvider
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone

/**
 * Settings facet aggregating Ambilight/SpatialLamp, EyeCare, DnD, ButtonMapper,
 * and Issue Reporter utilities under Advanced.
 */
object LauncherExtrasSettingsPluginFacet : PluginSettingsProvider {
    const val PLUGIN_SLUG = "launcher-extras"
    const val SLOT_ID = "facet_launcher_extras"

    override fun placement(): PluginSettingsPlacement = PluginSettingsPlacement(
        targetGroup = "advanced",
        mountMode = PluginSettingsMountMode.SUBPAGE,
        order = 20,
        title = "Ambilight, Remote & Diagnostics",
        subtitle = "SpatialLamp Ambilight, EyeCare, Button Mapper, DnD & Issue Reporter",
        iconKey = "tune",
        keywords = listOf("ambilight", "spatiallamp", "eyecare", "dnd", "button", "mapper", "issue", "diagnostics", "adb"),
    )

    override fun buildSettingsContributions(host: LauncherPluginHost): List<PluginSettingsContribution> = listOf(
        PluginSettingsContribution(
            id = "launcher_extras",
            pluginSlug = PLUGIN_SLUG,
            placement = placement(),
            title = "Ambilight, Remote & Diagnostics",
            subtitle = "Ambilight zones, loopback ADB, EyeCare & Issue Reporter",
            iconKey = "tune",
            keywords = placement().keywords,
            customSlotId = SLOT_ID,
        ),
    )

    fun buildSubPage(
        context: Context,
        configStore: EcosystemConfigStore,
        tuningStore: TuningConfigStore,
        ambilightStatusText: String,
        onOpenRemote: () -> Unit,
        onOpenMediaHub: () -> Unit,
        onAmbilightCalibrate: () -> Unit,
        onAmbilightRestore: () -> Unit,
        onOpenNotificationBlocker: () -> Unit,
        onOpenIssueReporter: () -> Unit,
        onOpenTailscale: () -> Unit,
        onOpenDbf: () -> Unit,
    ): SettingsEntry.SubPage {
        val remoteSection = buildRemoteAndMediaSections(
            context = context,
            configStore = configStore,
            tuningStore = tuningStore,
            ambilightStatusText = ambilightStatusText,
            onOpenRemote = onOpenRemote,
            onOpenMediaHub = onOpenMediaHub,
            onAmbilightCalibrate = onAmbilightCalibrate,
            onAmbilightRestore = onAmbilightRestore,
        ).first()
        val extrasGroup = SettingsCardGroup(
            id = "launcher_extras_tools",
            title = "Utilities & Diagnostics",
            entries = listOf(
                SettingsEntry.Action(
                    id = "extras_notification_blocker",
                    title = "Notification Blocker / DnD",
                    summary = "Manage quiet hours, notification filters & alert rules",
                    iconKey = "shield",
                    iconTint = SettingsTone.AMBER,
                    onClick = onOpenNotificationBlocker,
                ),
                SettingsEntry.Action(
                    id = "extras_tailscale",
                    title = "Tailscale VPN",
                    summary = "Mesh VPN status, exit node & quick controls",
                    iconKey = "shield",
                    iconTint = SettingsTone.PRIMARY,
                    onClick = onOpenTailscale,
                ),
                SettingsEntry.Action(
                    id = "extras_dbf",
                    title = "DBF Departures",
                    summary = "Live train & transit departure board",
                    iconKey = "devices",
                    iconTint = SettingsTone.TEAL,
                    onClick = onOpenDbf,
                ),
                SettingsEntry.Action(
                    id = "extras_issue_reporter",
                    title = "Report Issue & Diagnostics",
                    summary = "Export logs and open diagnostic issue reporter",
                    iconKey = "bug",
                    iconTint = SettingsTone.ERROR,
                    onClick = onOpenIssueReporter,
                ),
            ),
        )
        return SettingsEntry.SubPage(
            id = "plugin_facet_launcher_extras",
            title = "Ambilight, Remote & Diagnostics",
            summary = "SpatialLamp Ambilight, loopback ADB, DnD & Issue Reporter",
            iconKey = "tune",
            iconTint = SettingsTone.AMBER,
            groups = remoteSection.groups + extrasGroup,
            keywords = placement().keywords,
        )
    }
}
