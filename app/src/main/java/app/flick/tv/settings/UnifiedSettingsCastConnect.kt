// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import de.faserf.common.EcosystemConfigStore
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/**
 * Builds the Cast & YouTube TV Remote Pairing card group using `de.faserf:settings-ui` DSL:
 * - Official YouTube 12-digit TV Link Code pairing (SmartTube-style, persistent across reboots),
 * - Per-protocol target Virtual App routing (YouTube, Spotify, DLNA, Shorts),
 * - Configurable return-to-Ambient policy & Android 15–17 System Output Switcher (`MediaRouter2`).
 */
internal fun buildCastConnectCardGroups(
    context: Context,
    configStore: EcosystemConfigStore,
    visibleOn: Set<SettingsFormFactor>,
    onMessage: (String) -> Unit,
    youtubeCodeProvider: () -> String = { "" },
    youtubePairedClientsProvider: () -> List<String> = { emptyList() },
    onRefreshYoutubeCode: () -> String? = { null },
    onResetYoutubePairing: () -> String? = { null },
): List<SettingsCardGroup> {
    val cfg = configStore.current.castOnly
    val code = youtubeCodeProvider().ifBlank { "Starting…" }
    val paired = youtubePairedClientsProvider()
    return listOf(
        SettingsCardGroup(
            id = "yt_tv_pairing_group",
            title = "Official YouTube App Remote Pairing",
            entries = listOf(
                SettingsEntry.Action(
                    id = "yt_link_code",
                    title = "Link with TV Code: $code",
                    summary = "In official YouTube app → Settings → Watch on TV → Enter TV code (tap to refresh).",
                    iconKey = "cast",
                    iconTint = SettingsTone.INFO,
                    visibleOn = visibleOn,
                    onClick = {
                        val next = onRefreshYoutubeCode()
                        onMessage(if (!next.isNullOrBlank()) "YouTube TV Code: $next" else "Unable to refresh YouTube code")
                    },
                ),
                SettingsEntry.Action(
                    id = "yt_unlink_clients",
                    title = "Unlink All Paired YouTube Phones",
                    summary = if (paired.isEmpty()) "No YouTube phones paired yet" else "Paired: ${paired.joinToString(", ")}",
                    iconKey = "security",
                    iconTint = SettingsTone.AMBER,
                    visibleOn = visibleOn,
                    onClick = {
                        val next = onResetYoutubePairing()
                        onMessage(if (!next.isNullOrBlank()) "Unlinked. New code: $next" else "All YouTube phones unlinked")
                    },
                ),
                SettingsEntry.Toggle(
                    id = "yt_code_ambient",
                    title = "Show YouTube TV Code on Ambient",
                    summary = "Display discreet Link-with-TV-Code hint on the Cast-Only screensaver.",
                    checked = cfg.showYoutubePairingCodeOnAmbient,
                    visibleOn = visibleOn,
                    onCheckedChange = { enabled ->
                        configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(showYoutubePairingCodeOnAmbient = enabled)) }
                    },
                ),
            ),
        ),
        SettingsCardGroup(
            id = "cast_virtual_app_routing_group",
            title = "Native Virtual App Routing & Modern Cast",
            entries = listOf(
                cycleTargetEntry("yt_target_app", "YouTube Lounge Target", cfg.youtubeTargetApp, listOf("video_hub", "cinema", "external"), visibleOn) { v ->
                    configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(youtubeTargetApp = v)) }
                    onMessage("YouTube target: $v")
                },
                cycleTargetEntry("spotify_target_app", "Spotify Connect Target", cfg.spotifyTargetApp, listOf("music_hub", "external"), visibleOn) { v ->
                    configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(spotifyTargetApp = v)) }
                    onMessage("Spotify target: $v")
                },
                cycleTargetEntry("dlna_target_app", "DLNA DMR Target", cfg.dlnaTargetApp, listOf("auto", "cinema", "music_hub", "video_hub"), visibleOn) { v ->
                    configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(dlnaTargetApp = v)) }
                    onMessage("DLNA target: $v")
                },
                cycleTargetEntry("shorts_target_app", "YouTube Shorts Target", cfg.shortsTargetApp, listOf("shorts_hub", "video_hub"), visibleOn) { v ->
                    configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(shortsTargetApp = v)) }
                    onMessage("Shorts target: $v")
                },
                SettingsEntry.Toggle(
                    id = "mr2_output_switcher",
                    title = "System Output Switcher (MediaRouter2)",
                    summary = "Publish Cevlon receivers to Android 15–17 Output Switcher.",
                    checked = cfg.mediaRouter2OutputSwitcherEnabled,
                    visibleOn = visibleOn,
                    onCheckedChange = { enabled ->
                        configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(mediaRouter2OutputSwitcherEnabled = enabled)) }
                        app.flick.tv.cast.CevlonMediaRoute2Bridge.updateRouteListingPreference(context, enabled)
                        app.flick.tv.cast.CevlonMediaRoute2Bridge.refreshRoutes()
                    },
                ),
                SettingsEntry.Toggle(
                    id = "hw_vol_remote",
                    title = "Hardware Volume Keys Control Remote",
                    summary = "Steer active TV/PC receiver volume directly with volume buttons.",
                    checked = cfg.hardwareVolumeRemoteControlEnabled,
                    visibleOn = visibleOn,
                    onCheckedChange = { enabled ->
                        configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(hardwareVolumeRemoteControlEnabled = enabled)) }
                    },
                ),
                SettingsEntry.Toggle(
                    id = "live_connect_mirror",
                    title = "Live Connect Mirror in Virtual App",
                    summary = "Steer remote playback straight inside Music/Video Hub.",
                    checked = cfg.liveConnectMirrorEnabled,
                    visibleOn = visibleOn,
                    onCheckedChange = { enabled ->
                        configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(liveConnectMirrorEnabled = enabled)) }
                    },
                ),
                SettingsEntry.Toggle(
                    id = "auto_wake_cast",
                    title = "Auto-Wake & Bring to Front on Cast",
                    summary = "Open the target Virtual App automatically when a cast arrives.",
                    checked = cfg.autoWakeOnCast,
                    visibleOn = visibleOn,
                    onCheckedChange = { enabled ->
                        configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(autoWakeOnCast = enabled)) }
                    },
                ),
                SettingsEntry.Toggle(
                    id = "return_in_full_tv",
                    title = "Return to Home in Full TV Mode",
                    summary = "Off = stay inside the launched Virtual App when stopped or paused.",
                    checked = cfg.returnInFullTvMode,
                    visibleOn = visibleOn,
                    onCheckedChange = { enabled ->
                        configStore.update { cur -> cur.copy(castOnly = cur.castOnly.copy(returnInFullTvMode = enabled)) }
                    },
                ),
            ),
        ),
    )
}

private fun cycleTargetEntry(
    id: String,
    title: String,
    current: String,
    options: List<String>,
    visibleOn: Set<SettingsFormFactor>,
    onSelect: (String) -> Unit,
): SettingsEntry.Action = SettingsEntry.Action(
    id = id,
    title = title,
    summary = "Current: $current (tap to cycle)",
    iconKey = "apps",
    iconTint = SettingsTone.TEAL,
    visibleOn = visibleOn,
    onClick = {
        val next = options[(options.indexOf(current).coerceAtLeast(0) + 1) % options.size]
        onSelect(next)
    },
)
