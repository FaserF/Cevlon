// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cevlon.tvui

import androidx.compose.ui.graphics.Color
import de.faserf.tvshell.AdaptiveUiMode
import de.faserf.tvshell.CastReceiverConfig
import de.faserf.tvshell.TvOobeStep
import de.faserf.tvshell.TvOperatingMode
import de.faserf.tvui.TvAmbientState
import de.faserf.tvui.TvZeroTouchSetupState

enum class TvHomeLayoutStyle(val id: String, val label: String) {
    GOOGLE_TV_TABS("google_tv_tabs", "Google TV Tabs"),
    CLASSIC_DOCK("classic_dock", "Classic Dock"),
    ;

    companion object {
        fun fromId(raw: String): TvHomeLayoutStyle =
            entries.firstOrNull { it.id.equals(raw, ignoreCase = true) } ?: GOOGLE_TV_TABS
    }
}

enum class TvLauncherTab(val id: String, val label: String) {
    FOR_YOU("start", "Start"),
    MOVIES("movies", "Movies"),
    SERIES("series", "Series"),
    LIVE_TV("live_tv", "Live TV"),
    MUSIC("music", "Music"),
    HOME("home", "Home"),
    HERMES("hermes", "Hermes"),
    STORE("store", "Store"),
}

data class TvWallpaperOption(
    val id: String,
    val title: String,
    val resourcePath: String,
) {
    companion object {
        val BUILT_IN = listOf(
            TvWallpaperOption("alpine-dusk", "Alpine Dusk", "classpath:/wallpapers/flick_alpine_dusk.jpg"),
            TvWallpaperOption("ivory-fold", "Ivory Fold", "classpath:/wallpapers/flick_ivory_fold.jpg"),
            TvWallpaperOption("midnight-ribbon", "Midnight Ribbon", "classpath:/wallpapers/flick_midnight_ribbon.jpg"),
            TvWallpaperOption("ember-arc", "Ember Arc", "classpath:/wallpapers/flick_ember_arc.jpg"),
            TvWallpaperOption("deep-current", "Deep Current", "classpath:/wallpapers/flick_deep_current.jpg"),
            TvWallpaperOption("sunny-block-garden", "Sunny Block Garden", "classpath:/wallpapers/flick_sunny_block_garden.jpg"),
            TvWallpaperOption("twilight-floating-islands", "Twilight Floating Islands", "classpath:/wallpapers/flick_twilight_floating_islands.jpg"),
            TvWallpaperOption("midnight-herbarium", "Midnight Herbarium", "classpath:/wallpapers/flick_midnight_herbarium.jpg"),
            TvWallpaperOption("fern-after-rain", "Fern After Rain", "classpath:/wallpapers/flick_fern_after_rain.jpg"),
            TvWallpaperOption("petal-nocturne", "Petal Nocturne", "classpath:/wallpapers/flick_petal_nocturne.jpg"),
        )

        fun resolve(idOrPath: String): String =
            BUILT_IN.firstOrNull { it.id == idOrPath || it.resourcePath == idOrPath }?.resourcePath
                ?: idOrPath.takeIf { it.startsWith("http") || it.startsWith("classpath:") || it.startsWith("file:") }
                ?: BUILT_IN.first().resourcePath
    }
}

data class TvAppTileModel(
    val id: String,
    val title: String,
    val category: String = "Apps",
    val artworkUrl: String? = null,
    val accentHex: Long = 0xFF1F2B3F,
    val badge: String? = null,
    val isExclusiveLinux: Boolean = false,
) {
    val accentColor: Color get() = Color(accentHex)
}

data class TvMediaItemModel(
    val id: String,
    val title: String,
    val subtitle: String = "",
    val artworkUrl: String? = null,
    val progress: Float = 0f,
    val landscape: Boolean = true,
    val previewStreamUrl: String? = null,
    val trailerUrl: String? = null,
    val resumePositionMs: Long = 0L,
)

data class TvHeroModel(
    val title: String,
    val subtitle: String,
    val backdropUrl: String? = null,
    val primaryLabel: String = "Start",
    val secondaryLabel: String = "Store",
    val previewStreamUrl: String? = null,
    val trailerUrl: String? = null,
    val resumePositionMs: Long = 0L,
)

data class TvHaTileModel(
    val entityId: String,
    val name: String,
    val stateLabel: String,
    val isActive: Boolean = false,
)

data class TvNotificationModel(
    val id: String,
    val title: String,
    val body: String,
    val source: String = "System",
)

data class TvStoreEntryModel(
    val id: String,
    val title: String,
    val description: String,
    val kind: String,
    val installed: Boolean = false,
)

data class TvDrawerState(
    val selectedTab: TvLauncherTab = TvLauncherTab.FOR_YOU,
    val showSettings: Boolean = false,
    val settingsSection: String = "root",
    val showNotifications: Boolean = false,
    val showAllApps: Boolean = false,
    val showProfiles: Boolean = false,
    val showOobe: Boolean = false,
    val oobeStep: TvOobeStep = TvOobeStep.PAIRING_REMOTE,
)

data class TvSystemSettingsSnapshot(
    val layoutStyle: TvHomeLayoutStyle = TvHomeLayoutStyle.GOOGLE_TV_TABS,
    val wallpaperId: String = "alpine-dusk",
    val tvInlinePreviewEnabled: Boolean = false,
    val tvInlinePreviewDwellMode: String = "normal",
    val tvInlinePreviewMaxHeight: Int = 720,
    val language: String = "en",
    val clock24: Boolean = true,
    val showWeather: Boolean = true,
    val weatherTempC: Int? = null,
    val weatherLabel: String = "",
    val profileName: String = "Home",
    val uiMode: AdaptiveUiMode = AdaptiveUiMode.AUTO,
    val operatingMode: TvOperatingMode = TvOperatingMode.FULL_TV,
    val castReceivers: CastReceiverConfig = CastReceiverConfig(),
    val haConnected: Boolean = false,
    val haSummary: String = "Not connected",
    val hubConnected: Boolean = false,
    val cecStatus: String = "Software bridge",
    val idleSleepMinutes: Int = 5,
    val appVersion: String = "1.6.2",
    val platformLabel: String = "Cevlon TV OS",
    val companionPort: Int = 8765,
    val updateSummary: String = "Up to date",
    val canSwitchToDesktop: Boolean = true,
    val isIdlePaused: Boolean = false,
)

data class CevlonTvUiState(
    val hero: TvHeroModel = TvHeroModel(
        title = "Cevlon TV",
        subtitle = "Unified Media, Music, Home Assistant & Plugins across every screen.",
    ),
    val dockApps: List<TvAppTileModel> = emptyList(),
    val allApps: List<TvAppTileModel> = emptyList(),
    val continueWatching: List<TvMediaItemModel> = emptyList(),
    val recommendations: List<TvMediaItemModel> = emptyList(),
    val musicRow: List<TvMediaItemModel> = emptyList(),
    val haEntities: List<TvHaTileModel> = emptyList(),
    val notifications: List<TvNotificationModel> = emptyList(),
    val storeEntries: List<TvStoreEntryModel> = emptyList(),
    val exclusiveAppsEnabled: Map<String, Boolean> = emptyMap(),
    val settings: TvSystemSettingsSnapshot = TvSystemSettingsSnapshot(),
    val visibleTabs: List<TvLauncherTab> = TvLauncherTab.entries,
    val statusToast: String? = null,
    val isPlaybackActive: Boolean = false,
    val ambient: TvAmbientState = TvAmbientState(),
    val qrSetup: TvZeroTouchSetupState = TvZeroTouchSetupState(),
)
