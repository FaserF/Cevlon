// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.videohub.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import de.faserf.common.EcosystemConfigStore
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import de.faserf.designsystem.shell.FaserfVirtualAppShell
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.mediacore.auth.MusicCredentialVault
import de.faserf.pwaengine.EmergencyMediaPwaHost
import de.faserf.pwaengine.EmergencyMediaService
import de.faserf.videoengine.VideoPlaylistRef
import de.faserf.videohub.R
import de.faserf.videohub.VideoDownloadItem
import de.faserf.videohub.VideoHubController
import de.faserf.videohub.VideoHubDesign
import de.faserf.videohub.VideoHubItem
import de.faserf.videohub.VideoHubSection
import de.faserf.videohub.VideoHubUiState
import de.faserf.videohub.VideoVaultPwaSessionBridge
import de.faserf.videohub.player.NativeVideoPlayerScreen
import kotlinx.coroutines.launch

/** Unified Native Video Hub with 4 primary sections, Emergency YouTube PWA, and dual-engine player. */
@Composable
fun NativeVideoHubScreen(
    controller: VideoHubController,
    configStore: EcosystemConfigStore,
    isTv: Boolean,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit = {},
    onPlayAudioOnly: ((videoId: String, title: String, streamUrl: String) -> Unit)? = null,
    onOpenShorts: ((videoId: String?) -> Unit)? = null,
    onSwitchToMusic: ((videoId: String, positionMs: Long, handoffUri: String) -> Unit)? = null,
    initialVideoId: String? = null,
    initialStartMs: Long = 0L,
    finishOnEnded: Boolean = false,
    onVideoEnded: (() -> Unit)? = null,
    embedded: Boolean = false,
    onOpenWebViewSignIn: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val pwaBridge = remember(context) { VideoVaultPwaSessionBridge(MusicCredentialVault.forContext(context)) }
    val state by controller.uiState.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val liquidGlass = state.videoSettings.liquidGlassEnabled
    val activePrimary = state.activeFilter.toPrimarySection()

    LaunchedEffect(Unit) {
        controller.loadFeeds(isAutoLoad = true)
    }
    LaunchedEffect(initialVideoId, initialStartMs, finishOnEnded) {
        if (!initialVideoId.isNullOrBlank()) {
            controller.playVideoById(initialVideoId, startSeconds = (initialStartMs / 1000L).coerceAtLeast(0L), finishOnEnded = finishOnEnded)
        }
    }

    val playback = state.activePlayback
    val showPlayer = playback != null && !state.isPlayerMinimized
    val activeChannelId = state.activeChannelId
    val hasSubScreen = showPlayer || activeChannelId != null
    val backState = rememberPredictiveBackScrubState(enabled = hasSubScreen) {
        if (showPlayer) { controller.dismissPlayer(); if (finishOnEnded) onVideoEnded?.invoke() } else controller.closeChannel()
    }
    val feedContent: @Composable () -> Unit = {
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(VideoHubDesign.SurfaceBase),
    ) {
        val isCompactLandscape = maxHeight < 480.dp
        val openChannel: (VideoHubItem) -> Unit = { item ->
            val chId = item.channelId.ifBlank { item.channelName }
            if (chId.isNotBlank()) scope.launch { controller.openChannel(chId, item.channelName) }
        }
        val expandMiniPlayer: () -> Unit = {
            if (state.activePlayback != null) {
                controller.restorePlayer()
            } else {
                state.activePlayingItem?.let { item ->
                    scope.launch { controller.playVideoById(item.videoId.ifBlank { item.id }, startSeconds = state.activePositionMs / 1000L) }
                }
            }
        }
        val playPhoneItem: (String, Long) -> Unit = { vid, sec ->
            val allItems = state.recommendedItems + state.subscriptionItems + state.historyItems + state.watchLaterItems
            val isShort = allItems.any { (it.videoId.ifBlank { it.id }) == vid && it.isShort }
            if (isShort && state.videoSettings.redirectShortsToShortsApp && onOpenShorts != null) onOpenShorts(vid)
            else scope.launch { controller.playVideoById(vid, startSeconds = sec) }
        }
        val onSelectPrimary: (VideoHubSection) -> Unit = { primary ->
            controller.selectSection(if (primary == VideoHubSection.LIBRARY) VideoHubSection.HISTORY else primary)
        }

        if (isTv && !embedded) {
            Row(modifier = Modifier.fillMaxSize()) {
                VideoHubTvRail(
                    activeSection = activePrimary,
                    incognito = state.incognitoMode,
                    isSignedIn = state.isSignedIn,
                    onSelect = onSelectPrimary,
                    onToggleIncognito = controller::toggleIncognito,
                    onOpenAuth = { controller.setAuthModalVisible(true) },
                    onOpenEmergencyPwa = controller::openEmergencyPwa,
                    onRefresh = { scope.launch { controller.refreshFeedsSilently() } },
                    onSettings = onOpenSettings,
                    onBack = onBack,
                )
                Column(
                    modifier = Modifier.weight(1f).fillMaxHeight().padding(top = if (isCompactLandscape) 8.dp else 20.dp, end = 28.dp, bottom = 20.dp),
                ) {
                    VideoHubHeaderBar(
                        title = stringResource(R.string.video_title), configVersion = state.runtimeConfigVersion,
                        incognito = state.incognitoMode, liquidGlass = liquidGlass, isSignedIn = state.isSignedIn,
                        compact = isCompactLandscape, onBack = null,
                        onToggleIncognito = controller::toggleIncognito,
                        onToggleGlass = { controller.updateSettings { it.copy(liquidGlassEnabled = !it.liquidGlassEnabled) } },
                        onOpenAuth = { controller.setAuthModalVisible(true) },
                        onRefresh = { scope.launch { controller.refreshFeedsSilently() } },
                        onSettings = onOpenSettings,
                    )
                    if (state.suggestEmergencyPwa) EmergencyPwaBanner(controller::openEmergencyPwa, controller::dismissEmergencyPwaSuggestion)
                    VideoSubSectionBar(state.activeFilter, controller::selectSection)
                    if (state.activeFilter == VideoHubSection.SEARCH) {
                        VideoHubSearchBar(state.searchQuery, state.isSearching, controller::updateSearchQuery) { scope.launch { controller.search(state.searchQuery) } }
                    }
                    SectionContent(
                        state = state, isTv = true, compact = isCompactLandscape,
                        onPlay = { vid, sec -> scope.launch { controller.playVideoById(vid, startSeconds = sec) } },
                        onPlayPlaylist = { pl -> scope.launch { controller.playPlaylist(pl) } },
                        onPlayOffline = { dl -> controller.playOfflineDownload(dl) }, onOpenChannel = openChannel,
                        onToggleWatchLater = controller::toggleWatchLater, onDownload = { controller.requestDownload(it, audioOnly = false) },
                        onDeleteBookmark = controller::deleteBookmark, onDeleteDownload = controller::deleteDownload,
                        onLoadMore = { scope.launch { controller.loadMoreActiveSection() } }, onRetry = { scope.launch { controller.loadFeeds(isAutoLoad = false) } },
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        } else if (embedded) {
            val embeddedSections = remember(isTv) {
                if (isTv) listOf(VideoHubSection.RECOMMENDED, VideoHubSection.SUBSCRIPTIONS, VideoHubSection.LIVE, VideoHubSection.SEARCH)
                else VideoHubSection.PRIMARY_SECTIONS + VideoHubSection.LIVE
            }
            val sectionLabels = embeddedSections.associateWith { stringResource(sectionLabelRes(it)) }
            val embeddedIcons: @Composable () -> Unit = {
                if (!isTv) IconButton(onClick = { controller.selectSection(VideoHubSection.SEARCH) }) { Icon(Icons.Default.Search, contentDescription = stringResource(R.string.video_section_search), tint = Color.White) }
                IconButton(onClick = controller::toggleIncognito) { Icon(Icons.Default.VisibilityOff, contentDescription = stringResource(R.string.video_incognito), tint = if (state.incognitoMode) VideoHubDesign.AccentAmber else Color.White.copy(alpha = 0.72f)) }
                if (!isTv) IconButton(onClick = controller::openEmergencyPwa) { Icon(Icons.Default.Public, contentDescription = stringResource(R.string.video_emergency_pwa_label), tint = Color.White.copy(alpha = 0.85f)) }
                IconButton(onClick = { scope.launch { controller.refreshFeedsSilently() } }) { Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.video_refresh), tint = Color.White) }
                IconButton(onClick = { controller.setAuthModalVisible(true) }) { Icon(Icons.Default.AccountCircle, contentDescription = stringResource(R.string.video_account), tint = if (state.isSignedIn) VideoHubDesign.AccentGreen else Color.White) }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Default.Settings, contentDescription = stringResource(R.string.video_settings), tint = Color.White) }
            }
            val embeddedChips: @Composable (Modifier) -> Unit = { mod ->
                FaserfGlassChipRow(modifier = mod) {
                    embeddedSections.forEach { sec ->
                        val isSel = if (isTv) state.activeFilter == sec else when (sec) {
                            VideoHubSection.RECOMMENDED -> state.activeFilter == VideoHubSection.RECOMMENDED
                            VideoHubSection.LIVE -> state.activeFilter == VideoHubSection.LIVE
                            else -> sec == activePrimary
                        }
                        FaserfGlassChip(label = sectionLabels[sec].orEmpty(), selected = isSel, onClick = { if (sec == VideoHubSection.LIVE || (isTv && sec == VideoHubSection.SEARCH)) controller.selectSection(sec) else onSelectPrimary(sec) }, icon = sectionIcon(sec), accentColor = VideoHubDesign.AccentBrand)
                    }
                }
            }
            Column(modifier = Modifier.fillMaxSize()) {
                if (isTv) {
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        embeddedChips(Modifier.weight(1f)); embeddedIcons()
                    }
                } else {
                    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                        if (onOpenShorts != null) TextButton(onClick = { onOpenShorts(null) }) { Text(stringResource(R.string.videohub_shorts_arrow), color = VideoHubDesign.AccentPurple) } else Spacer(Modifier.height(1.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) { embeddedIcons() }
                    }
                    embeddedChips(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp))
                }
                if (state.suggestEmergencyPwa) EmergencyPwaBanner(controller::openEmergencyPwa, controller::dismissEmergencyPwaSuggestion)
                if (activePrimary == VideoHubSection.LIBRARY) VideoSubSectionBar(state.activeFilter, controller::selectSection)
                if (state.activeFilter == VideoHubSection.SEARCH) {
                    VideoHubSearchBar(state.searchQuery, state.isSearching, controller::updateSearchQuery) {
                        scope.launch { controller.search(state.searchQuery) }
                    }
                }
                SectionContent(
                    state = state, isTv = isTv, compact = isCompactLandscape,
                    onPlay = playPhoneItem,
                    onPlayPlaylist = { pl -> scope.launch { controller.playPlaylist(pl) } },
                    onPlayOffline = { dl -> controller.playOfflineDownload(dl) },
                    onOpenChannel = openChannel,
                    onToggleWatchLater = controller::toggleWatchLater,
                    onDownload = { controller.requestDownload(it, audioOnly = false) },
                    onDeleteBookmark = controller::deleteBookmark,
                    onDeleteDownload = controller::deleteDownload,
                    onLoadMore = { scope.launch { controller.loadMoreActiveSection() } },
                    onRetry = { scope.launch { controller.loadFeeds(isAutoLoad = false) } },
                    modifier = Modifier.weight(1f),
                )
            }
        } else {
            val cleanVersion = state.runtimeConfigVersion.trim().takeIf { it.isNotEmpty() && !it.startsWith("Tier ", ignoreCase = true) }
            val sectionLabels = VideoHubSection.PRIMARY_SECTIONS.associateWith { stringResource(sectionLabelRes(it)) }
            val videoTabs = remember(sectionLabels) {
                VideoHubSection.PRIMARY_SECTIONS.map { sec -> FaserfVirtualTab(id = sec.name, label = sectionLabels[sec].orEmpty(), icon = sectionIcon(sec)) }
            }
            FaserfVirtualAppShell(
                title = stringResource(R.string.video_title),
                subtitle = cleanVersion?.let { stringResource(R.string.video_runtime_config_format, it) }.orEmpty(),
                accentColor = VideoHubDesign.AccentBrand,
                isTv = false,
                onBack = onBack,
                tabs = videoTabs,
                selectedTabId = activePrimary.name,
                onSelectTab = { id -> VideoHubSection.PRIMARY_SECTIONS.firstOrNull { it.name == id }?.let(onSelectPrimary) },
                actions = {
                    IconButton(onClick = { scope.launch { controller.refreshFeedsSilently() } }) { Icon(Icons.Default.Refresh, contentDescription = stringResource(R.string.video_refresh), tint = Color.White) }
                    IconButton(onClick = { controller.setAuthModalVisible(true) }) { Icon(Icons.Default.AccountCircle, contentDescription = stringResource(R.string.video_account), tint = if (state.isSignedIn) VideoHubDesign.AccentGreen else Color.White) }
                },
                overflowMenuContent = { dismiss ->
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Default.Public, null) }, text = { Text(stringResource(R.string.video_emergency_pwa_label)) }, onClick = { dismiss(); controller.openEmergencyPwa() })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Default.VisibilityOff, null) }, text = { Text(stringResource(if (state.incognitoMode) R.string.video_incognito_on else R.string.video_incognito)) }, onClick = { dismiss(); controller.toggleIncognito() })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Default.AutoAwesome, null) }, text = { Text(stringResource(R.string.video_glass_mode)) }, onClick = { dismiss(); controller.updateSettings { it.copy(liquidGlassEnabled = !it.liquidGlassEnabled) } })
                    DropdownMenuItem(leadingIcon = { Icon(Icons.Default.Settings, null) }, text = { Text(stringResource(R.string.video_settings)) }, onClick = { dismiss(); onOpenSettings() })
                },
                transparentBackground = true,
            ) {
                if (state.suggestEmergencyPwa) EmergencyPwaBanner(controller::openEmergencyPwa, controller::dismissEmergencyPwaSuggestion)
                VideoSubSectionBar(state.activeFilter, controller::selectSection)
                if (state.activeFilter == VideoHubSection.SEARCH) {
                    VideoHubSearchBar(state.searchQuery, state.isSearching, controller::updateSearchQuery) {
                        scope.launch { controller.search(state.searchQuery) }
                    }
                }
                if (onOpenShorts != null) {
                    TextButton(onClick = { onOpenShorts(null) }, modifier = Modifier.padding(horizontal = 12.dp)) {
                        Text(stringResource(R.string.videohub_shorts_arrow), color = VideoHubDesign.AccentPurple)
                    }
                }
                SectionContent(
                    state = state, isTv = false, compact = isCompactLandscape,
                    onPlay = playPhoneItem,
                    onPlayPlaylist = { pl -> scope.launch { controller.playPlaylist(pl) } },
                    onPlayOffline = { dl -> controller.playOfflineDownload(dl) },
                    onOpenChannel = openChannel,
                    onToggleWatchLater = controller::toggleWatchLater,
                    onDownload = { controller.requestDownload(it, audioOnly = false) },
                    onDeleteBookmark = controller::deleteBookmark,
                    onDeleteDownload = controller::deleteDownload,
                    onLoadMore = { scope.launch { controller.loadMoreActiveSection() } },
                    onRetry = { scope.launch { controller.loadFeeds(isAutoLoad = false) } },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        if (state.isResolvingPlayback) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.6f)), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    CircularProgressIndicator(color = VideoHubDesign.AccentRed)
                    Text(stringResource(R.string.video_resolving_stream), color = Color.White, fontSize = 13.sp)
                }
            }
        }

        if (state.isAuthModalVisible) {
            VideoHubAccountAndImportDialog(
                authSession = state.authSession,
                accounts = state.accounts,
                challenge = state.deviceCodeChallenge,
                syncAcrossDevices = state.videoSettings.syncAuthAcrossDevices,
                statusMessage = state.syncStatusMessage,
                importStatusMessage = state.importStatusMessage,
                activeVideoId = state.activePlayback?.videoId ?: state.activePlayingItem?.videoId,
                onStartFlow = { scope.launch { controller.startDeviceCodeSignIn() } },
                onPoll = { scope.launch { controller.pollDeviceCodeSignIn() } },
                onSyncHub = { scope.launch { controller.syncYouTubeAuthFromHub() } },
                onSwitchAccount = { id -> scope.launch { controller.switchAccount(id) } },
                onRemoveAccount = { id -> scope.launch { controller.removeAccount(id) } },
                onSignOutEverywhere = { scope.launch { controller.signOutEverywhere() } },
                onImportSubscriptions = { raw -> controller.importSubscriptions(raw) },
                onDismiss = { controller.setAuthModalVisible(false) },
                isTv = isTv,
                accountTier = state.accountTier,
                strictFreeTierFiltering = state.strictFreeTierFiltering,
                separatePerDeviceAuth = state.separatePerDeviceAuth,
                onToggleStrictFreeTier = controller::setStrictFreeTierFiltering,
                onToggleSeparatePerDevice = controller::setSeparatePerDeviceAuth,
                onOpenWebViewSignIn = onOpenWebViewSignIn,
            )
        }
        if (state.showEmergencyPwa) {
            EmergencyMediaPwaHost(
                service = if (isTv) EmergencyMediaService.YOUTUBE_TV else EmergencyMediaService.YOUTUBE_MOBILE,
                sessionBridge = pwaBridge,
                onReturnToNative = controller::closeEmergencyPwa,
                isTv = isTv,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
    }
    if (hasSubScreen) {
        PredictiveLayerPeekContainer(backState.progress, backState.swipeEdge, Modifier.fillMaxSize(), rememberIsReducedMotion(), underneathContent = feedContent) {
            if (showPlayer && playback != null) NativeVideoPlayerScreen(
                controller, state, playback, isTv,
                onBack = { controller.dismissPlayer(); if (finishOnEnded) onVideoEnded?.invoke() },
                onMinimize = if (finishOnEnded) null else { posMs -> controller.minimizePlayer(posMs) },
                onVideoEnded = {
                    if (state.queue.isNotEmpty() && !finishOnEnded) {
                        scope.launch { if (!controller.playNextInQueue()) { controller.dismissPlayer(); onVideoEnded?.invoke() } }
                    } else {
                        controller.dismissPlayer(); onVideoEnded?.invoke()
                    }
                },
                onPlayAudioOnly = onPlayAudioOnly, onSwitchToMusic = onSwitchToMusic,
                onOpenChannel = { chId, chName -> scope.launch { controller.openChannel(chId, chName) } }, handleBack = false,
            ) else if (activeChannelId != null) VideoChannelPageScreen(
                activeChannelId, state.activeChannelName, state.channelVideos, state.playlists, state.watchLaterIds,
                activeChannelId in state.subscribedChannelIds, controller.sponsorWhitelist.isWhitelisted(activeChannelId, state.activeChannelName),
                state.isLoadingChannel, isTv, onBack = controller::closeChannel,
                onToggleSubscribe = { controller.toggleSubscription(activeChannelId, state.activeChannelName) },
                onToggleWhitelist = { controller.toggleChannelWhitelist(activeChannelId, state.activeChannelName) },
                onPlayVideo = { item -> val vid = item.videoId.ifBlank { item.id }; if (item.isShort && state.videoSettings.redirectShortsToShortsApp && onOpenShorts != null) { controller.closeChannel(); onOpenShorts(vid) } else scope.launch { controller.closeChannel(); controller.playVideoById(vid) } },
                onPlayPlaylist = { pl -> scope.launch { controller.closeChannel(); controller.playPlaylist(pl) } },
                onToggleWatchLater = { controller.toggleWatchLater(it) }, onDownload = { controller.requestDownload(it, audioOnly = false) },
                modifier = Modifier.padding(horizontal = if (isTv) 28.dp else 0.dp, vertical = if (isTv) 20.dp else 0.dp), handleBack = false,
            )
        }
    } else feedContent()
}

@Composable
private fun SectionContent(
    state: VideoHubUiState,
    isTv: Boolean,
    compact: Boolean,
    onPlay: (videoId: String, startSec: Long) -> Unit,
    onPlayPlaylist: (VideoPlaylistRef) -> Unit,
    onPlayOffline: (VideoDownloadItem) -> Unit,
    onOpenChannel: (VideoHubItem) -> Unit,
    onToggleWatchLater: (VideoHubItem) -> Boolean,
    onDownload: (VideoHubItem) -> Unit,
    onDeleteBookmark: (String) -> Unit,
    onDeleteDownload: (String) -> Unit,
    onLoadMore: () -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bottomInset = LocalBottomBarInsetDp.current
    Box(modifier = modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        when {
            state.isLoading && !state.hasAnyFeedContent -> CircularProgressIndicator(color = VideoHubDesign.AccentBrand, modifier = Modifier.align(Alignment.Center))
            state.activeFilter == VideoHubSection.PLAYLISTS -> Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                VideoHubPlaylistsRow(state.playlists, state.downloads, onPlayPlaylist, onPlayOffline, onDeleteDownload)
                Spacer(Modifier.height(bottomInset + 12.dp))
            }
            state.activeFilter == VideoHubSection.BOOKMARKS -> Column(modifier = Modifier.verticalScroll(rememberScrollState()).padding(vertical = 8.dp)) {
                VideoHubBookmarksList(state.bookmarks, onOpen = { bm -> onPlay(bm.videoId, bm.positionMs / 1000L) }, onDelete = onDeleteBookmark)
                Spacer(Modifier.height(bottomInset + 12.dp))
            }
            state.activeItems.isEmpty() -> {
                val cleanSubtitle = state.errorMessage?.trim()?.takeIf { it.isNotEmpty() && !it.startsWith("Tier ", ignoreCase = true) }
                Column(
                    modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(top = if (compact) 8.dp else 20.dp, bottom = bottomInset + 20.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    FaserfEmptyStateCard(
                        title = stringResource(if (state.activeFilter == VideoHubSection.SEARCH) R.string.video_empty_search else R.string.video_empty_feed),
                        subtitle = cleanSubtitle,
                        icon = if (state.activeFilter == VideoHubSection.SEARCH) Icons.Default.Search else Icons.Default.VideoLibrary,
                        actionLabel = stringResource(R.string.video_retry),
                        onAction = onRetry,
                        accentColor = VideoHubDesign.AccentBrand,
                        compact = compact,
                        modifier = Modifier.widthIn(max = 460.dp),
                    )
                }
            }
            else -> LazyVerticalGrid(
                columns = GridCells.Adaptive(minSize = if (isTv) 220.dp else 260.dp),
                contentPadding = PaddingValues(top = 10.dp, bottom = bottomInset + 24.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(state.activeItems, key = { it.id }) { item ->
                    VideoHubItemCard(
                        item = item, isTv = isTv,
                        isSavedWatchLater = (item.videoId.ifBlank { item.id }) in state.watchLaterIds,
                        onPlay = { onPlay(item.videoId.ifBlank { item.id }, 0L) },
                        onToggleWatchLater = { onToggleWatchLater(item) },
                        onDownload = { onDownload(item) },
                        onOpenChannel = if (item.channelId.isNotBlank() || item.channelName.isNotBlank()) { { onOpenChannel(item) } } else null,
                    )
                }
                if (state.canLoadMoreActiveSection) {
                    item(span = { GridItemSpan(maxLineSpan) }) {
                        Box(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            OutlinedButton(enabled = !state.isLoadingMore, onClick = onLoadMore) {
                                Text(stringResource(if (state.isLoadingMore) R.string.video_loading else R.string.video_load_more))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VideoSubSectionBar(active: VideoHubSection, onSelect: (VideoHubSection) -> Unit) {
    val subs = when (active.toPrimarySection()) {
        VideoHubSection.RECOMMENDED -> listOf(VideoHubSection.RECOMMENDED, VideoHubSection.LIVE)
        VideoHubSection.LIBRARY -> listOf(VideoHubSection.HISTORY, VideoHubSection.WATCH_LATER, VideoHubSection.PLAYLISTS, VideoHubSection.BOOKMARKS)
        else -> emptyList()
    }
    if (subs.isEmpty()) return
    FaserfGlassChipRow(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)) {
        subs.forEach { sec ->
            FaserfGlassChip(label = stringResource(sectionLabelRes(sec)), selected = active == sec || (active == VideoHubSection.LIBRARY && sec == VideoHubSection.HISTORY), onClick = { onSelect(sec) }, icon = sectionIcon(sec), accentColor = VideoHubDesign.AccentBrand)
        }
    }
}

@Composable
private fun EmergencyPwaBanner(onOpenWeb: () -> Unit, onDismiss: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp).background(VideoHubDesign.AccentAmber.copy(alpha = 0.16f)).padding(horizontal = 12.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.video_emergency_pwa_banner), color = Color.White, fontSize = 11.sp, modifier = Modifier.weight(1f))
        TextButton(onClick = onOpenWeb) { Text(stringResource(R.string.video_emergency_pwa_open), color = VideoHubDesign.AccentTeal, fontSize = 11.sp) }
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.video_dismiss), color = Color.White.copy(alpha = 0.72f), fontSize = 11.sp) }
    }
}
