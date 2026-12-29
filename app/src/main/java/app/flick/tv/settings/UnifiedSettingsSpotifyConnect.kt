// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.settings

import android.content.Context
import de.faserf.mediahub.cast.SpotifyConnectReceiverManager
import de.faserf.settingsui.SettingsCardGroup
import de.faserf.settingsui.SettingsEntry
import de.faserf.settingsui.SettingsFormFactor
import de.faserf.settingsui.SettingsTone

/**
 * Unified Settings entry for the embedded on-device Spotify Connect receiver (`librespot-java`).
 */
internal fun buildSpotifyConnectSubPage(
    context: Context,
    onMessage: (String) -> Unit,
    visibleOn: Set<SettingsFormFactor> = setOf(SettingsFormFactor.TV, SettingsFormFactor.PHONE),
): SettingsEntry.SubPage {
    val mgr = SpotifyConnectReceiverManager.get(context)
    val ecoStore = de.faserf.common.EcosystemConfigStore.get(context)
    val castOnly = ecoStore.current.castOnly
    val st = mgr.state.value
    val summary = when {
        !st.enabled -> "Disabled · Turn on to appear in Spotify Connect picker"
        st.lastError.isNotBlank() -> "Error: ${st.lastError.take(60)}"
        st.connectedUser.isNotBlank() -> "Connected · ${st.connectedUser} · ${st.deviceName}"
        st.running -> "Ready on network · '${st.deviceName}' (${st.deviceType})"
        else -> "Starting · '${st.deviceName}'"
    }
    return SettingsEntry.SubPage(
        id = "sub_spotify_connect",
        title = "Cast & Receivers",
        summary = if (castOnly.castOnlyMode) "Cast-Only Ambient active · $summary" else summary,
        iconKey = "apps",
        iconTint = SettingsTone.TEAL,
        visibleOn = visibleOn,
        keywords = listOf("spotify", "connect", "librespot", "zeroconf", "cast", "audio", "speaker", "ambient", "dlna", "youtube"),
        groups = listOf(
            SettingsCardGroup(
                id = "cast_only_receivers_group",
                title = "Cast-Only Mode & Multi-Protocol Receivers",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "cast_only_mode",
                        title = "Cast-Only Mode (Chromecast Ambient)",
                        summary = "Opt-in permanent Ambient screensaver with discreet phone-control hint; auto-plays incoming casts.",
                        checked = castOnly.castOnlyMode,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            ecoStore.update { it.copy(castOnly = it.castOnly.copy(castOnlyMode = enabled)) }
                            onMessage("Cast-Only Mode ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "enable_youtube_lounge",
                        title = "YouTube Lounge / DIAL Receiver",
                        summary = "Advertise this TV to the official YouTube mobile app Cast menu.",
                        checked = castOnly.youtubeLoungeEnabled,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            ecoStore.update { it.copy(castOnly = it.castOnly.copy(youtubeLoungeEnabled = enabled)) }
                            onMessage("YouTube Lounge ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "enable_dlna_dmr",
                        title = "DLNA MediaRenderer (DMR)",
                        summary = "Accept playback from UPnP / DLNA casting apps on your LAN.",
                        checked = castOnly.dlnaDmrEnabled,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            ecoStore.update { it.copy(castOnly = it.castOnly.copy(dlnaDmrEnabled = enabled)) }
                            onMessage("DLNA DMR ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                    SettingsEntry.Toggle(
                        id = "enable_screen_mirror",
                        title = "Screen & Audio Mirror (/ws/cast)",
                        summary = "Receive phone screen and internal audio streams from the Quick Settings tile.",
                        checked = castOnly.screenMirrorEnabled,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            ecoStore.update { it.copy(castOnly = it.castOnly.copy(screenMirrorEnabled = enabled)) }
                            onMessage("Screen Mirror ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                ),
            ),
            SettingsCardGroup(
                id = "spotify_connect_group",
                title = "On-Device Spotify Connect (librespot)",
                entries = listOf(
                    SettingsEntry.Toggle(
                        id = "spotify_connect_enabled",
                        title = "Enable Spotify Connect Receiver",
                        summary = "Advertises this device directly via Zeroconf — no standalone Spotify app or server required.",
                        checked = st.enabled,
                        visibleOn = visibleOn,
                        onCheckedChange = { enabled ->
                            mgr.setEnabled(enabled)
                            onMessage("Spotify Connect ${if (enabled) "enabled" else "disabled"}")
                        },
                    ),
                    SettingsEntry.Action(
                        id = "spotify_connect_disconnect",
                        title = "Disconnect & Clear Cached Session",
                        summary = if (st.connectedUser.isNotBlank()) "Signed in as ${st.connectedUser}" else "No active Spotify session cached",
                        iconKey = "security",
                        iconTint = SettingsTone.AMBER,
                        visibleOn = visibleOn,
                        onClick = {
                            mgr.disconnectSession()
                            onMessage("Spotify Connect session cleared")
                        },
                    ),
                ),
            ),
        ) + buildCastConnectCardGroups(
            context = context,
            configStore = ecoStore,
            visibleOn = visibleOn,
            onMessage = onMessage,
            youtubeCodeProvider = { app.flick.tv.cast.AndroidExternalCastHost.activeInstance?.youtubePairingCode?.value.orEmpty() },
            youtubePairedClientsProvider = { app.flick.tv.cast.AndroidExternalCastHost.activeInstance?.pairedYoutubeClients?.value.orEmpty() },
            onRefreshYoutubeCode = { app.flick.tv.cast.AndroidExternalCastHost.activeInstance?.refreshYoutubePairingCode() },
            onResetYoutubePairing = { app.flick.tv.cast.AndroidExternalCastHost.activeInstance?.resetYoutubePairing() },
        ),
    )
}
