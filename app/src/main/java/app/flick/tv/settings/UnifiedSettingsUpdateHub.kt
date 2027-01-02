// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import app.flick.tv.BuildConfig
import app.flick.tv.updates.LauncherOtaSettings
import app.flick.tv.updates.UpdatePhase
import app.flick.tv.updates.UpdateState
import de.faserf.common.EcosystemConfigStore
import de.faserf.hamqtt.FleetUpdateOrchestrator
import de.faserf.settingsui.SettingsBadge
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsTone
import de.faserf.updater.UpdateChannel
import de.faserf.updater.UpdatePolicyRules
import de.faserf.updater.UpdatePreferencesStore

/**
 * Compact `Settings -> Updates & About` group routing all update controls, channel switching,
 * fleet apps, Morphe, OS/Play shortcuts, and changelog to the single centralized Update Center.
 */
internal fun buildUnifiedUpdateHubGroups(
    context: Context,
    configStore: EcosystemConfigStore,
    updateState: UpdateState,
    onOpenUpdates: () -> Unit,
    onOpenDocsUrl: (String) -> Unit,
    onOpenCredits: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onMessage: (String) -> Unit,
): List<SettingsCardGroup> {
    val cfg = configStore.current
    val otaSettings = LauncherOtaSettings(context)
    val fleet = FleetUpdateOrchestrator.getOrCreate(context)
    val pendingFleetCount = fleet.allItems.value.count { it.hasUpdate }
    val hasLauncherUpdate = updateState.phase == UpdatePhase.Available || updateState.phase == UpdatePhase.Ready
    val totalPending = pendingFleetCount + if (hasLauncherUpdate) 1 else 0
    val effectiveChannel = if (UpdatePreferencesStore.isPrereleaseVersion(BuildConfig.VERSION_NAME)) {
        UpdateChannel.DEV
    } else {
        otaSettings.channel
    }
    val channelLabel = UpdatePolicyRules.channelLabel(effectiveChannel)

    val updateCenterGroup = SettingsCardGroup(
        id = "updates_center_launcher",
        title = "Update Center",
        entries = listOf(
            SettingsEntry.StatusPill(
                id = "app_version",
                title = de.faserf.common.ProjectIdentityDefaults.DISPLAY_NAME,
                summary = "${BuildConfig.APPLICATION_ID} · ABI ${BuildConfig.TARGET_ABI}${if (BuildConfig.TV_ONLY) " · TV-only" else if (BuildConfig.FULL_FLEET) " · fullFleet" else ""}",
                statusLabel = "v${BuildConfig.VERSION_NAME}",
                tone = if (totalPending > 0) SettingsTone.PRIMARY else SettingsTone.SUCCESS,
            ),
            SettingsEntry.Action(
                id = "open_update_center",
                title = "Open Update Center",
                summary = when {
                    hasLauncherUpdate -> "v${updateState.release?.version.orEmpty()} available · $channelLabel channel · ${cfg.launcherRepo}"
                    pendingFleetCount > 0 -> "$pendingFleetCount app/fleet update(s) pending · $channelLabel channel"
                    else -> "Channel: $channelLabel · Check Launcher, Apps, Morphe, OS & Fleet updates"
                },
                iconKey = "update",
                iconTint = if (totalPending > 0) SettingsTone.PRIMARY else SettingsTone.INFO,
                badge = if (totalPending > 0) {
                    SettingsBadge("$totalPending pending", SettingsTone.PRIMARY)
                } else {
                    SettingsBadge(channelLabel.uppercase(), SettingsTone.INFO)
                },
                onClick = onOpenUpdates,
            ),
        ),
    )

    val aboutGroup = SettingsCardGroup(
        id = "updates_about_meta",
        title = "About & Licenses",
        entries = listOf(
            SettingsEntry.Action(
                id = "open_credits",
                title = "Open-Source Credits & Licenses",
                summary = "View GPL-3.0-only, libmpv, FFmpeg, librespot & shader notices",
                iconKey = "docs",
                onClick = onOpenCredits,
            ),
            SettingsEntry.Action(
                id = "open_docs",
                title = "Ecosystem Documentation",
                summary = "Open repository documentation",
                iconKey = "docs",
                onClick = { onOpenDocsUrl(ProjectLinks.DOCS) },
            ),
        ),
    )

    return listOf(updateCenterGroup, aboutGroup)
}
