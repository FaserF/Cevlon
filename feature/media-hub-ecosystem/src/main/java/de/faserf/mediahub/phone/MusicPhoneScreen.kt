// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Extension
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.OpenInBrowser
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Repeat
import androidx.compose.material.icons.rounded.RepeatOne
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.FeatureAvailabilityResolver
import de.faserf.common.SmartMusicRecommendationEngine
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.glass.FaserfGlassTier
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfServiceSetupCard
import de.faserf.designsystem.shell.FaserfVirtualLoadingSkeleton
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.designsystem.shell.VirtualSkeletonStyle
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.stage.FaserfMediaVisualLook
import de.faserf.mediacore.sync.MusicSourceProvider
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.accounts.HubAccountsClient
import de.faserf.mediahub.accounts.syncAndCountLinkedAccounts
import de.faserf.mediahub.accounts.PhoneConnectedAccountsTab
import de.faserf.mediahub.accounts.PhoneZeroAccountsBanner
import de.faserf.mediahub.accounts.VaultPwaSessionBridge
import de.faserf.mediahub.cast.MusicCastBar
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.addTrackToDirectPlaylist
import de.faserf.mediahub.controller.createDirectPlaylist
import de.faserf.mediahub.controller.dismissEmergencyPwaSuggestion
import de.faserf.mediahub.controller.fetchSearchSuggestions
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.registerAudioDeviceAutoSwitch
import de.faserf.mediahub.controller.restoreLastQueueIfIdle
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.setAmoledBlack
import de.faserf.mediahub.controller.toPlaybackTrack
import de.faserf.mediahub.ui.MusicArtistDetail
import de.faserf.mediahub.ui.MusicArtistDetailView
import de.faserf.mediahub.ui.MusicCollectionDetail
import de.faserf.mediahub.ui.MusicCollectionDetailView
import de.faserf.mediahub.ui.MusicExtensionsStoreView
import de.faserf.pwaengine.EmergencyMediaPwaHost
import de.faserf.pwaengine.EmergencyMediaService
import kotlinx.coroutines.launch

private enum class MusicPhoneTab(val id: String, val label: String) {
    HOME("home", "Home"),
    LIBRARY("library", "Library"),
    RADIO("radio", "Radio"),
}

/**
 * Calm 3-tab Phone `Music` Virtual App (`Home`, `Library`, `Radio`) matching Media Hub's
 * stacked-icon pill bar + trailing Search orb, with top-bar Accounts icon.
 */
@Composable
fun MusicPhoneScreen(
    controller: FaserfPlaybackController,
    tier: FaserfGlassTier = FaserfGlassTier.FROST_BLUR,
    configStore: EcosystemConfigStore? = null,
    isTv: Boolean = false,
    onOpenNowPlaying: (() -> Unit)? = null,
    onBack: (() -> Unit)? = null,
    onOpenSettings: (() -> Unit)? = null,
    onConfigureSection: ((String) -> Unit)? = null,
    onOpenCastPicker: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val ui by controller.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val sessionBridge = remember(ctx) { VaultPwaSessionBridge.forContext(ctx) }

    DisposableEffect(ctx, controller) {
        val cb = controller.registerAudioDeviceAutoSwitch(ctx)
        onDispose {
            if (cb != null) {
                (ctx.getSystemService(android.content.Context.AUDIO_SERVICE) as? android.media.AudioManager)
                    ?.unregisterAudioDeviceCallback(cb)
            }
        }
    }

    var activeTab by remember { mutableStateOf(MusicPhoneTab.HOME) }
    var searchQuery by remember { mutableStateOf("") }
    var showCastPicker by remember { mutableStateOf(false) }
    var showQueueSheet by remember { mutableStateOf(false) }
    var showSearchSheet by remember { mutableStateOf(false) }
    var showPluginsSheet by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showAccountsSheet by remember { mutableStateOf(false) }
    var showStudioSheet by remember { mutableStateOf(false) }
    var showCreatePlaylist by remember { mutableStateOf(false) }
    var playlistTargetTrack by remember { mutableStateOf<PlaybackTrack?>(null) }
    var emergencyPwaService by remember { mutableStateOf<EmergencyMediaService?>(null) }
    var expandedPlayer by remember { mutableStateOf(false) }
    var activeCollection by remember { mutableStateOf<MusicCollectionDetail?>(null) }
    var activeArtist by remember { mutableStateOf<MusicArtistDetail?>(null) }
    var activeMood by remember { mutableStateOf("") }
    var moodTracks by remember { mutableStateOf<List<PlaybackTrack>>(emptyList()) }
    var linkedAccountCount by remember(ctx) {
        val localCount = de.faserf.mediahub.accounts.effectiveLinkedAccountCount(de.faserf.mediacore.auth.MusicCredentialVault.forContext(ctx), null)
        mutableStateOf<Int?>(localCount.takeIf { it > 0 })
    }

    LaunchedEffect(Unit) {
        controller.connect(); controller.refreshHomeAndLibrary(); controller.refreshServerMusic()
        if (configStore != null) {
            val prev = linkedAccountCount ?: 0
            val next = HubAccountsClient(configStore).syncAndCountLinkedAccounts(ctx, "android_phone")
            linkedAccountCount = next
            if (next > prev) controller.refreshHomeAndLibrary()
        }
    }
    LaunchedEffect(ui.libraryTracks.size, ui.serverMusic.tracks.size) { controller.restoreLastQueueIfIdle() }

    emergencyPwaService?.let { svc ->
        EmergencyMediaPwaHost(svc, sessionBridge, onReturnToNative = { emergencyPwaService = null }, modifier = modifier, isTv = isTv)
        return
    }

    val hasSubScreen = expandedPlayer || activeArtist != null || activeCollection != null
    val hasOverlay = showCastPicker || showQueueSheet || showSearchSheet || showPluginsSheet || showToolsSheet ||
        showAccountsSheet || showStudioSheet || showCreatePlaylist || playlistTargetTrack != null
    val backState = rememberPredictiveBackScrubState(enabled = hasOverlay || hasSubScreen || activeTab != MusicPhoneTab.HOME) {
        when {
            playlistTargetTrack != null -> playlistTargetTrack = null
            showCreatePlaylist -> showCreatePlaylist = false
            showCastPicker -> showCastPicker = false
            showSearchSheet -> showSearchSheet = false
            showQueueSheet -> showQueueSheet = false
            showPluginsSheet -> showPluginsSheet = false
            showToolsSheet -> showToolsSheet = false
            showAccountsSheet -> showAccountsSheet = false
            showStudioSheet -> showStudioSheet = false
            expandedPlayer -> expandedPlayer = false
            activeArtist != null -> activeArtist = null
            activeCollection != null -> activeCollection = null
            activeTab != MusicPhoneTab.HOME -> activeTab = MusicPhoneTab.HOME
        }
    }

    val musicAccent = MaterialTheme.colorScheme.secondary
    val sources = remember {
        MusicProviderFilter.entries.map { f ->
            MediaSourceOption(
                id = f.name, label = f.shortLabel, subtitle = "",
                accentColor = when (f) {
                    MusicProviderFilter.SPOTIFY -> Color(0xFF22C55E)
                    MusicProviderFilter.YOUTUBE_MUSIC -> Color(0xFFEF4444)
                    MusicProviderFilter.JELLYFIN_EMBY -> Color(0xFFA855F7)
                    else -> musicAccent
                },
            )
        }
    }
    val tabs = listOf(
        FaserfVirtualTab(MusicPhoneTab.HOME.id, MusicPhoneTab.HOME.label, Icons.Rounded.Explore),
        FaserfVirtualTab(MusicPhoneTab.LIBRARY.id, MusicPhoneTab.LIBRARY.label, Icons.Rounded.LibraryMusic),
        FaserfVirtualTab(MusicPhoneTab.RADIO.id, MusicPhoneTab.RADIO.label, Icons.Rounded.Radio),
    )
    val closeSidePanels = { showQueueSheet = false; showSearchSheet = false; showToolsSheet = false; showPluginsSheet = false; showAccountsSheet = false; showStudioSheet = false }
    val visualLook = if (ui.amoledBlack) FaserfMediaVisualLook.CLASSIC_DARK else FaserfMediaVisualLook.IMMERSIVE

    val musicRoot: @Composable () -> Unit = {
        FaserfGlassAmbientStage(modifier = modifier.fillMaxSize(), accentPrimary = ui.palette.vibrant, look = visualLook) {
            FaserfMediaShell(
                title = stringResource(R.string.media_music_title),
                accentColor = musicAccent,
                isTv = isTv,
                onBack = {
                    if (showAccountsSheet || showStudioSheet || showQueueSheet || showPluginsSheet || showSearchSheet || showToolsSheet) closeSidePanels() else onBack?.invoke()
                },
                tabs = tabs,
                selectedTabId = activeTab.id,
                onSelectTab = { id ->
                    closeSidePanels()
                    activeTab = MusicPhoneTab.entries.firstOrNull { it.id == id } ?: MusicPhoneTab.HOME
                    if (id == MusicPhoneTab.LIBRARY.id) controller.refreshServerMusic()
                },
                trailingActionOrb = de.faserf.designsystem.shell.FaserfPillActionOrb(
                    icon = Icons.Rounded.Search,
                    contentDescription = stringResource(R.string.mediahub_search),
                    selected = showSearchSheet,
                    onClick = { val next = !showSearchSheet; closeSidePanels(); showSearchSheet = next },
                ),
                sources = if (activeTab == MusicPhoneTab.RADIO || showAccountsSheet || showStudioSheet) emptyList() else sources,
                selectedSourceId = ui.activeProviderFilter.name,
                onSelectSource = { name ->
                    val filter = MusicProviderFilter.entries.firstOrNull { it.name == name } ?: MusicProviderFilter.ALL
                    controller.setProviderFilter(filter)
                    if (filter == MusicProviderFilter.JELLYFIN_EMBY) controller.refreshServerMusic()
                },
                sourceSheetTitle = stringResource(R.string.mediahub_music_source),
                isSyncing = ui.isLoadingCatalog,
                actions = {
                    if (configStore != null) {
                        IconButton(modifier = Modifier.size(38.dp), onClick = { val next = !showAccountsSheet; closeSidePanels(); showAccountsSheet = next }) {
                            Icon(Icons.Rounded.Key, stringResource(R.string.mediahub_accounts), tint = if (showAccountsSheet) musicAccent else MaterialTheme.colorScheme.onSurface)
                        }
                    }
                    IconButton(modifier = Modifier.size(38.dp), onClick = { val next = !showQueueSheet; closeSidePanels(); showQueueSheet = next }) {
                        Icon(Icons.AutoMirrored.Rounded.QueueMusic, stringResource(R.string.mediahub_queue), tint = if (showQueueSheet) musicAccent else MaterialTheme.colorScheme.onSurface)
                    }
                    IconButton(modifier = Modifier.size(38.dp), onClick = { if (onOpenCastPicker != null) onOpenCastPicker() else showCastPicker = true }) {
                        Icon(Icons.Rounded.Cast, stringResource(R.string.mediahub_cast_queue), tint = MaterialTheme.colorScheme.onSurface)
                    }
                },
                overflowMenuContent = { dismiss ->
                    if (configStore != null) {
                        DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.Key, null) }, text = { Text(stringResource(R.string.media_accounts_privacy)) }, onClick = { dismiss(); closeSidePanels(); showAccountsSheet = true })
                    }
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) }, text = { Text(stringResource(R.string.media_studio_audio_lab)) }, onClick = { dismiss(); closeSidePanels(); showStudioSheet = true })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) }, text = { Text(stringResource(R.string.media_emergency_spotify_web)) }, onClick = { dismiss(); emergencyPwaService = EmergencyMediaService.SPOTIFY })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.OpenInBrowser, null) }, text = { Text(stringResource(R.string.media_emergency_ytm_web)) }, onClick = { dismiss(); emergencyPwaService = EmergencyMediaService.YOUTUBE_MUSIC })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.Shuffle, null) }, text = { Text(stringResource(if (ui.shuffle) R.string.mediahub_shuffle_on else R.string.mediahub_shuffle_off)) }, onClick = { dismiss(); controller.toggleShuffle() })
                    DropdownMenuItem(leadingIcon = { Icon(if (ui.repeatMode == "one") Icons.Rounded.RepeatOne else Icons.Rounded.Repeat, null) }, text = { Text(stringResource(R.string.mediahub_repeat_mode, ui.repeatMode)) }, onClick = { dismiss(); controller.cycleRepeatMode() })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) }, text = { Text(stringResource(if (ui.amoledBlack) R.string.mediahub_look_classic_dark else R.string.mediahub_look_immersive)) }, onClick = { dismiss(); controller.setAmoledBlack(!ui.amoledBlack) })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null) }, text = { Text(stringResource(R.string.mediahub_library_tools)) }, onClick = { dismiss(); showToolsSheet = true })
                    if (configStore != null) {
                        DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.Extension, null) }, text = { Text(stringResource(R.string.mediahub_extensions_plugins)) }, onClick = { dismiss(); closeSidePanels(); showPluginsSheet = true })
                    }
                    if (onOpenSettings != null) {
                        DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.Settings, null) }, text = { Text(stringResource(R.string.media_configure)) }, onClick = { dismiss(); onOpenSettings() })
                    }
                },
                miniPlayerSlot = if (ui.track != null) {
                    {
                        Box(modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                            ImmersiveMiniPlayer(controller, tier, onExpand = { if (onOpenNowPlaying != null) onOpenNowPlaying() else expandedPlayer = true })
                        }
                    }
                } else null,
            ) {
                MusicCastBar(bridge = controller.castBridge, onOpenPicker = { if (onOpenCastPicker != null) onOpenCastPicker() else showCastPicker = true })
                val musicAvail = configStore?.let { FeatureAvailabilityResolver.forFeature(it.current, "music") }
                if (musicAvail != null && !musicAvail.available) {
                    val activeLocale = LocalConfiguration.current.locales.get(0) ?: java.util.Locale.US
                    val isDe = remember(activeLocale) { activeLocale.language.equals("de", ignoreCase = true) }
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.22f),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)
                            .clickable { onConfigureSection?.invoke(musicAvail.settingsSectionId) ?: onOpenSettings?.invoke() },
                    ) {
                        Row(Modifier.padding(horizontal = 12.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(musicAvail.localizedHint(isDe), color = MaterialTheme.colorScheme.onSurface, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            Text(if (isDe) "Konfigurieren" else "Configure", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp)) {
                    when {
                        showAccountsSheet && configStore != null -> SheetPanel("Accounts & Privacy", { showAccountsSheet = false }) {
                            PhoneConnectedAccountsTab(configStore, { onOpenSettings?.invoke() }, musicOnly = true) { if (it.ok) linkedAccountCount = it.connectedCount }
                        }
                        showSearchSheet -> SheetPanel("Search", { showSearchSheet = false }) {
                            PhoneSearchSection(
                                query = searchQuery, onQueryChange = { searchQuery = it },
                                onSearch = { controller.searchCatalog(it, ui.activeProviderFilter) },
                                fetchSuggestions = { q -> controller.fetchSearchSuggestions(q) },
                                recentSearches = ui.recentSearches, results = ui.searchResults,
                                error = ui.catalogError, accentColor = musicAccent,
                                onPlay = { t, list -> controller.playTrack(t, list) },
                                onPlayNext = controller::playNext, onAddToQueue = controller::addToQueue,
                                onAddToPlaylist = { playlistTargetTrack = it },
                            )
                        }
                        showStudioSheet -> SheetPanel("Studio, Replay & Audio Lab", { showStudioSheet = false }) {
                            MusicStudioAndReplayTabView(controller = controller)
                        }
                        showPluginsSheet && configStore != null -> MusicExtensionsStoreView(configStore = configStore)
                        showQueueSheet -> QueueList(ui.queue, ui.track?.id, controller, onDone = { showQueueSheet = false })
                        else -> AnimatedContent(
                            targetState = activeTab,
                            transitionSpec = {
                                val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                                (fadeIn(tween(190, easing = FaserfMotion.EaseEmphasized)) + slideInHorizontally(FaserfMotion.spatialStandard()) { dir * (it / 18) })
                                    .togetherWith(fadeOut(tween(130)) + slideOutHorizontally(tween(150)) { -dir * (it / 24) })
                            },
                            label = "music_tab_transition",
                        ) { tab ->
                            when (tab) {
                                MusicPhoneTab.HOME -> PhoneHomeFeedBody(
                                    ui = ui, controller = controller, configStore = configStore, isTv = isTv,
                                    musicAccent = musicAccent, linkedAccountCount = linkedAccountCount,
                                    activeMood = activeMood, moodTracks = moodTracks,
                                    onMoodClick = { mood ->
                                        if (activeMood == mood) { activeMood = ""; moodTracks = emptyList(); return@PhoneHomeFeedBody }
                                        activeMood = mood
                                        configStore?.let { store ->
                                            scope.launch {
                                                val shelf = runCatching { SmartMusicRecommendationEngine.generateAiPlaylist(store.current, mood) }.getOrNull()
                                                if (shelf != null) {
                                                    moodTracks = shelf.items.map {
                                                        PlaybackTrack(it.id, it.streamUrl, it.title, it.artist, it.album, it.artworkUrl, 0L, it.source)
                                                    }
                                                }
                                            }
                                        }
                                    },
                                    onOpenAccounts = { closeSidePanels(); showAccountsSheet = true },
                                    onOpenPwa = { emergencyPwaService = it },
                                    onAddToPlaylist = { playlistTargetTrack = it },
                                )
                                MusicPhoneTab.LIBRARY -> PhoneLibraryTab(
                                    controller,
                                    onOpenCollection = { activeCollection = it },
                                    onCreatePlaylistClick = { showCreatePlaylist = true },
                                    onOpenPlaylistSearch = { title ->
                                        searchQuery = title
                                        showSearchSheet = true
                                        controller.searchCatalog(title, ui.activeProviderFilter)
                                    },
                                )
                                MusicPhoneTab.RADIO -> MusicRadioAndPodcastsTabView(controller = controller)
                            }
                        }
                    }
                }
            }
            if (showToolsSheet) MusicLibraryToolsDialog(controller, isTv = isTv, onPlayStarted = { expandedPlayer = true }, onDismiss = { showToolsSheet = false })
            if (showCreatePlaylist) CreatePlaylistDialog({ p, n, d -> controller.createDirectPlaylist(p, n, d) }, { showCreatePlaylist = false })
            playlistTargetTrack?.let { tr ->
                AddToPlaylistSheet(
                    track = tr, playlists = ui.directPlaylists,
                    onSelectPlaylist = { pl -> controller.addTrackToDirectPlaylist(MusicSourceProvider.fromRaw(pl.provider), pl.id, tr) },
                    onCreateNew = { showCreatePlaylist = true },
                    onKeepOffline = { _ -> controller.keepPlaylistTracksOffline(ctx, listOf(tr)) },
                    onDismiss = { playlistTargetTrack = null },
                )
            }
            MusicDeepLinkPreviewDialog(controller, onOpenPlayer = { expandedPlayer = true }, onOpenTogether = { expandedPlayer = true })
            if (showCastPicker) {
                Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.60f)).padding(20.dp), contentAlignment = Alignment.Center) {
                    MusicCastPickerDialog(controller.castBridge, { controller.castCurrentQueueTo(it) }, { showCastPicker = false })
                }
            }
        }
    }

    if (hasSubScreen) {
        PredictiveLayerPeekContainer(backState.progress, backState.swipeEdge, Modifier.fillMaxSize(), rememberIsReducedMotion(), underneathContent = musicRoot) {
            when {
                expandedPlayer -> ImmersivePlayerOverlay(controller, tier, { expandedPlayer = false }, { expandedPlayer = false; if (onOpenCastPicker != null) onOpenCastPicker() else showCastPicker = true })
                activeArtist != null -> activeArtist?.let { artist ->
                    MusicArtistDetailView(
                        artist = artist, activeTrackId = ui.track?.id, onPlayTrack = { t, list -> controller.playTrack(t, list) },
                        onStartRadio = { controller.searchCatalog(artist.name, ui.activeProviderFilter); activeArtist = null; closeSidePanels(); showSearchSheet = true },
                        onOpenAlbum = { album -> activeArtist = null; activeCollection = album },
                        onOpenSimilarArtist = { name -> controller.searchCatalog(name, ui.activeProviderFilter); activeArtist = null; closeSidePanels(); showSearchSheet = true },
                        onBack = { activeArtist = null }, isTv = isTv, handleBack = false,
                    )
                }
                activeCollection != null -> activeCollection?.let { col ->
                    MusicCollectionDetailView(col, ui.track?.id, { t, list -> controller.playTrack(t, list) }, controller::playNext, onBack = { activeCollection = null }, handleBack = false)
                }
            }
        }
    } else musicRoot()
}

@Composable
private fun SheetPanel(title: String, onClose: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
        }
        content()
    }
}

@Composable
private fun PhoneHomeFeedBody(
    ui: NativePlayerUiState, controller: FaserfPlaybackController, configStore: EcosystemConfigStore?,
    isTv: Boolean, musicAccent: Color, linkedAccountCount: Int?, activeMood: String,
    moodTracks: List<PlaybackTrack>, onMoodClick: (String) -> Unit, onOpenAccounts: () -> Unit,
    onOpenPwa: (EmergencyMediaService) -> Unit, onAddToPlaylist: (PlaybackTrack) -> Unit,
) {
    val combined = (moodTracks + ui.providerShelves.flatMap { s -> s.items.map { it.toPlaybackTrack() } } +
        ui.homeShelves.flatMap { it.items } + ui.serverMusic.tracks + ui.libraryTracks)
        .filter { ui.activeProviderFilter.matchesTrack(it) }.distinctBy { "${it.source}:${it.id}" }

    LazyColumn(
        Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(16.dp),
        contentPadding = PaddingValues(bottom = de.faserf.designsystem.components.LocalBottomBarInsetDp.current + 24.dp),
    ) {
        if (ui.suggestEmergencyPwa) item { EmergencyPwaSuggestionBanner(ui.activeProviderFilter, onOpenPwa, controller::dismissEmergencyPwaSuggestion) }
        if (configStore != null && linkedAccountCount == 0) item { PhoneZeroAccountsBanner(onOpenAccounts = onOpenAccounts) }
        if (configStore != null && configStore.current.mediaHubConfigured) {
            item {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(listOf("Focus", "Chill", "Workout", "Synth", "Energy"), key = { it }) { mood ->
                        FilterChip(selected = activeMood == mood, onClick = { onMoodClick(mood) }, leadingIcon = { Icon(Icons.Rounded.AutoAwesome, null, modifier = Modifier.size(16.dp)) }, label = { Text(mood, maxLines = 1) }, shape = RoundedCornerShape(999.dp))
                    }
                }
            }
        }
        if (ui.isLoadingCatalog && combined.isEmpty()) {
            item { FaserfVirtualLoadingSkeleton(isTv = isTv, style = VirtualSkeletonStyle.LIST) }
        } else if (combined.isEmpty()) {
            item {
                FaserfServiceSetupCard(
                    icon = Icons.Rounded.LibraryMusic, title = stringResource(R.string.mediahub_connect_music_sources),
                    body = stringResource(R.string.mediahub_connect_music_body), primaryActionLabel = stringResource(R.string.mediahub_open_accounts),
                    onPrimaryAction = onOpenAccounts, secondaryActionLabel = stringResource(R.string.media_retry),
                    onSecondaryAction = { controller.refreshHomeAndLibrary(); controller.refreshServerMusic() }, accentColor = musicAccent,
                )
            }
        } else {
            item { SpeedDialGrid(tracks = combined, onPlay = { t, list -> controller.playTrack(t, list) }) }
            item {
                QuickPicksSection(
                    title = stringResource(R.string.mediahub_quick_picks), tracks = combined.drop(6).ifEmpty { combined },
                    onPlay = { t, list -> controller.playTrack(t, list) }, onPlayNext = controller::playNext,
                    onAddToQueue = controller::addToQueue, onAddToPlaylist = onAddToPlaylist,
                )
            }
            items(ui.homeShelves.distinctBy { "${it.id}:${it.title}" }, key = { "hs:${it.id}:${it.title}" }) { shelf ->
                HorizontalShelfCarousel(shelf.title, shelf.items) { t, list -> controller.playTrack(t, list) }
            }
        }
    }
}
