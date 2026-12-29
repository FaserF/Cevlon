// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Equalizer
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import coil.request.ImageRequest
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.common.M3ExpressiveTokens
import de.faserf.common.MusicRecItem
import de.faserf.common.MusicRecShelf
import de.faserf.common.SmartMusicDiscovery
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfPillActionOrb
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.stage.FaserfMediaVisualLook
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MediaLookMode
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.refreshCastDevices
import de.faserf.mediahub.controller.refreshExtensions
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.restoreLastQueueIfIdle
import de.faserf.mediahub.controller.refreshTogetherRooms
import de.faserf.mediahub.controller.startTunedRadio
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.setAmoledBlack
import de.faserf.mediahub.ui.MusicArtistDetail
import de.faserf.mediahub.ui.MusicArtistDetailView
import de.faserf.mediahub.ui.MusicCollectionDetail
import de.faserf.mediahub.ui.MusicCollectionDetailView
import kotlinx.coroutines.launch
import java.util.Calendar

private enum class MusicTvHubTab(val id: String, val label: String) {
    HOME("home", "Home"),
    SAMPLES("samples", "Samples"),
    LIBRARY("library", "Library"),
    RADIO("radio", "Radio & Pods"),
    STUDIO("studio", "Studio"),
    ACCOUNTS("accounts", "Accounts"),
    SEARCH("search", "Search"),
}

/**
 * Unified 10-ft `Music` TV Virtual App built on `FaserfMediaShell` vNext:
 * - Single floating liquid-glass pill bar (`Home`, `Library`, `Radio`, `Studio` + detached `Search` orb)
 * - Compact Source selector pill & `Immersive` / `Classic Dark` look toggle (zero stacked headers)
 * - Floating mini-player pill opening `TvNowPlayingScreen` (waveform + karaoke lyrics + OLED blackout)
 * - Full Album / Playlist / Artist detail navigation stack
 */
@Composable
fun MusicAudioTvScreen(
    controller: FaserfPlaybackController,
    onBackHome: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onOpenAdminWeb: () -> Unit = onBackHome,
    onOpenQrLogin: () -> Unit = {},
    configStore: EcosystemConfigStore? = null,
    @Suppress("UNUSED_PARAMETER")
    onOpenSpotify: (String) -> Unit = {},
    initialAiMood: String = "",
    onAiMoodConsumed: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER")
    topContentInset: Dp = 0.dp,
) {
    val ui by controller.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val cfgState by (configStore?.state ?: remember { kotlinx.coroutines.flow.MutableStateFlow(FaserfRuntimeConfig()) }).collectAsStateWithLifecycle()
    val cfg = cfgState

    var activeTab by remember { mutableStateOf(MusicTvHubTab.HOME) }
    var showFullNowPlaying by remember { mutableStateOf(false) }
    var showCastPicker by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var activeCollection by remember { mutableStateOf<MusicCollectionDetail?>(null) }
    var activeArtist by remember { mutableStateOf<MusicArtistDetail?>(null) }
    val entryFocus = remember { FocusRequester() }

    var discovery by remember { mutableStateOf<SmartMusicDiscovery?>(null) }
    var aiPlaylistShelf by remember { mutableStateOf<MusicRecShelf?>(null) }
    var focusedRec by remember { mutableStateOf<MusicRecItem?>(null) }
    var activeMood by remember {
        mutableStateOf(SmartMusicRecommendationEngine.moodForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY)))
    }
    var isGeneratingMood by remember { mutableStateOf(false) }
    var heroStatus by remember { mutableStateOf("") }
    var linkedAccountCount by remember { mutableStateOf<Int?>(null) }

    LaunchedEffect(configStore) {
        if (configStore != null) {
            linkedAccountCount = de.faserf.mediahub.accounts.HubAccountsClient(configStore).fetchStatus().takeIf { it.ok }?.connectedCount
        }
    }

    val visualLook = if (ui.amoledBlack) {
        FaserfMediaVisualLook.CLASSIC_DARK
    } else {
        FaserfMediaVisualLook.IMMERSIVE
    }

    fun triggerMoodMix(mood: String) {
        val clean = mood.trim().ifBlank { activeMood }
        activeMood = clean
        isGeneratingMood = true
        heroStatus = "Mixing $clean…"
        scope.launch {
            val shelf = SmartMusicRecommendationEngine.generateAiPlaylist(cfg, clean)
            aiPlaylistShelf = shelf
            shelf.items.firstOrNull()?.let { focusedRec = it }
            heroStatus = "${shelf.items.size} tracks ready"
            isGeneratingMood = false
        }
    }

    fun searchNativeItem(item: MusicRecItem) {
        val query = item.spotifyQuery.ifBlank { "${item.artist} ${item.title}" }.trim()
        controller.searchCatalog(query, ui.activeProviderFilter)
        activeTab = MusicTvHubTab.SEARCH
        heroStatus = "Searching: ${item.title}"
    }

    fun playRecItem(item: MusicRecItem, shelfItems: List<MusicRecItem> = emptyList()) {
        fun MusicRecItem.toTrack(): PlaybackTrack = PlaybackTrack(
            id = id,
            uri = streamUrl,
            title = title,
            artist = artist,
            album = album,
            artworkUrl = artworkUrl,
            durationMs = 0L,
            source = source.ifBlank { "ai" },
        )
        val track = item.toTrack()
        val queue = shelfItems.takeIf { it.isNotEmpty() }?.map { it.toTrack() } ?: listOf(track)
        controller.playTrack(track, queue)
        showFullNowPlaying = true
    }

    LaunchedEffect(ui.libraryTracks.size, ui.serverMusic.tracks.size) {
        controller.restoreLastQueueIfIdle()
    }
    LaunchedEffect(Unit) {
        runCatching { entryFocus.requestFocus() }
        launch {
            val rec = SmartMusicRecommendationEngine.fetchRecommendations(cfg, mood = initialAiMood)
            discovery = rec
            if (focusedRec == null) {
                focusedRec = rec.hero ?: rec.shelves.firstOrNull()?.items?.firstOrNull()
            }
        }
        controller.connect()
        controller.refreshHomeAndLibrary()
        controller.refreshCastDevices()
    }
    LaunchedEffect(initialAiMood) {
        if (initialAiMood.isNotBlank()) {
            activeTab = MusicTvHubTab.HOME
            triggerMoodMix(initialAiMood)
            onAiMoodConsumed()
        }
    }
    LaunchedEffect(activeTab) {
        when (activeTab) {
            MusicTvHubTab.RADIO -> if (ui.radioStations.isEmpty()) controller.refreshRadioTop()
            MusicTvHubTab.LIBRARY -> {
                controller.refreshLocalAudio()
                controller.refreshServerMusic()
            }
            MusicTvHubTab.STUDIO -> {
                controller.refreshExtensions()
                controller.refreshTogetherRooms()
                controller.refreshCastDevices()
            }
            else -> Unit
        }
    }
    LaunchedEffect(onBindFocusAction, showFullNowPlaying) {
        if (!showFullNowPlaying) onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    val hasSubScreen = showFullNowPlaying || activeArtist != null || activeCollection != null
    val backState = rememberPredictiveBackScrubState(enabled = showCastPicker || showToolsSheet || hasSubScreen || activeTab != MusicTvHubTab.HOME) {
        when {
            showCastPicker -> showCastPicker = false
            showToolsSheet -> showToolsSheet = false
            showFullNowPlaying -> showFullNowPlaying = false
            activeArtist != null -> activeArtist = null
            activeCollection != null -> activeCollection = null
            activeTab != MusicTvHubTab.HOME -> activeTab = MusicTvHubTab.HOME
        }
    }

    val musicAccent = M3ExpressiveTokens.AccentPositive
    val sources = remember {
        MusicProviderFilter.entries.map { f ->
            MediaSourceOption(
                id = f.name,
                label = f.shortLabel,
                accentColor = when (f) {
                    MusicProviderFilter.SPOTIFY -> Color(0xFF22C55E)
                    MusicProviderFilter.YOUTUBE_MUSIC -> Color(0xFFEF4444)
                    MusicProviderFilter.SOUNDCLOUD -> Color(0xFFF97316)
                    MusicProviderFilter.JELLYFIN_EMBY -> Color(0xFFA855F7)
                    else -> musicAccent
                },
            )
        }
    }
    val pillTabs = listOf(
        FaserfVirtualTab(MusicTvHubTab.HOME.id, MusicTvHubTab.HOME.label, Icons.Rounded.Explore),
        FaserfVirtualTab(MusicTvHubTab.SAMPLES.id, MusicTvHubTab.SAMPLES.label, Icons.Rounded.PlayArrow),
        FaserfVirtualTab(MusicTvHubTab.LIBRARY.id, MusicTvHubTab.LIBRARY.label, Icons.Rounded.LibraryMusic),
        FaserfVirtualTab(MusicTvHubTab.RADIO.id, MusicTvHubTab.RADIO.label, Icons.Rounded.Radio),
        FaserfVirtualTab(MusicTvHubTab.STUDIO.id, MusicTvHubTab.STUDIO.label, Icons.Rounded.Equalizer),
        FaserfVirtualTab(MusicTvHubTab.ACCOUNTS.id, MusicTvHubTab.ACCOUNTS.label, Icons.Rounded.Key),
    )

    val ctx = LocalContext.current
    val backdropUrl = focusedRec?.artworkUrl ?: ui.track?.artworkUrl
    val tvMusicRoot: @Composable () -> Unit = {
    FaserfGlassAmbientStage(
        backdropContent = if (!backdropUrl.isNullOrBlank()) {
            {
                AsyncImage(
                    model = remember(backdropUrl, ctx) {
                        ImageRequest.Builder(ctx).data(backdropUrl).size(1280, 720).allowHardware(true).build()
                    },
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            }
        } else null,
        accentPrimary = ui.palette.vibrant,
        look = visualLook,
    ) {
        FaserfMediaShell(
            title = stringResource(R.string.media_music_audio),
            accentColor = musicAccent,
            isTv = true,
            onBack = onBackHome,
            tabs = pillTabs,
            selectedTabId = activeTab.id,
            onSelectTab = { id ->
                activeTab = MusicTvHubTab.entries.firstOrNull { it.id == id } ?: MusicTvHubTab.HOME
            },
            sources = sources,
            selectedSourceId = ui.activeProviderFilter.name,
            onSelectSource = { id ->
                val filter = MusicProviderFilter.entries.firstOrNull { it.name == id } ?: MusicProviderFilter.ALL
                controller.setProviderFilter(filter)
            },
            sourceSheetTitle = "Music Source",
            trailingActionOrb = FaserfPillActionOrb(
                icon = Icons.Rounded.Search,
                contentDescription = "Search music",
                selected = activeTab == MusicTvHubTab.SEARCH,
                onClick = { activeTab = MusicTvHubTab.SEARCH },
            ),
            actions = {
                ActionChip(label = "Tools", selected = showToolsSheet) { showToolsSheet = true }
                ActionChip(
                    label = if (visualLook == FaserfMediaVisualLook.IMMERSIVE) "Immersive" else "Dark",
                    selected = visualLook == FaserfMediaVisualLook.IMMERSIVE,
                ) {
                    controller.setAmoledBlack(!ui.amoledBlack)
                }
                IconButton(
                    onClick = { showCastPicker = true },
                    modifier = Modifier.size(44.dp).faserfFocus(CircleShape, accent = musicAccent),
                ) {
                    Icon(Icons.Rounded.Cast, "Cast Queue", tint = Color.White)
                }
            },
            miniPlayerSlot = if (ui.track != null) {
                {
                    TvFloatingMiniPlayerPill(
                        track = ui.track,
                        isPlaying = ui.isPlaying,
                        onOpen = { showFullNowPlaying = true },
                        onTogglePlay = controller::togglePlayPause,
                    )
                }
            } else null,
        ) {
            Box(modifier = Modifier.fillMaxSize().padding(horizontal = 36.dp).focusRequester(entryFocus)) {
                when (activeTab) {
                    MusicTvHubTab.HOME, MusicTvHubTab.LIBRARY -> Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (configStore != null && activeTab == MusicTvHubTab.HOME && linkedAccountCount == 0) {
                            de.faserf.mediahub.accounts.TvZeroAccountsBanner(onOpenAccounts = { activeTab = MusicTvHubTab.ACCOUNTS })
                        }
                        ShelvesAndLibrarySection(
                            ui = ui,
                            isLibrary = activeTab == MusicTvHubTab.LIBRARY,
                            onRetry = controller::refreshHomeAndLibrary,
                            onOpenQrLogin = onOpenQrLogin,
                            onPlay = { t, q -> controller.playTrack(t, q); showFullNowPlaying = true },
                            discovery = discovery,
                            aiPlaylistShelf = aiPlaylistShelf,
                            activeMood = activeMood,
                            isGeneratingMood = isGeneratingMood,
                            onSelectMood = ::triggerMoodMix,
                            onRecFocused = { focusedRec = it },
                            onPlayRec = { playRecItem(it) },
                            heroContent = {
                                MusicHeroSpotlight(
                                    item = focusedRec ?: discovery?.hero,
                                    activeMood = activeMood,
                                    sourceLabel = discovery?.source.orEmpty(),
                                    statusNote = heroStatus,
                                    isGenerating = isGeneratingMood,
                                    onPlayMix = { playRecItem(it) },
                                    onSearchNative = ::searchNativeItem,
                                    onGenerateMoodMix = { triggerMoodMix(activeMood) },
                                )
                            },
                        )
                    }
                    MusicTvHubTab.SAMPLES -> LocalTvSection(ui, controller) { t, q ->
                        controller.playTrack(t, q)
                        showFullNowPlaying = true
                    }
                    MusicTvHubTab.RADIO -> RadioTvSection(ui, controller) { t, q ->
                        controller.playTrack(t, q)
                        showFullNowPlaying = true
                    }
                    MusicTvHubTab.SEARCH -> SearchSection(ui, controller) { t, q ->
                        controller.playTrack(t, q)
                        showFullNowPlaying = true
                    }
                    MusicTvHubTab.ACCOUNTS -> if (configStore != null) {
                        de.faserf.mediahub.accounts.TvConnectedAccountsTab(
                            configStore = configStore,
                            onOpenQrLogin = onOpenQrLogin,
                            onStatusUpdated = { if (it.ok) linkedAccountCount = it.connectedCount },
                        )
                    }
                    MusicTvHubTab.STUDIO -> LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 110.dp),
                        verticalArrangement = Arrangement.spacedBy(18.dp),
                    ) {
                        item { AudioLabSection(ui, controller, configStore) }
                        item { TogetherSection(ui, controller) }
                        item {
                            if (configStore != null) {
                                de.faserf.mediahub.ui.MusicExtensionsStoreView(configStore = configStore)
                            } else {
                                ExtensionsSection(ui, controller, onOpenAdminWeb)
                            }
                        }
                    }
                }
            }
        }

        if (showCastPicker) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(M3ExpressiveTokens.SurfaceBase.copy(alpha = 0.60f))
                    .padding(horizontal = 160.dp, vertical = 96.dp),
                contentAlignment = Alignment.Center,
            ) {
                MusicCastPickerDialog(
                    bridge = controller.castBridge,
                    onSelectPeer = { peer -> controller.castCurrentQueueTo(peer) },
                    onDismiss = { showCastPicker = false },
                )
            }
        }
        if (showToolsSheet) {
            de.faserf.mediahub.phone.MusicLibraryToolsDialog(controller, isTv = true, onPlayStarted = { showFullNowPlaying = true }, onDismiss = { showToolsSheet = false })
        }
        de.faserf.mediahub.phone.MusicDeepLinkPreviewDialog(
            controller = controller,
            isTv = true,
            onOpenPlayer = { showFullNowPlaying = true },
            onOpenTogether = { showFullNowPlaying = true },
        )
    }
    }
    if (hasSubScreen) {
        PredictiveLayerPeekContainer(backState.progress, backState.swipeEdge, Modifier.fillMaxSize(), rememberIsReducedMotion(), underneathContent = tvMusicRoot) {
            when {
                showFullNowPlaying -> TvNowPlayingScreen(controller, onBack = { showFullNowPlaying = false }, onToggleAudioOnly = { ctx.sendBroadcast(android.content.Intent("de.faserf.launcher.ACTION_TCL_AUDIO_ONLY").setPackage(ctx.packageName)) }, handleBack = false)
                activeArtist != null -> {
                    val artist = activeArtist ?: return@PredictiveLayerPeekContainer
                    MusicArtistDetailView(
                        artist = artist, activeTrackId = ui.track?.id,
                        onPlayTrack = { t, q -> controller.playTrack(t, q); showFullNowPlaying = true },
                        onStartRadio = { controller.startTunedRadio(listOf(artist.name)); activeArtist = null; showFullNowPlaying = true },
                        onOpenAlbum = { album -> activeArtist = null; activeCollection = album },
                        onOpenSimilarArtist = { name -> controller.searchCatalog(name, ui.activeProviderFilter); activeArtist = null; activeTab = MusicTvHubTab.SEARCH },
                        onBack = { activeArtist = null }, isTv = true, handleBack = false,
                    )
                }
                activeCollection != null -> {
                    val col = activeCollection ?: return@PredictiveLayerPeekContainer
                    MusicCollectionDetailView(
                        collection = col, activeTrackId = ui.track?.id,
                        onPlayTrack = { t, q -> controller.playTrack(t, q); showFullNowPlaying = true },
                        onPlayNext = controller::playNext, onBack = { activeCollection = null }, handleBack = false,
                    )
                }
            }
        }
    } else tvMusicRoot()
}
