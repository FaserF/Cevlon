// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.tv

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.Radio
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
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
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.motion.FaserfMotion
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.designsystem.stage.FaserfMediaVisualLook
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.R
import de.faserf.mediahub.accounts.HubAccountsClient
import de.faserf.mediahub.accounts.syncAndCountLinkedAccounts
import de.faserf.mediahub.accounts.TvConnectedAccountsTab
import de.faserf.mediahub.accounts.TvZeroAccountsBanner
import de.faserf.mediahub.accounts.VaultPwaSessionBridge
import de.faserf.mediahub.cast.MusicCastPickerDialog
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.MusicProviderFilter
import de.faserf.mediahub.controller.dismissEmergencyPwaSuggestion
import de.faserf.mediahub.controller.refreshCastDevices
import de.faserf.mediahub.controller.refreshExtensions
import de.faserf.mediahub.controller.refreshHomeAndLibrary
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.refreshServerMusic
import de.faserf.mediahub.controller.refreshTogetherRooms
import de.faserf.mediahub.controller.restoreLastQueueIfIdle
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.setAmoledBlack
import de.faserf.mediahub.controller.startTunedRadio
import de.faserf.mediahub.phone.MusicDeepLinkPreviewDialog
import de.faserf.mediahub.phone.MusicLibraryToolsDialog
import de.faserf.mediahub.ui.MusicArtistDetail
import de.faserf.mediahub.ui.MusicArtistDetailView
import de.faserf.mediahub.ui.MusicCollectionDetail
import de.faserf.mediahub.ui.MusicCollectionDetailView
import de.faserf.mediahub.ui.MusicExtensionsStoreView
import de.faserf.pwaengine.EmergencyMediaPwaHost
import de.faserf.pwaengine.EmergencyMediaService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.Calendar

internal enum class MusicTvHubTab(val id: String, val label: String) {
    HOME("home", "Home"),
    SEARCH("search", "Search"),
    LIBRARY("library", "Library"),
    RADIO_PODS("radio", "Radio & Pods"),
}

internal enum class TvMusicPanel { NONE, STUDIO, ACCOUNTS }

/**
 * Unified 4-tab 10-ft `Music` TV Virtual App matching Phone (`Home`, `Search`, `Library`, `Radio & Pods`)
 * with `AnimatedContent` tab transitions, hardware media keys, Accounts/Studio/Emergency PWA actions.
 */
@Composable
fun MusicAudioTvScreen(
    controller: FaserfPlaybackController,
    onBackHome: () -> Unit,
    onBindFocusAction: ((() -> Unit) -> Unit)? = null,
    onOpenAdminWeb: () -> Unit = onBackHome,
    onOpenQrLogin: () -> Unit = {},
    configStore: EcosystemConfigStore? = null,
    @Suppress("UNUSED_PARAMETER") onOpenSpotify: (String) -> Unit = {},
    initialAiMood: String = "",
    onAiMoodConsumed: () -> Unit = {},
    topContentInset: Dp = 0.dp,
    embeddedInLauncher: Boolean = false,
    onMoveToHeader: (() -> Unit)? = null,
    onOpenCastPicker: (() -> Unit)? = null,
    onOpenFullNowPlaying: (() -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val sessionBridge = remember(ctx) { VaultPwaSessionBridge.forContext(ctx) }
    val cfg by (configStore?.state ?: remember { MutableStateFlow(FaserfRuntimeConfig()) }).collectAsStateWithLifecycle()

    var activeTab by remember { mutableStateOf(MusicTvHubTab.HOME) }
    var activePanel by remember { mutableStateOf(TvMusicPanel.NONE) }
    var showFullNowPlaying by remember { mutableStateOf(false) }
    val openNowPlaying: () -> Unit = {
        if (onOpenFullNowPlaying != null) onOpenFullNowPlaying() else showFullNowPlaying = true
    }
    var showCastPicker by remember { mutableStateOf(false) }
    var showToolsSheet by remember { mutableStateOf(false) }
    var showOptionsSheet by remember { mutableStateOf(false) }
    var showSourceDialog by remember { mutableStateOf(false) }
    var emergencyPwaService by remember { mutableStateOf<EmergencyMediaService?>(null) }
    var activeCollection by remember { mutableStateOf<MusicCollectionDetail?>(null) }
    var activeArtist by remember { mutableStateOf<MusicArtistDetail?>(null) }
    val entryFocus = remember { FocusRequester() }
    val bodyFocus = remember { FocusRequester() }
    val scrolledBodyFocus = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current

    var discovery by remember { mutableStateOf<SmartMusicDiscovery?>(null) }
    var aiPlaylistShelf by remember { mutableStateOf<MusicRecShelf?>(null) }
    var focusedRec by remember { mutableStateOf<MusicRecItem?>(null) }
    var activeMood by remember { mutableStateOf(SmartMusicRecommendationEngine.moodForHour(Calendar.getInstance().get(Calendar.HOUR_OF_DAY))) }
    var isGeneratingMood by remember { mutableStateOf(false) }
    var heroStatus by remember { mutableStateOf("") }
    var linkedAccountCount by remember(ctx) {
        val vault = de.faserf.mediacore.auth.MusicCredentialVault.forContext(ctx)
        val localCount = de.faserf.mediahub.accounts.effectiveLinkedAccountCount(vault, null)
        mutableStateOf<Int?>(localCount.takeIf { it > 0 })
    }

    LaunchedEffect(configStore) {
        if (configStore != null) {
            val prev = linkedAccountCount ?: 0
            val next = HubAccountsClient(configStore).syncAndCountLinkedAccounts(ctx, "android_tv")
            linkedAccountCount = next
            if (next > prev) controller.refreshHomeAndLibrary()
        }
    }
    LaunchedEffect(ui.libraryTracks.size, ui.serverMusic.tracks.size) { controller.restoreLastQueueIfIdle() }
    LaunchedEffect(Unit) {
        runCatching { entryFocus.requestFocus() }
        launch {
            val rec = SmartMusicRecommendationEngine.fetchRecommendations(cfg, mood = initialAiMood)
            discovery = rec
            if (focusedRec == null) focusedRec = rec.hero ?: rec.shelves.firstOrNull()?.items?.firstOrNull()
        }
        controller.connect(); controller.refreshHomeAndLibrary(); controller.refreshCastDevices()
    }

    fun triggerMoodMix(mood: String) {
        val clean = mood.trim().ifBlank { activeMood }
        activeMood = clean; isGeneratingMood = true; heroStatus = "Mixing $clean…"
        scope.launch {
            try {
                val shelf = SmartMusicRecommendationEngine.generateAiPlaylist(cfg, clean)
                aiPlaylistShelf = shelf
                shelf.items.firstOrNull()?.let { focusedRec = it }
                heroStatus = "${shelf.items.size} tracks ready"
            } finally {
                isGeneratingMood = false
            }
        }
    }

    fun playRecItem(item: MusicRecItem, shelfItems: List<MusicRecItem> = emptyList()) {
        fun MusicRecItem.toTrack() = PlaybackTrack(id, streamUrl, title, artist, album, artworkUrl, 0L, source.ifBlank { "ai" })
        val track = item.toTrack()
        controller.playTrack(track, shelfItems.takeIf { it.isNotEmpty() }?.map { it.toTrack() } ?: listOf(track))
        openNowPlaying()
    }

    LaunchedEffect(initialAiMood) {
        if (initialAiMood.isNotBlank()) { activeTab = MusicTvHubTab.HOME; triggerMoodMix(initialAiMood); onAiMoodConsumed() }
    }
    LaunchedEffect(activeTab, activePanel) {
        when {
            activePanel == TvMusicPanel.STUDIO -> { controller.refreshExtensions(); controller.refreshTogetherRooms(); controller.refreshCastDevices() }
            activeTab == MusicTvHubTab.RADIO_PODS -> if (ui.radioStations.isEmpty()) controller.refreshRadioTop()
            activeTab == MusicTvHubTab.LIBRARY -> { controller.refreshLocalAudio(); controller.refreshServerMusic() }
        }
    }
    LaunchedEffect(onBindFocusAction, showFullNowPlaying) {
        if (!showFullNowPlaying) onBindFocusAction?.invoke { runCatching { entryFocus.requestFocus() } }
    }

    emergencyPwaService?.let { svc ->
        EmergencyMediaPwaHost(svc, sessionBridge, onReturnToNative = { emergencyPwaService = null }, isTv = true)
        return
    }

    val hasSubScreen = showFullNowPlaying || activeArtist != null || activeCollection != null
    val backState = rememberPredictiveBackScrubState(enabled = showCastPicker || showToolsSheet || activePanel != TvMusicPanel.NONE || hasSubScreen || activeTab != MusicTvHubTab.HOME) {
        when {
            showCastPicker -> showCastPicker = false
            showToolsSheet -> showToolsSheet = false
            showFullNowPlaying -> showFullNowPlaying = false
            activeArtist != null -> activeArtist = null
            activeCollection != null -> activeCollection = null
            activePanel != TvMusicPanel.NONE -> activePanel = TvMusicPanel.NONE
            activeTab != MusicTvHubTab.HOME -> activeTab = MusicTvHubTab.HOME
        }
    }

    val musicAccent = M3ExpressiveTokens.AccentPositive
    val visualLook = if (ui.amoledBlack) FaserfMediaVisualLook.CLASSIC_DARK else FaserfMediaVisualLook.IMMERSIVE
    val sources = remember {
        MusicProviderFilter.entries.map { f ->
            MediaSourceOption(
                id = f.name, label = f.shortLabel,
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
        FaserfVirtualTab(MusicTvHubTab.SEARCH.id, MusicTvHubTab.SEARCH.label, Icons.Rounded.Search),
        FaserfVirtualTab(MusicTvHubTab.LIBRARY.id, MusicTvHubTab.LIBRARY.label, Icons.Rounded.LibraryMusic),
        FaserfVirtualTab(MusicTvHubTab.RADIO_PODS.id, MusicTvHubTab.RADIO_PODS.label, Icons.Rounded.Radio),
    )

    val backdropUrl = focusedRec?.artworkUrl ?: ui.track?.artworkUrl
    val tvMusicBody: @Composable () -> Unit = {
        Box(modifier = Modifier.fillMaxSize().padding(horizontal = if (embeddedInLauncher) 44.dp else 36.dp).then(if (!embeddedInLauncher) Modifier.focusRequester(entryFocus) else Modifier)) {
                    when (activePanel) {
                        TvMusicPanel.ACCOUNTS -> if (configStore != null) {
                            TvConnectedAccountsTab(configStore, onOpenQrLogin, entryFocusRequester = bodyFocus) { if (it.ok) linkedAccountCount = it.connectedCount }
                        }
                        TvMusicPanel.STUDIO -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 110.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                            item { AudioLabSection(ui, controller, configStore) }
                            item { TogetherSection(ui, controller) }
                            item { if (configStore != null) MusicExtensionsStoreView(configStore, embedInScrollable = true) else ExtensionsSection(ui, controller, onOpenAdminWeb) }
                        }
                        TvMusicPanel.NONE -> AnimatedContent(
                            targetState = activeTab,
                            transitionSpec = {
                                val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                                (fadeIn(tween(180, easing = FaserfMotion.EaseEmphasized)) + slideInHorizontally(FaserfMotion.spatialStandard()) { dir * (it / 20) })
                                    .togetherWith(fadeOut(tween(120)) + slideOutHorizontally(tween(140)) { -dir * (it / 28) })
                            },
                            label = "tv_music_tab_transition",
                        ) { tab ->
                            when (tab) {
                                MusicTvHubTab.HOME, MusicTvHubTab.LIBRARY -> Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    if (ui.suggestEmergencyPwa) {
                                        Row(
                                            Modifier.fillMaxWidth().background(Color(0xCC451A03), RoundedCornerShape(14.dp)).padding(horizontal = 16.dp, vertical = 10.dp),
                                            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween,
                                        ) {
                                            Text(stringResource(R.string.media_tv_emergency_web_hint), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                ActionChip("Open Web", selected = true) {
                                                    emergencyPwaService = if (ui.activeProviderFilter == MusicProviderFilter.SPOTIFY) EmergencyMediaService.SPOTIFY else EmergencyMediaService.YOUTUBE_MUSIC
                                                }
                                                ActionChip("Dismiss") { controller.dismissEmergencyPwaSuggestion() }
                                            }
                                        }
                                    }
                                    ShelvesAndLibrarySection(
                                        ui = ui, isLibrary = tab == MusicTvHubTab.LIBRARY, onRetry = controller::refreshHomeAndLibrary,
                                        onOpenQrLogin = onOpenQrLogin, onPlay = { t, q -> controller.playTrack(t, q); openNowPlaying() },
                                        discovery = discovery, aiPlaylistShelf = aiPlaylistShelf, activeMood = activeMood,
                                        isGeneratingMood = isGeneratingMood, onSelectMood = ::triggerMoodMix,
                                        onRecFocused = { focusedRec = it }, onPlayRec = { playRecItem(it) },
                                        bannerContent = if (configStore != null && tab == MusicTvHubTab.HOME && linkedAccountCount == 0) {
                                            { TvZeroAccountsBanner(onOpenAccounts = { activePanel = TvMusicPanel.ACCOUNTS }) }
                                        } else null,
                                        heroContent = {
                                            MusicHeroSpotlight(
                                                focusedRec ?: discovery?.hero, activeMood, discovery?.source.orEmpty(), heroStatus, isGeneratingMood,
                                                { playRecItem(it) },
                                                { item -> controller.searchCatalog(item.spotifyQuery.ifBlank { "${item.artist} ${item.title}" }.trim(), ui.activeProviderFilter); activeTab = MusicTvHubTab.SEARCH },
                                                { triggerMoodMix(activeMood) },
                                                primaryFocusRequester = bodyFocus,
                                            )
                                        },
                                        scrolledFocusRequester = scrolledBodyFocus,
                                    )
                                }
                                MusicTvHubTab.SEARCH -> SearchSection(ui, controller, entryFocusRequester = bodyFocus) { t, q -> controller.playTrack(t, q); openNowPlaying() }
                                MusicTvHubTab.RADIO_PODS -> RadioTvSection(ui, controller, entryFocusRequester = bodyFocus) { t, q -> controller.playTrack(t, q); openNowPlaying() }
                            }
                        }
                    }
        }
    }
    val keyHandlerModifier = Modifier.fillMaxSize().onPreviewKeyEvent { ev ->
        if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
        when (ev.key) {
            Key.MediaPlayPause -> { controller.togglePlayPause(); true }
            Key.MediaPlay -> { if (!ui.isPlaying) controller.togglePlayPause(); true }
            Key.MediaPause -> { if (ui.isPlaying) controller.togglePlayPause(); true }
            Key.MediaNext -> { controller.skipNext(); true }
            Key.MediaPrevious -> { controller.skipPrevious(); true }
            else -> false
        }
    }
    val tvMusicInner: @Composable () -> Unit = {
        if (embeddedInLauncher) {
            Column(modifier = Modifier.fillMaxSize().padding(top = topContentInset)) {
                MusicTvLauncherSubBar(
                    activeTab = activeTab, activePanel = activePanel, activeSource = ui.activeProviderFilter,
                    linkedAccountCount = linkedAccountCount, currentTrack = ui.track, isPlaying = ui.isPlaying,
                    entryFocus = entryFocus,
                    onSelectTab = { activePanel = TvMusicPanel.NONE; activeTab = it },
                    onOpenSources = { showSourceDialog = true }, onOpenOptions = { showOptionsSheet = true },
                    onOpenNowPlaying = openNowPlaying, onTogglePlayPause = controller::togglePlayPause,
                    onMoveToHeader = onMoveToHeader,
                    onMoveDown = {
                        runCatching { bodyFocus.requestFocus() }.isSuccess ||
                            runCatching { scrolledBodyFocus.requestFocus() }.isSuccess ||
                            focusManager.moveFocus(androidx.compose.ui.focus.FocusDirection.Down)
                    },
                    controller = controller,
                )
                Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                    tvMusicBody()
                    if (ui.track != null && ui.visualMode == de.faserf.mediahub.controller.PlayerVisualMode.VIDEO) {
                        Box(modifier = Modifier.align(Alignment.BottomEnd).padding(end = 28.dp, bottom = 20.dp)) {
                            TvFloatingMiniPlayerPill(ui.track, ui.isPlaying, openNowPlaying, controller::togglePlayPause, controller)
                        }
                    }
                }
            }
        } else {
            FaserfMediaShell(
                title = stringResource(R.string.media_music_audio), accentColor = musicAccent, isTv = true,
                onBack = { if (activePanel != TvMusicPanel.NONE) activePanel = TvMusicPanel.NONE else onBackHome() },
                tabs = pillTabs, selectedTabId = activeTab.id,
                onSelectTab = { id ->
                    activePanel = TvMusicPanel.NONE
                    activeTab = MusicTvHubTab.entries.firstOrNull { it.id == id } ?: MusicTvHubTab.HOME
                },
                sources = sources, selectedSourceId = ui.activeProviderFilter.name,
                onSelectSource = { id ->
                    controller.setProviderFilter(MusicProviderFilter.entries.firstOrNull { it.name == id } ?: MusicProviderFilter.ALL)
                },
                sourceSheetTitle = "Music Source",
                actions = {
                    if (configStore != null) {
                        ActionChip("Accounts", activePanel == TvMusicPanel.ACCOUNTS) {
                            activePanel = if (activePanel == TvMusicPanel.ACCOUNTS) TvMusicPanel.NONE else TvMusicPanel.ACCOUNTS
                        }
                    }
                    ActionChip("Studio", activePanel == TvMusicPanel.STUDIO) {
                        activePanel = if (activePanel == TvMusicPanel.STUDIO) TvMusicPanel.NONE else TvMusicPanel.STUDIO
                    }
                    ActionChip("Options") { showOptionsSheet = true }
                },
                miniPlayerSlot = if (ui.track != null) {
                    { TvFloatingMiniPlayerPill(ui.track, ui.isPlaying, openNowPlaying, controller::togglePlayPause, controller) }
                } else null,
            ) { tvMusicBody() }
        }
        if (showSourceDialog) {
            MusicTvSourcePickerDialog(
                activeSource = ui.activeProviderFilter,
                onSelect = { controller.setProviderFilter(it) },
                onDismiss = { showSourceDialog = false },
            )
        }
        if (showOptionsSheet) {
            MusicTvOptionsSheet(
                    linkedAccountCount = linkedAccountCount,
                    isImmersive = visualLook == FaserfMediaVisualLook.IMMERSIVE,
                    hasConfigStore = configStore != null,
                    onOpenAccounts = { activePanel = TvMusicPanel.ACCOUNTS },
                    onOpenStudio = { activePanel = TvMusicPanel.STUDIO },
                    onOpenCast = { if (onOpenCastPicker != null) onOpenCastPicker() else showCastPicker = true },
                    onOpenTools = { showToolsSheet = true },
                    onToggleLook = { controller.setAmoledBlack(!ui.amoledBlack) },
                    onOpenWebFallback = {
                        emergencyPwaService = if (ui.activeProviderFilter == MusicProviderFilter.SPOTIFY) EmergencyMediaService.SPOTIFY else EmergencyMediaService.YOUTUBE_MUSIC
                    },
                    onDismiss = { showOptionsSheet = false },
                )
            }
            if (showCastPicker) {
                androidx.compose.ui.window.Dialog(onDismissRequest = { showCastPicker = false }) {
                    MusicCastPickerDialog(controller.castBridge, { controller.castCurrentQueueTo(it) }, { showCastPicker = false })
                }
            }
        if (showToolsSheet) MusicLibraryToolsDialog(controller, isTv = true, onPlayStarted = openNowPlaying, onDismiss = { showToolsSheet = false })
        MusicDeepLinkPreviewDialog(controller, isTv = true, onOpenPlayer = openNowPlaying, onOpenTogether = openNowPlaying)
    }
    val tvMusicRoot: @Composable () -> Unit = {
        if (embeddedInLauncher) {
            Box(modifier = keyHandlerModifier) {
                tvMusicInner()
            }
        } else {
            FaserfGlassAmbientStage(
                modifier = keyHandlerModifier,
                backdropContent = if (!backdropUrl.isNullOrBlank()) {
                    {
                        AsyncImage(
                            model = remember(backdropUrl, ctx) {
                                ImageRequest.Builder(ctx).data(backdropUrl).crossfade(true).size(1280, 720).allowHardware(true).build()
                            },
                            contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize(),
                        )
                    }
                } else null,
                accentPrimary = ui.palette.vibrant, look = visualLook,
            ) {
                tvMusicInner()
            }
        }
    }

    if (hasSubScreen) {
        PredictiveLayerPeekContainer(backState.progress, backState.swipeEdge, Modifier.fillMaxSize(), rememberIsReducedMotion(), underneathContent = tvMusicRoot) {
            when {
                showFullNowPlaying -> TvNowPlayingScreen(controller, { showFullNowPlaying = false }, { ctx.sendBroadcast(android.content.Intent("de.faserf.launcher.ACTION_TCL_AUDIO_ONLY").setPackage(ctx.packageName)) }, handleBack = false)
                activeArtist != null -> activeArtist?.let { artist ->
                    MusicArtistDetailView(
                        artist, ui.track?.id, { t, q -> controller.playTrack(t, q); openNowPlaying() },
                        { controller.startTunedRadio(listOf(artist.name)); activeArtist = null; openNowPlaying() },
                        { album -> activeArtist = null; activeCollection = album },
                        { name -> controller.searchCatalog(name, ui.activeProviderFilter); activeArtist = null; activeTab = MusicTvHubTab.SEARCH },
                        onBack = { activeArtist = null }, isTv = true, handleBack = false,
                    )
                }
                activeCollection != null -> activeCollection?.let { col ->
                    MusicCollectionDetailView(col, ui.track?.id, { t, q -> controller.playTrack(t, q); openNowPlaying() }, controller::playNext, onBack = { activeCollection = null }, handleBack = false)
                }
            }
        }
    } else tvMusicRoot()
}
