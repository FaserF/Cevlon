// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.media

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cast
import androidx.compose.material.icons.rounded.CastConnected
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.LiveTv
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Subscriptions
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.designsystem.dpad.rememberIsReducedMotion
import de.faserf.designsystem.motion.PredictiveLayerPeekContainer
import de.faserf.designsystem.motion.rememberPredictiveBackScrubState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.flick.tv.EcosystemGlueHelpers
import app.flick.tv.EcosystemOverlay
import app.flick.tv.FaserfEcosystemHost
import app.flick.tv.R
import de.faserf.cast.transport.CastSessionState
import de.faserf.cinema.player.CinemaPlayerIntentBuilder
import de.faserf.cinema.ui.CinemaCastSheet
import de.faserf.cinema.ui.CinemaDetailScreen
import de.faserf.cinema.ui.CrossServerSearchScreen
import de.faserf.cinema.ui.ExploreCatalogTab
import de.faserf.cinema.ui.LibraryBrowseTab
import de.faserf.cinema.ui.LiveTvEpgTab
import de.faserf.cinema.ui.OfflineDownloadsTab
import de.faserf.cinema.ui.SeerrHubScreen
import de.faserf.cinema.ui.ServerVaultWizard
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.trackers.ExploreCatalogConfig
import de.faserf.designsystem.shell.FaserfMediaShell
import de.faserf.designsystem.shell.FaserfPillActionOrb
import de.faserf.designsystem.shell.FaserfVirtualTab
import de.faserf.designsystem.shell.MediaSourceOption
import de.faserf.designsystem.stage.FaserfGlassAmbientStage
import de.faserf.streaminghub.StreamingHubScreen
import de.faserf.videohub.ui.NativeVideoHubScreen
import kotlinx.coroutines.launch

enum class UnifiedMediaTab(val id: String) {
    FOR_YOU("for_you"),
    CINEMA("cinema"),
    VIDEO("video"),
    LIVE_OFFLINE("live_offline");

    companion object {
        fun fromRaw(raw: String?): UnifiedMediaTab = when (raw?.trim()?.lowercase()) {
            "cinema", "library", "libraries", "movies", "series", "collections", "seerr",
            "streaming", "streaming_hub", "streaming-hub",
            -> CINEMA
            "video", "videos", "youtube" -> VIDEO
            "live", "live_tv", "downloads", "offline", "live_offline" -> LIVE_OFFLINE
            else -> FOR_YOU
        }
    }
}

/**
 * Unified 4-Tab Super-Media-Hub built on [FaserfMediaShell]:
 * 1. For You (cross-ranked across Cinema + Video + Streaming + Live TV)
 * 2. Cinema (Libraries, Requests/Seerr, Discover, AI Search, Streaming Hub)
 * 3. Video (Native YouTube Hub + Emergency YouTube Web PWA)
 * 4. Live & Offline (Live TV EPG + Downloads)
 */
@Composable
fun UnifiedMediaVirtualAppScreen(
    ecosystem: FaserfEcosystemHost,
    isTv: Boolean,
    initialTab: String? = null,
    initialItemId: String? = null,
    initialServerId: String? = null,
    initialVideoId: String? = null,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val coordinator = ecosystem.cinemaCoordinator
    val offlineStore = ecosystem.cinemaOfflineStore
    val vault by coordinator.vaultManager.vault.collectAsStateWithLifecycle()
    val castState by coordinator.castSender.sessionState.collectAsStateWithLifecycle()

    var activeTab by remember(initialTab, initialVideoId, initialItemId) {
        mutableStateOf(
            when {
                !initialVideoId.isNullOrBlank() -> UnifiedMediaTab.VIDEO
                !initialItemId.isNullOrBlank() -> UnifiedMediaTab.CINEMA
                else -> UnifiedMediaTab.fromRaw(initialTab)
            },
        )
    }
    var activeVideoId by remember(initialVideoId) { mutableStateOf(initialVideoId) }
    var cinemaSubMode by remember(initialTab) {
        val norm = initialTab?.trim()?.lowercase()
        mutableStateOf(
            when (norm) {
                "seerr" -> "explore"
                "streaming", "streaming_hub", "streaming-hub" -> "streaming"
                else -> "library"
            },
        )
    }
    val cinemaInitialFilter = remember(initialTab) {
        initialTab?.trim()?.lowercase()?.takeIf { it in setOf("movies", "series", "collections") }
    }
    var liveOfflineMode by remember { mutableStateOf("live") }
    var showSearch by remember(initialTab) { mutableStateOf(initialTab.equals("search", ignoreCase = true)) }
    var selectedItem by remember { mutableStateOf<MediaItem?>(null) }
    var showVaultWizard by remember { mutableStateOf(false) }
    var showCastSheet by remember { mutableStateOf(false) }
    var showYtWebLogin by remember { mutableStateOf(false) }

    fun openCinemaItemById(itemId: String, serverId: String?) {
        scope.launch {
            if (coordinator.vaultManager.vault.value.servers.isEmpty()) {
                coordinator.vaultManager.syncFromEcosystemConfig()
            }
            val currentVault = coordinator.vaultManager.vault.value
            val matchedServerId = serverId?.takeIf { it.isNotBlank() }?.let { rawSrv ->
                currentVault.servers.firstOrNull { srv ->
                    srv.id.equals(rawSrv, ignoreCase = true) ||
                        srv.name.equals(rawSrv, ignoreCase = true) ||
                        srv.normalizedBaseUrls.any { it.contains(rawSrv, ignoreCase = true) }
                }?.id ?: currentVault.activeServerId
            }
            val srv = coordinator.vaultManager.ensureUserIdResolved(matchedServerId)
                ?: coordinator.vaultManager.ensureUserIdResolved(null)
            val client = srv?.let(coordinator.vaultManager::clientFor)
                ?: coordinator.vaultManager.clientForServerId(matchedServerId)
                ?: coordinator.vaultManager.activeServer?.let(coordinator.vaultManager::clientFor)
            val detail = if (client != null) {
                runCatching { client.browse.getItemDetails(itemId) }.getOrNull()
            } else null
            if (detail != null) {
                selectedItem = detail
            } else {
                activeTab = UnifiedMediaTab.CINEMA
                showSearch = true
            }
        }
    }

    LaunchedEffect(Unit) {
        coordinator.vaultManager.syncFromEcosystemConfig()
        coordinator.vaultManager.ensureAllUserIdsResolved()
        ecosystem.unifiedContinueRepo.refresh()
    }
    LaunchedEffect(initialItemId, initialServerId, vault.activeServerId, vault.servers.size) {
        if (!initialItemId.isNullOrBlank() && selectedItem == null && vault.servers.isNotEmpty()) {
            openCinemaItemById(initialItemId, initialServerId)
        }
    }

    val reducedMotion = rememberIsReducedMotion()
    val detailBackScrub = rememberPredictiveBackScrubState(enabled = selectedItem != null && !showCastSheet && !showVaultWizard) {
        selectedItem = null
    }
    val searchBackScrub = rememberPredictiveBackScrubState(enabled = showSearch && selectedItem == null && !showCastSheet && !showVaultWizard) {
        showSearch = false
    }
    rememberPredictiveBackScrubState(
        enabled = showCastSheet || showVaultWizard || (activeTab != UnifiedMediaTab.FOR_YOU && selectedItem == null && !showSearch),
    ) {
        when {
            showCastSheet -> showCastSheet = false
            showVaultWizard -> showVaultWizard = false
            activeTab != UnifiedMediaTab.FOR_YOU -> activeTab = UnifiedMediaTab.FOR_YOU
        }
    }

    val launchItem: (MediaItem, String?, Long, Boolean) -> Unit = { target, sourceId, startMs, forceExt ->
        val srvJson = coordinator.vaultManager.vault.value.findById(target.serverId)?.toJson()?.toString()
        val cfgJson = coordinator.settingsStore.current.exportJson(0)
        context.startActivity(
            CinemaPlayerIntentBuilder.playItem(
                context = context,
                serverId = target.serverId,
                itemId = target.id,
                title = target.name,
                mediaSourceId = sourceId,
                startMs = startMs,
                serverSnapshotJson = srvJson,
                settingsSnapshotJson = cfgJson,
                forceExternal = forceExt,
            ).apply {
                if (context !is android.app.Activity) addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }
    val launchChannel: (String, String, String) -> Unit = { serverId, channelId, title ->
        val srvJson = coordinator.vaultManager.vault.value.findById(serverId)?.toJson()?.toString()
        val cfgJson = coordinator.settingsStore.current.exportJson(0)
        context.startActivity(
            CinemaPlayerIntentBuilder.playLiveChannel(
                context = context,
                serverId = serverId,
                channelId = channelId,
                title = title,
                serverSnapshotJson = srvJson,
                settingsSnapshotJson = cfgJson,
            ).apply {
                if (context !is android.app.Activity) addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
            },
        )
    }

    val serverSources = remember(vault.servers) {
        buildList {
            vault.servers.forEach { srv ->
                add(MediaSourceOption(id = srv.id, label = srv.name, subtitle = srv.preferredUrl ?: srv.normalizedBaseUrls.firstOrNull().orEmpty(), accentColor = Color(0xFF818CF8)))
            }
            add(MediaSourceOption(id = "_manage_servers", label = "Manage servers…", subtitle = "Add Jellyfin / Emby or configure sources", accentColor = Color(0xFFA78BFA)))
        }
    }
    val tabs = listOf(
        FaserfVirtualTab(UnifiedMediaTab.FOR_YOU.id, stringResource(R.string.media_tab_discover), Icons.Rounded.Explore),
        FaserfVirtualTab(UnifiedMediaTab.CINEMA.id, stringResource(R.string.media_tab_library), Icons.Rounded.Movie),
        FaserfVirtualTab(UnifiedMediaTab.VIDEO.id, stringResource(R.string.media_tab_videos), Icons.Rounded.PlayCircle),
        FaserfVirtualTab(UnifiedMediaTab.LIVE_OFFLINE.id, stringResource(R.string.media_tab_live_offline), Icons.Rounded.LiveTv),
    )
    val castConnected = castState is CastSessionState.Connected
    val videoUi by ecosystem.videoHubController.uiState.collectAsState()
    val hideMiniForVideo = activeTab == UnifiedMediaTab.VIDEO && videoUi.activePlayback != null && !videoUi.isPlayerMinimized

    val mainShellContent: @Composable () -> Unit = {
    FaserfGlassAmbientStage(modifier = Modifier.fillMaxSize()) {
    FaserfMediaShell(
        title = "Media",
        accentColor = Color(0xFF38BDF8),
        isTv = isTv,
        onBack = { if (showSearch) showSearch = false else onBack() },
        tabs = tabs,
        selectedTabId = activeTab.id,
        onSelectTab = { id ->
            showSearch = false
            activeTab = UnifiedMediaTab.fromRaw(id)
        },
        sources = if (vault.servers.isNotEmpty() && activeTab in setOf(UnifiedMediaTab.FOR_YOU, UnifiedMediaTab.CINEMA, UnifiedMediaTab.LIVE_OFFLINE)) serverSources else emptyList(),
        selectedSourceId = vault.activeServerId,
        onSelectSource = { sid ->
            if (sid == "_manage_servers") showVaultWizard = true
            else coordinator.vaultManager.selectActiveServer(sid)
        },
        sourceSheetTitle = "Media server",
        trailingActionOrb = FaserfPillActionOrb(
            icon = Icons.Rounded.Search,
            contentDescription = "Global Search",
            selected = showSearch,
            onClick = { showSearch = !showSearch },
        ),
        actions = {
            if (isTv) {
                IconButton(onClick = { ecosystem.openOverlay(EcosystemOverlay.Music) }) {
                    Icon(Icons.Rounded.LibraryMusic, contentDescription = "Open Music", tint = MaterialTheme.colorScheme.onSurface)
                }
            }
            IconButton(onClick = { showCastSheet = true }) {
                Icon(
                    imageVector = if (castConnected) Icons.Rounded.CastConnected else Icons.Rounded.Cast,
                    contentDescription = "Cast",
                    tint = if (castConnected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                )
            }
        },
        overflowMenuContent = { dismiss ->
            if (!isTv) {
                DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.LibraryMusic, null) }, text = { Text(stringResource(R.string.media_open_music)) }, onClick = { dismiss(); ecosystem.openOverlay(EcosystemOverlay.Music) })
            }
            DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.Storage, null) }, text = { Text(stringResource(R.string.media_servers_and_vault)) }, onClick = { dismiss(); showVaultWizard = true })
            DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.VideoLibrary, null) }, text = { Text(stringResource(R.string.media_requests_seerr)) }, onClick = { dismiss(); activeTab = UnifiedMediaTab.CINEMA; cinemaSubMode = "explore" })
            DropdownMenuItem(leadingIcon = { Icon(Icons.Rounded.Download, null) }, text = { Text(stringResource(R.string.media_downloads)) }, onClick = { dismiss(); activeTab = UnifiedMediaTab.LIVE_OFFLINE; liveOfflineMode = "downloads" })
        },
        miniPlayerSlot = if (hideMiniForVideo) null else ({
            UnifiedMediaMiniPlayerBar(
                ecosystem = ecosystem,
                onOpenQuickRemote = null,
                onSwitchToVideo = { showSearch = false; activeTab = UnifiedMediaTab.VIDEO },
            )
        }),
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            val tabBodyContent: @Composable () -> Unit = {
                androidx.compose.animation.AnimatedContent(
                    targetState = activeTab,
                    transitionSpec = {
                        val dir = if (targetState.ordinal >= initialState.ordinal) 1 else -1
                        (fadeIn(tween(190, easing = de.faserf.designsystem.motion.FaserfMotion.EaseEmphasized)) +
                            slideInHorizontally(de.faserf.designsystem.motion.FaserfMotion.spatialStandard()) { dir * (it / 18) }) togetherWith
                            (fadeOut(tween(130)) + slideOutHorizontally(tween(150)) { -dir * (it / 24) })
                    },
                    label = "media_tab_transition",
                ) { tab ->
                when (tab) {
                    UnifiedMediaTab.FOR_YOU -> UnifiedMediaForYouTab(
                        ecosystem = ecosystem,
                        isTv = isTv,
                        onOpenCinemaItem = { selectedItem = it },
                        onPlayCinemaItem = { item, sourceId -> launchItem(item, sourceId, item.playbackPositionMs, false) },
                        onOpenCinemaById = { itemId, srvId -> openCinemaItemById(itemId, srvId.ifBlank { null }) },
                        onOpenVideoId = { vid -> activeVideoId = vid; activeTab = UnifiedMediaTab.VIDEO },
                        onOpenStreamingTab = { cinemaSubMode = "streaming"; activeTab = UnifiedMediaTab.CINEMA },
                        onConnectServer = { showVaultWizard = true },
                        onOpenDownloads = { activeTab = UnifiedMediaTab.LIVE_OFFLINE; liveOfflineMode = "downloads" },
                    )
                    UnifiedMediaTab.CINEMA -> Column(modifier = Modifier.fillMaxSize()) {
                        de.faserf.designsystem.components.FaserfScrollableChipBar(isTv = isTv, verticalPadding = if (isTv) 2.dp else 4.dp) {
                            item("sub_lib") { MediaSubModeChip(stringResource(R.string.media_tab_library), cinemaSubMode == "library", isTv) { cinemaSubMode = "library" } }
                            item("sub_stream") { MediaSubModeChip(stringResource(R.string.media_tab_streaming), cinemaSubMode == "streaming", isTv) { cinemaSubMode = "streaming" } }
                            item("sub_req") { MediaSubModeChip(stringResource(R.string.media_sub_requests), cinemaSubMode == "explore", isTv) { cinemaSubMode = "explore" } }
                            item("sub_disc") { MediaSubModeChip(stringResource(R.string.media_sub_discover), cinemaSubMode == "trackers", isTv) { cinemaSubMode = "trackers" } }
                            item("sub_ai") { MediaSubModeChip(stringResource(R.string.media_sub_ai_search), cinemaSubMode == "ai_search", isTv) { cinemaSubMode = "ai_search" } }
                        }
                        when (cinemaSubMode) {
                            "streaming" -> StreamingHubScreen(
                                controller = ecosystem.pluginRuntime.streamingHubController,
                                isTv = isTv,
                                modifier = Modifier.fillMaxSize(),
                                embedded = true,
                                onOpenPluginSettings = { ecosystem.openOverlay(EcosystemOverlay.StoreAndPlugins(initialTab = "official", initialPluginSlug = de.faserf.pluginstore.BuiltinPluginConfigMappings.SLUG_STREAMING_HUB)) },
                            )
                            "explore" -> SeerrHubScreen(coordinator = coordinator, onOpenLocalItem = { selectedItem = it }, onPlayStreamHub = { _, url ->
                                app.flick.tv.home.openExternalVideo(context, ecosystem.configStore, url) { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_SHORT).show() }
                            })
                            "trackers" -> {
                                    val ecoCfg by ecosystem.configStore.state.collectAsState()
                                ExploreCatalogTab(
                                    config = ExploreCatalogConfig(ecoCfg.seerrUrl.takeIf { it.isNotBlank() }, ecoCfg.seerrApiKey.takeIf { it.isNotBlank() }),
                                    onOpenLocalItem = { srvId, itemId -> openCinemaItemById(itemId, srvId) },
                                    onRequestExternal = { cinemaSubMode = "explore" },
                                )
                            }
                            "ai_search" -> CrossServerSearchScreen(
                                coordinator = coordinator,
                                onOpenItem = { selectedItem = it },
                            )
                            else -> LibraryBrowseTab(coordinator, onOpenItem = { selectedItem = it }, onShufflePlay = { launchItem(it, null, it.playbackPositionMs, false) }, initialFilter = cinemaInitialFilter)
                        }
                    }
                    UnifiedMediaTab.VIDEO -> NativeVideoHubScreen(
                        controller = ecosystem.videoHubController,
                        configStore = ecosystem.configStore,
                        isTv = isTv,
                        onBack = { activeTab = UnifiedMediaTab.FOR_YOU },
                        onOpenSettings = onOpenSettings,
                        onPlayAudioOnly = { vid, title, url -> EcosystemGlueHelpers.handoffVideoToAudioPlayer(ecosystem, vid, title, url) },
                            onOpenShorts = if (!isTv) ({ vid -> ecosystem.openOverlay(EcosystemOverlay.Shorts(initialUrlOrId = vid, initialProvider = "youtube")) }) else null,
                        initialVideoId = activeVideoId,
                        embedded = true,
                        onOpenWebViewSignIn = if (!isTv) ({ showYtWebLogin = true }) else null,
                    )
                    UnifiedMediaTab.LIVE_OFFLINE -> Column(modifier = Modifier.fillMaxSize()) {
                        de.faserf.designsystem.components.FaserfScrollableChipBar(isTv = isTv, verticalPadding = if (isTv) 2.dp else 4.dp) {
                            item("sub_live") { MediaSubModeChip(stringResource(R.string.media_live_tv), liveOfflineMode == "live", isTv) { liveOfflineMode = "live" } }
                            item("sub_dl") { MediaSubModeChip(stringResource(R.string.media_downloads), liveOfflineMode == "downloads", isTv) { liveOfflineMode = "downloads" } }
                        }
                        if (liveOfflineMode == "downloads") OfflineDownloadsTab(offlineStore)
                        else LiveTvEpgTab(coordinator, onTuneChannel = launchChannel)
                    }
                }
                }
            }
            if (showSearch) {
                PredictiveLayerPeekContainer(
                    progress = searchBackScrub.progress,
                    swipeEdge = searchBackScrub.swipeEdge,
                    reducedMotion = reducedMotion,
                    underneathContent = tabBodyContent,
                    foregroundContent = {
                        GlobalMediaSearchOverlay(
                            ecosystem = ecosystem,
                            onOpenCinemaItem = { itemId, srvId ->
                                showSearch = false
                                openCinemaItemById(itemId, srvId.ifBlank { null })
                            },
                            onOpenVideoId = { vid ->
                                showSearch = false
                                activeVideoId = vid
                                activeTab = UnifiedMediaTab.VIDEO
                            },
                        )
                    },
                )
            } else {
                tabBodyContent()
            }
        }
    }
    }
    }
    val currentSelectedItem = selectedItem
    if (currentSelectedItem != null) {
        PredictiveLayerPeekContainer(
            progress = detailBackScrub.progress,
            swipeEdge = detailBackScrub.swipeEdge,
            reducedMotion = reducedMotion,
            underneathContent = mainShellContent,
            foregroundContent = {
                CinemaDetailScreen(
                    item = currentSelectedItem,
                    coordinator = coordinator,
                    offlineStore = offlineStore,
                    onPlay = { target, sourceId, startMs -> launchItem(target, sourceId, startMs, false) },
                    onPlayExternally = { target, sourceId, startMs -> launchItem(target, sourceId, startMs, true) },
                    onOpenCast = { showCastSheet = true },
                    onBack = { selectedItem = null },
                )
            },
        )
    } else {
        mainShellContent()
    }

    if (showVaultWizard) {
        ServerVaultWizard(
            vaultManager = coordinator.vaultManager,
            onSwitchProfile = { server -> coordinator.vaultManager.selectActiveServer(server.id); showVaultWizard = false },
            onDismiss = { showVaultWizard = false },
        )
    }
    if (showCastSheet) {
        CinemaCastSheet(coordinator = coordinator, activeItem = selectedItem, onDismiss = { showCastSheet = false })
    }
    if (showYtWebLogin) {
        de.faserf.mediahub.accounts.ProviderWebViewLoginDialog(
            provider = "youtube",
            onCaptured = { _ -> showYtWebLogin = false; ecosystem.videoHubController.setAuthModalVisible(false); scope.launch { ecosystem.videoHubController.syncYouTubeAuthFromHub() } },
            onDismiss = { showYtWebLogin = false },
        )
    }
}

@Composable
private fun MediaSubModeChip(label: String, selected: Boolean, isTv: Boolean, onClick: () -> Unit) {
    if (!isTv) {
        de.faserf.designsystem.components.FaserfSingleLineFilterChip(label = label, selected = selected, onClick = onClick, isTv = false)
        return
    }
    val cs = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) cs.primary else cs.surfaceContainerHigh.copy(alpha = 0.72f),
        contentColor = if (selected) cs.onPrimary else cs.onSurface,
        modifier = Modifier.faserfFocus(CircleShape, accent = cs.primary, borderWidth = 2.dp, focusedScale = 1.05f),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}
