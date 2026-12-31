// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.flick.tv.home.DreamNowPlayingPublisherEffect
import app.flick.tv.home.LauncherTab
import app.flick.tv.home.OmniRouteSyncEffect
import app.flick.tv.settings.NavigationSound
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.designsystem.media.NowPlayingEnvelope
import de.faserf.ecosystem.platform.Android18PlatformCompat
import de.faserf.feature.pixelai.LauncherAppFunctionsBridge

@Composable
internal fun MainActivityLocusAndSyncEffects(
    activity: ComponentActivity,
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    ecoOverlay: EcosystemOverlay,
    selectedTab: LauncherTab,
    onSelectTab: (LauncherTab) -> Unit,
    musicEnabled: Boolean,
    isPhoneDevice: Boolean,
    isTvIdle: Boolean,
    playbackReady: Boolean,
    isPlayingMediaOnTv: Boolean,
    activeEnvelope: NowPlayingEnvelope,
    navigationSound: NavigationSound,
    sounds: app.flick.tv.platform.NavigationSounds,
    wallpapers: app.flick.tv.wallpaper.WallpaperRepository,
    updateController: app.flick.tv.updates.UpdateController,
) {
    val reqTab by ecosystem.requestedTab.collectAsStateWithLifecycle()
    LaunchedEffect(reqTab) { reqTab?.let { onSelectTab(it); ecosystem.clearRequestedTab() } }
    LaunchedEffect(
        ecoCfg.modularNav, musicEnabled, ecoCfg.tvHomeTabEnabled,
        ecoCfg.tvHermesTabEnabled, ecoCfg.agyPluginEnabled, ecoCfg.tvWidgetsTabEnabled,
    ) {
        val hidden = when (selectedTab) {
            LauncherTab.ForYou -> false
            LauncherTab.Movies -> !ecoCfg.modularNav.moviesTabEnabled
            LauncherTab.Series -> !ecoCfg.modularNav.seriesTabEnabled
            LauncherTab.Collections -> !ecoCfg.modularNav.collectionsTabEnabled
            LauncherTab.Seerr -> !ecoCfg.modularNav.seerrTabEnabled
            LauncherTab.LiveTv -> !ecoCfg.modularNav.liveTvTabEnabled
            LauncherTab.Music -> !musicEnabled
            LauncherTab.HomeAssistant -> !ecoCfg.tvHomeTabEnabled
            LauncherTab.Hermes -> !ecoCfg.tvHermesTabEnabled
            LauncherTab.Agents -> !ecoCfg.agyPluginEnabled
            LauncherTab.Widgets -> !ecoCfg.tvWidgetsTabEnabled
        }
        if (hidden) onSelectTab(LauncherTab.ForYou)
    }
    LaunchedEffect(isTvIdle) { wallpapers.setIdle(isTvIdle) }
    if (playbackReady) {
        PlaybackAmbilightAndDreamBridge(ecosystem = ecosystem, ecoCfg = ecoCfg, activeEnvelope = activeEnvelope)
    }
    OmniRouteSyncEffect(ecoCfg = ecoCfg)
    app.flick.tv.updates.LauncherStartupLifecycleEffect(
        activity = activity,
        ecosystem = ecosystem,
        ecoCfg = ecoCfg,
        ecoOverlay = ecoOverlay,
        updateController = updateController,
        isPlayingMediaOnTv = isPlayingMediaOnTv,
    )
    var previousSound by remember { mutableStateOf(navigationSound) }
    LaunchedEffect(navigationSound) {
        activity.window.decorView.isSoundEffectsEnabled = navigationSound != NavigationSound.Off
        if (previousSound != navigationSound) {
            previousSound = navigationSound
            sounds.play(navigationSound, preview = true)
        }
    }
    var didAutoOpenPhoneHub by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(isPhoneDevice) {
        if (isPhoneDevice && !didAutoOpenPhoneHub && ecoOverlay == EcosystemOverlay.None &&
            activity.intent?.getBooleanExtra("open_smart_home_hub", false) == true
        ) {
            didAutoOpenPhoneHub = true
            ecosystem.openOverlay(EcosystemOverlay.LauncherThreeWay)
        }
    }
    LaunchedEffect(
        ecoCfg.mediaHubUrl, ecoCfg.mediaHubToken, ecoCfg.jellyfinUrl,
        ecoCfg.jellyfinApiKey, ecoCfg.seerrUrl, ecoCfg.seerrApiKey,
    ) {
        if (ecoCfg.mediaHubUrl.isNotBlank() || ecoCfg.jellyfinUrl.isNotBlank() || ecoCfg.seerrUrl.isNotBlank()) {
            if (!isPhoneDevice) {
                kotlinx.coroutines.delay(2_500L)
                app.flick.tv.platform.TvLowRamInteractionGuard.awaitIdleWindow(activity, 1_500L)
            }
            ecosystem.syncCinemaVault()
        }
    }
    LaunchedEffect(ecoOverlay, selectedTab) {
        val locus = when (ecoOverlay) {
            is EcosystemOverlay.Media, EcosystemOverlay.Music, is EcosystemOverlay.Cinema -> "locus:media"
            EcosystemOverlay.TvRemote -> "locus:tv_remote"
            is EcosystemOverlay.PcRemote -> "locus:pc_remote"
            EcosystemOverlay.HermesAgent, is EcosystemOverlay.Agents -> "locus:hermes"
            is EcosystemOverlay.AiNotificationHub -> "locus:ai_digest"
            is EcosystemOverlay.GoogleHome -> "locus:smarthome"
            EcosystemOverlay.None -> when (selectedTab) {
                LauncherTab.HomeAssistant -> "locus:smarthome"
                LauncherTab.Hermes -> "locus:hermes"
                LauncherTab.Music, LauncherTab.Movies, LauncherTab.Series, LauncherTab.LiveTv -> "locus:media"
                else -> "locus:home"
            }
            else -> "locus:overlay"
        }
        LauncherAppFunctionsBridge.setLocusContext(activity, locus)
        if (isPhoneDevice) Android18PlatformCompat.requestHighRefreshSpringBurst(activity.window?.decorView)
    }
    LaunchedEffect(ecoCfg.launcherSoundscapesEnabled, ecoCfg.launcherSoundscapeProfile, ecoCfg.launcherSoundscapeVolumePct) {
        app.flick.tv.ui.components.LauncherSoundscapeHost.syncFromConfig(activity, ecoCfg)
    }
}

@Composable
private fun PlaybackAmbilightAndDreamBridge(
    ecosystem: FaserfEcosystemHost,
    ecoCfg: FaserfRuntimeConfig,
    activeEnvelope: NowPlayingEnvelope,
) {
    val playerUi by ecosystem.playbackController.uiState.collectAsStateWithLifecycle()
    app.flick.tv.ambilight.UnifiedCoverAmbilightEffect(
        enabled = ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubCoverAmbilightEnabled,
        envelope = activeEnvelope,
        musicUi = playerUi,
        ambilight = ecosystem.ambilight,
    )
    DreamNowPlayingPublisherEffect(
        ecoCfg.mediaHubNativeEnabled && ecoCfg.mediaHubScreensaverLyricsEnabled,
        playerUi,
        ecosystem.playbackController,
    )
}
