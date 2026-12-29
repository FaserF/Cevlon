// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.cast

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvui.LocalTvPlatformBridge
import de.faserf.tvui.TvAmbientPill
import de.faserf.tvui.TvAmbientScreensaver
import de.faserf.tvui.TvAmbientState
import de.faserf.tvui.TvPlatformBridge

/**
 * Fullscreen Chromecast-style Ambient overlay shown on Android TV when `cast_only_mode` is enabled
 * and no cast/media playback is active. Renders the exact same `TvAmbientScreensaver` composable
 * from `repo-template/shared/tv-ui-core` as Linux TV OS and the HA Add-on HDMI session.
 */
@Composable
fun TvCastOnlyHostOverlay(
    config: FaserfRuntimeConfig,
    isMediaPlaying: Boolean,
    mediaTitle: String = "",
    mediaArtist: String = "",
    mediaArtworkUrl: String? = null,
    backdropUrl: String? = null,
    weatherTempC: Int? = null,
    weatherLabel: String = "",
    companionHintUrl: String = "",
    subtlePills: List<TvAmbientPill> = emptyList(),
    onRequestSettings: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val receivers = remember(config.castOnly) {
        CastReceiverConfig(
            castOnlyMode = config.castOnly.castOnlyMode,
            spotifyConnectEnabled = config.castOnly.spotifyConnectEnabled,
            youtubeLoungeEnabled = config.castOnly.youtubeLoungeEnabled,
            dlnaDmrEnabled = config.castOnly.dlnaDmrEnabled,
            airplayEnabled = config.castOnly.airplayEnabled,
            screenMirrorEnabled = config.castOnly.screenMirrorEnabled,
        )
    }
    val platformBridge = remember { object : TvPlatformBridge {} }
    val activeCastHost = AndroidExternalCastHost.activeInstance
    val ytCodeFlow = activeCastHost?.youtubePairingCode
    val ytCode = if (ytCodeFlow != null) ytCodeFlow.collectAsState().value else ""
    val mergedPills = buildList {
        addAll(subtlePills)
        if (config.castOnly.showYoutubePairingCodeOnAmbient && ytCode.isNotBlank()) {
            add(TvAmbientPill(id = "yt_code", label = "YT Code: $ytCode"))
        }
    }.take(3)
    val ambientState = TvAmbientState(
        deviceName = config.deviceName.ifBlank { "Android TV" },
        backdropUrl = backdropUrl,
        mediaArtworkUrl = mediaArtworkUrl,
        mediaTitle = mediaTitle,
        mediaArtist = mediaArtist,
        isMediaPlaying = isMediaPlaying,
        weatherTempC = weatherTempC,
        weatherLabel = weatherLabel,
        language = config.appLanguage.ifBlank { "en" },
        companionHintUrl = companionHintUrl,
        activeReceivers = receivers.activeProtocolLabels(),
        subtlePills = mergedPills,
        showExitHint = true,
    )
    CompositionLocalProvider(LocalTvPlatformBridge provides platformBridge) {
        TvAmbientScreensaver(
            state = ambientState,
            onRequestExitCastOnly = onRequestSettings,
            modifier = modifier.fillMaxSize(),
        )
    }
}
