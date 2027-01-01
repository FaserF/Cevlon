// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Input
import androidx.compose.material.icons.filled.Apps
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.ui.theme.TvLayout
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SeerrWallpaperItem
import de.faserf.common.SmartFeedAction
import de.faserf.common.SmartFeedCard
import de.faserf.common.TvChannelKind
import de.faserf.common.TvHomeChannelConfig
import de.faserf.common.TvHomeChannelsCodec
import de.faserf.designsystem.glass.SkeletonMediaRow
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.plugin.PluginShelf
import de.faserf.videohub.VideoHomeFeedRow
import de.faserf.videohub.VideoHubItem
import kotlinx.coroutines.launch
internal data class FlickHomeRowContext(
    val state: HomeState,
    val actions: HomeActions,
    val child: Boolean,
    val appsEmpty: Boolean,
    val displayedApps: List<AppEntry>,
    val moving: String?,
    val moveOrder: List<String>,
    val lastTopAction: String,
    val focusState: TvHomeFocusState,
    val isIdle: Boolean,
    val fontScale: Float,
    val backgroundEnabled: Boolean,
    val rowStartPad: Dp,
    val smartFeed: List<SmartFeedCard>,
    val smartFeedRotateSeconds: Int,
    val smartFeedInlineQr: Boolean,
    val jellyfinRecs: List<JellyfinRecItem>,
    val seerrTrending: List<SeerrDiscoverItem>,
    val videoSubscriptions: List<VideoHubItem>,
    val videoRecommended: List<VideoHubItem>,
    val tvInputs: List<TvInputItem>,
    val appsScroll: LazyListState,
    val tvInputsScroll: LazyListState,
    val continueScroll: LazyListState,
    val jellyfinRecsScroll: LazyListState,
    val seerrHomeScroll: LazyListState,
    val channelScroll: LazyListState,
    val videoSubsScroll: LazyListState = jellyfinRecsScroll,
    val videoRecsScroll: LazyListState = seerrHomeScroll,
    val musicContinueScroll: LazyListState = channelScroll,
    val homeListState: LazyListState,
    val headerBottomPx: Int,
    val channels: List<TvHomeChannelConfig>,
    val reorderingChannelId: String?,
    val heroBrowse: HeroWallpaperController?,
    val customAppsByChannel: Map<String, List<AppEntry>>,
    val homeFocus: (id: String, startBoundary: Boolean, endBoundary: Boolean, rowKey: String?, itemIndex: Int) -> Modifier,
    val onActiveRowChange: (String) -> Unit,
    val onOpenPanel: (HomePanel) -> Unit,
    val onSaveMove: () -> Unit,
    val onSmartFeedClick: (SmartFeedCard) -> Unit,
    val onSmartFeedLongPressQr: (SmartFeedCard) -> Unit,
    val onSmartFeedQuickAction: (SmartFeedCard, SmartFeedAction) -> Unit,
    val onContinueFocus: (SeerrWallpaperItem?) -> Unit,
    val onJellyfinRecClick: (JellyfinRecItem) -> Unit,
    val onSeerrItemClick: (SeerrDiscoverItem) -> Unit,
    val onVideoItemClick: (VideoHubItem) -> Unit,
    val onOpenVideoHub: () -> Unit,
    val onOpenHeroDetail: (SeerrWallpaperItem) -> Unit,
    val onStartReorder: (String) -> Unit,
    val onMoveChannelDelta: (String, Int) -> Unit,
    val onFinishReorder: () -> Unit,
    val onOpenChannelManager: (String?) -> Unit,
    val onHideChannel: (String) -> Unit,
    val onGutterFocusChanged: (String, Boolean) -> Unit = { _, _ -> },
    val pluginShelves: List<PluginShelf> = emptyList(),
    val onOpenPluginLink: (String) -> Unit = {},
    val pluginQuickBar: (@androidx.compose.runtime.Composable () -> Unit)? = null,
    val rowFocusRestorer: (String) -> FocusRequester = { FocusRequester.Default },
    val nowPlayingEnvelope: de.faserf.designsystem.media.NowPlayingEnvelope = de.faserf.designsystem.media.NowPlayingEnvelope.Empty,
    val unifiedMediaActions: app.flick.tv.media.UnifiedMediaActions? = null,
    val jellyfinColdLoading: Boolean = false,
    val seerrColdLoading: Boolean = false,
    val onFirstFilteredJellyfinId: (String?) -> Unit = {},
    val onMediaVerticalZoneChanged: (Boolean, Boolean) -> Unit = { _, _ -> }, val onMusicTrackKeysChanged: (List<String>) -> Unit = {},
)
/**
 * Renders every visible TV Home channel in the exact Projectivy-style personalized order,
 * including `hero_carousel`, built-in rows, individual `preview:<id>` channels, and
 * user-created `custom:<id>` app categories — each with inline left-gutter controls and
 * draw-phase behind-header fading (94% transparent when scrolled behind the header bar).
 */
internal fun LazyListScope.renderFlickHomeRows(
    channels: List<TvHomeChannelConfig>,
    ctx: FlickHomeRowContext,
) {
    val profile = HomePolicy.profile(ctx.state.settings)
    val showGutter = !ctx.child
    orderVisibleChannelsForHome(channels).forEach { ch ->
        val rowKey = ch.id
        val scale = ch.cardSize.widthScale
        val baseRowStyle = computeEffectiveRowAlpha(rowKey, false, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
        val appWidth = (baseRowStyle.appTileWidthDp * scale).dp
        val mediaWidth = (baseRowStyle.mediaCardWidthDp * scale).dp
        val rowVPad = baseRowStyle.verticalPaddingDp.dp
        val headerSizeSp = baseRowStyle.headerSizeSp
        val displayTitle = ch.customTitle.ifBlank { TvHomeChannelsCodec.builtinDefaultTitle(ch.id) }
        val isReorderingThis = ctx.reorderingChannelId == ch.id
        @androidx.compose.runtime.Composable
        fun rememberRowActive(): Boolean = androidx.compose.runtime.remember(ctx.focusState, rowKey) {
            androidx.compose.runtime.derivedStateOf { ctx.focusState.activeRowKey == rowKey || (rowKey == "jellyfin_recs" && ctx.focusState.activeRowKey == JELLYFIN_CHIPS_ROW_KEY) }
        }.value
        @androidx.compose.runtime.Composable
        fun WrapChannel(itemKey: String, body: @androidx.compose.runtime.Composable (Dp) -> Unit) {
            val isRowActive = rememberRowActive()
            val useHeaderFade = ctx.headerBottomPx > 0
            val modifier = if (useHeaderFade) {
                val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                val baseAlpha = animatedRowAlpha(rowStyle.alpha, "rowAlpha_$itemKey")
                Modifier.fadeBehindHeader(ctx.homeListState, itemKey, ctx.headerBottomPx, baseAlpha, isRowActive)
            } else {
                Modifier
            }
            TvChannelRowShell(
                channel = ch, isReordering = isReorderingThis, showGutter = showGutter, enabled = ctx.backgroundEnabled, isRowActive = isRowActive,
                onStartReorder = { ctx.onStartReorder(ch.id) }, onMoveDelta = { delta -> ctx.onMoveChannelDelta(ch.id, delta) }, onFinishReorder = ctx.onFinishReorder,
                onEditChannel = { ctx.onOpenChannelManager(ch.id) }, onHideChannel = { ctx.onHideChannel(ch.id) },
                onRowFocused = { if (!(rowKey == "jellyfin_recs" && ctx.focusState.activeRowKey == JELLYFIN_CHIPS_ROW_KEY)) ctx.onActiveRowChange(rowKey) },
                onGutterFocusChanged = { focused -> ctx.onGutterFocusChanged(ch.id, focused) }, modifier = modifier, content = body,
            )
        }
        when {
            ch.kind == TvChannelKind.PLUGIN_SHELF -> flickHomePluginShelfItem(ch, ctx, rowKey, rowVPad, headerSizeSp, mediaWidth, showGutter, ::WrapChannel, ::rememberRowActive)
            ch.kind == TvChannelKind.PREVIEW_CHANNEL -> {
                val preview = ctx.state.previewChannels.firstOrNull { it.id == ch.previewChannelId }
                if (!ctx.child && ctx.state.settings.showContinue && preview != null && preview.items.isNotEmpty()) {
                    val itemKey = "preview-channel-${preview.id}"
                    item(key = itemKey, contentType = "preview_channel_row") {
                        val scroll = rememberChannelScrollState()
                        val shown = remember(preview.items, ch.maxItems) { preview.items.take(ch.maxItems) }
                        WrapChannel(itemKey) { startPad ->
                            val isRowActive = rememberRowActive()
                            val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                            PreviewChannelRowBody(
                                channel = ch, preview = preview, items = shown, scrollState = scroll,
                                startPad = startPad, rowVPad = rowVPad, headerSizeSp = headerSizeSp,
                                headerWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium,
                                headerAlpha = rowStyle.headerAlpha, mediaWidth = mediaWidth,
                                focusedScale = rowStyle.cardFocusedScale, showGutter = showGutter, ctx = ctx,
                            )
                        }
                    }
                } else if (!ctx.child && ctx.state.settings.showContinue && preview == null && ctx.state.continueLoading) {
                    item(key = "preview-skel-${ch.id}", contentType = "skeleton_row") { SkeletonMediaRow(titleWidth = 160.dp, count = 5, cardWidth = mediaWidth, horizontalPadding = ctx.rowStartPad) }
                }
            }
            ch.kind == TvChannelKind.CUSTOM_APPS -> if (!ctx.child) {
                val itemKey = "custom-channel-${ch.id}"
                val customApps = ctx.customAppsByChannel[ch.id].orEmpty().take(ch.maxItems)
                item(key = itemKey, contentType = "custom_apps_row") {
                    val scroll = rememberChannelScrollState()
                    WrapChannel(itemKey) { startPad ->
                        val isRowActive = rememberRowActive()
                        val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                        val headerAlpha = rowStyle.headerAlpha
                        val headerWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                            if (ch.showTitle) {
                                ChannelRowHeader(displayTitle, headerSizeSp, headerWeight, headerAlpha, startPad, vectorIcon = Icons.Default.Apps)
                            }
                            CustomAppCategoryContent(
                                channel = ch,
                                apps = customApps,
                                scrollState = scroll,
                                startPad = startPad,
                                enabled = ctx.backgroundEnabled,
                                tileWidth = appWidth,
                                focusedScale = rowStyle.cardFocusedScale,
                                showFocusedLabel = isRowActive && !ctx.isIdle,
                                compact = ctx.state.settings.compactTiles,
                                itemModifier = { idx, app ->
                                    ctx.homeFocus("custom:${ch.id}:${app.packageName}", idx == 0 && !showGutter, idx == customApps.lastIndex, rowKey, idx)
                                },
                                onLaunchApp = { app -> ctx.actions.launchApp(app) },
                                onLongClickApp = { app -> ctx.onOpenPanel(HomePanel.AppOptions(app)) },
                            )
                        }
                    }
                }
            }
            rowKey == "hero_carousel" -> {
                val hero = ctx.heroBrowse
                if (!ctx.child && hero != null && hero.items.isNotEmpty()) {
                    val itemKey = "hero-carousel"
                    item(key = itemKey, contentType = "hero_carousel") {
                        androidx.compose.runtime.LaunchedEffect(hero.items) { de.faserf.common.notify.LauncherNotificationHub.updateHeroExcludedTitles(hero.items.map { it.title }.toSet()) }
                        WrapChannel(itemKey) { startPad ->
                            val hasActiveMedia = ctx.nowPlayingEnvelope.isActive && ctx.unifiedMediaActions != null
                            TvSplitHeroStage(
                                items = hero.items, activeIndex = hero.browse.index, direction = hero.browse.direction,
                                enabled = ctx.backgroundEnabled, cardHeight = (248 * scale.coerceIn(0.88f, 1.15f)).dp,
                                envelope = ctx.nowPlayingEnvelope, mediaActions = ctx.unifiedMediaActions,
                                onStep = { hero.step(it) }, onOpenDetail = ctx.onOpenHeroDetail,
                                onHeroFocusChanged = { focused -> hero.isHeroHighlighted = focused; if (focused) ctx.onActiveRowChange("hero_carousel") },
                                heroModifier = ctx.homeFocus("hero:carousel", !showGutter && !hasActiveMedia, false, "hero_carousel", if (hasActiveMedia) 1 else 0),
                                mediaCardPlayFocusModifier = ctx.homeFocus("media:hero:card", false, false, "hero_carousel", 0),
                                onMediaCardFocusChanged = { focused -> if (focused) ctx.onActiveRowChange("hero_carousel") },
                                onMediaVerticalZoneChanged = ctx.onMediaVerticalZoneChanged,
                                modifier = Modifier.padding(start = startPad, end = TvLayout.SafeHorizontal, top = 4.dp, bottom = 6.dp),
                            )
                        }
                    }
                } else if (!ctx.child && hero != null && hero.isColdLoading) {
                    item(key = "hero-carousel-skeleton", contentType = "skeleton_row") { de.faserf.designsystem.glass.SkeletonHeroStage(height = (248 * scale.coerceIn(0.88f, 1.15f)).dp, modifier = Modifier.padding(horizontal = ctx.rowStartPad, vertical = 6.dp)) }
                }
            }
            rowKey == "smart_feed" -> if (!ctx.child && ctx.smartFeed.isNotEmpty()) {
                val itemKey = "smart-feed"
                item(key = itemKey, contentType = "smart_feed_row") {
                    WrapChannel(itemKey) { startPad ->
                        val isRowActive = rememberRowActive()
                        val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                        val headerAlpha = rowStyle.headerAlpha
                        val headerWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium
                        val smartFeedProminent by androidx.compose.runtime.remember(ctx.focusState, rowKey) {
                            androidx.compose.runtime.derivedStateOf { ctx.focusState.activeRowKey == rowKey || ctx.focusState.activeRowKey != "your_apps" }
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                            if (ch.showTitle) {
                                ChannelRowHeader(ch.customTitle.ifBlank { stringResource(R.string.tv_row_smart_feed) }, headerSizeSp, headerWeight, headerAlpha, startPad, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_HERMES)
                            }
                            SmartFeedHeroRow(
                                cards = ctx.smartFeed,
                                rotateSeconds = ctx.smartFeedRotateSeconds,
                                inlineQrEnabled = ctx.smartFeedInlineQr,
                                enabled = ctx.backgroundEnabled,
                                rowFocused = isRowActive && !ctx.isIdle,
                                startPad = startPad,
                                bodyModifier = { index, card ->
                                    ctx.homeFocus(
                                        "feed:${card.id}",
                                        resolveSmartFeedStartBoundary(index, hasInlineGutter = showGutter),
                                        resolveSmartFeedEndBoundary(index, ctx.smartFeed.lastIndex, card.quickActions.isNotEmpty()),
                                        "smart_feed",
                                        index,
                                    )
                                },
                                miniModifier = { index, card ->
                                    ctx.homeFocus(
                                        "feed:${card.id}",
                                        resolveSmartFeedStartBoundary(index, hasInlineGutter = showGutter),
                                        index == ctx.smartFeed.lastIndex,
                                        "smart_feed",
                                        index,
                                    )
                                },
                                onPrimaryClick = ctx.onSmartFeedClick,
                                onLongPressQr = ctx.onSmartFeedLongPressQr,
                                onQuickAction = ctx.onSmartFeedQuickAction,
                                isIdle = ctx.isIdle,
                                isRowProminent = smartFeedProminent,
                                rowFocusRestorer = { ctx.rowFocusRestorer("smart_feed") },
                            )
                        }
                    }
                }
            }
            rowKey == "your_apps" -> item(key = "apps-dock", contentType = "apps_dock") {
                WrapChannel("apps-dock") { startPad ->
                    val isRowActive = rememberRowActive()
                    val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                    YourAppsChannelBody(ch, ctx, startPad, appWidth, rowStyle, isRowActive, showGutter)
                }
            }
            rowKey == "tv_inputs" -> if (!ctx.child && ctx.tvInputs.isNotEmpty()) {
                val itemKey = "tv-inputs"
                item(key = itemKey, contentType = "tv_inputs_row") {
                    WrapChannel(itemKey) { startPad ->
                        val isRowActive = rememberRowActive()
                        val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                        val headerAlpha = rowStyle.headerAlpha
                        val headerWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                            if (ch.showTitle) {
                                ChannelRowHeader(ch.customTitle.ifBlank { stringResource(R.string.tv_row_inputs) }, headerSizeSp, headerWeight, headerAlpha, startPad, vectorIcon = Icons.AutoMirrored.Filled.Input)
                            }
                            TvInputsRow(
                                inputs = ctx.tvInputs.take(ch.maxItems),
                                scrollState = ctx.tvInputsScroll,
                                startPad = startPad,
                                enabled = ctx.backgroundEnabled,
                                tileWidth = appWidth,
                                focusedScale = rowStyle.cardFocusedScale,
                                itemModifier = { idx, input -> ctx.homeFocus("tv_input:${input.id}", idx == 0 && !showGutter, idx == ctx.tvInputs.lastIndex, "tv_inputs", idx) },
                            )
                        }
                    }
                }
            }
            rowKey == "continue_watching" -> if (!ctx.child && ctx.state.settings.showContinue) {
                val heroVisible = ctx.heroBrowse != null && ctx.heroBrowse.items.isNotEmpty() && ctx.channels.any { it.id == "hero_carousel" && it.visible }
                val showContinueLeadMedia = !heroVisible && ctx.nowPlayingEnvelope.isActive && ctx.unifiedMediaActions != null
                if (ctx.state.continueItems.isNotEmpty() || showContinueLeadMedia) {
                    val itemKey = "continue-watching"
                    item(key = itemKey, contentType = "continue_row") {
                        val shown = remember(ctx.state.continueItems, ch.maxItems) { ctx.state.continueItems.take(ch.maxItems) }
                        WrapChannel(itemKey) { startPad ->
                            val isRowActive = rememberRowActive()
                            val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                            val headerAlpha = rowStyle.headerAlpha
                            val headerWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium
                            val mediaActions = ctx.unifiedMediaActions
                            val leadSlot: (@androidx.compose.runtime.Composable () -> Unit)? = if (showContinueLeadMedia && mediaActions != null) ({
                                TvInlineContinueMediaCard(
                                    envelope = ctx.nowPlayingEnvelope, mediaActions = mediaActions,
                                    cardWidth = mediaWidth, cardHeight = (mediaWidth.value * 0.56f).coerceIn(112f, 152f).dp,
                                    modifier = ctx.homeFocus("media:continue:lead", !showGutter, false, "continue_watching", 0),
                                )
                            }) else null
                            MediaContinueChannelBody(
                                title = ch.customTitle.ifBlank { "Continue watching" }, showTitle = ch.showTitle,
                                items = shown, keyPrefix = "show:", rowKey = "continue_watching",
                                scrollState = ctx.continueScroll, startPad = startPad, rowVPad = rowVPad,
                                headerSizeSp = headerSizeSp, headerWeight = headerWeight, headerAlpha = headerAlpha,
                                mediaWidth = mediaWidth, focusedScale = rowStyle.cardFocusedScale, showGutter = showGutter,
                                ctx = ctx, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_MEDIA,
                                aspectRatio = ch.aspectRatio, showSourceBadge = ch.showSourceBadge,
                                showItemTitle = ch.showItemTitle, showProgress = ch.showProgress,
                                leadMediaCard = leadSlot,
                            )
                        }
                    }
                } else if (shouldShowColdStartSkeleton(ctx.state.loading || ctx.state.continueLoading, hasItems = false)) {
                    item(key = "continue-watching-skeleton", contentType = "skeleton_row") {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                            if (ch.showTitle) ChannelRowHeader(ch.customTitle.ifBlank { "Continue watching" }, headerSizeSp, FontWeight.Medium, 0.72f, ctx.rowStartPad, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_MEDIA)
                            SkeletonMediaRow(count = 5, cardWidth = mediaWidth, horizontalPadding = ctx.rowStartPad)
                        }
                    }
                }
            }
            rowKey == "jellyfin_recs" -> if (!ctx.child && ctx.jellyfinRecs.isNotEmpty()) {
                val itemKey = "jellyfin-recs"
                item(key = itemKey, contentType = "jellyfin_row") {
                    var selectedPreset by remember { mutableStateOf("all") }
                    val filteredRecs = remember(ctx.jellyfinRecs, selectedPreset, ch.maxItems) { EveningQuickPresets.filterItems(ctx.jellyfinRecs, selectedPreset).take(ch.maxItems) }
                    androidx.compose.runtime.LaunchedEffect(filteredRecs.firstOrNull()?.id) { ctx.onFirstFilteredJellyfinId(filteredRecs.firstOrNull()?.id) }
                    WrapChannel(itemKey) { startPad ->
                        val isRowActive = rememberRowActive() || ctx.focusState.activeRowKey == JELLYFIN_CHIPS_ROW_KEY
                        val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                            if (ch.showTitle) ChannelRowHeader(ch.customTitle.ifBlank { stringResource(R.string.tv_row_for_you_jellyfin) }, headerSizeSp, if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium, rowStyle.headerAlpha, startPad, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_MEDIA)
                            EveningQuickPickerRow(
                                selectedPresetId = selectedPreset, startPad = startPad, enabled = ctx.backgroundEnabled, items = ctx.jellyfinRecs,
                                chipModifier = { idx, key, isLast -> ctx.homeFocus(key, idx == 0 && !showGutter, isLast, JELLYFIN_CHIPS_ROW_KEY, idx) },
                                onSelectPreset = { selectedPreset = if (it == EveningQuickPresets.SURPRISE_ID) it else if (selectedPreset == it) "all" else it },
                                onOpenDigestItem = ctx.onJellyfinRecClick,
                            )
                            if (filteredRecs.isNotEmpty()) {
                                JellyfinRecsRow(
                                    items = filteredRecs, scrollState = ctx.jellyfinRecsScroll, startPad = startPad,
                                    enabled = ctx.backgroundEnabled, cardWidth = mediaWidth, focusedScale = rowStyle.cardFocusedScale,
                                    itemModifier = { idx, rec -> ctx.homeFocus("jfrec:${rec.id}", idx == 0 && !showGutter, idx == filteredRecs.lastIndex, "jellyfin_recs", idx) },
                                    rowFocusRestorer = { ctx.rowFocusRestorer("jellyfin_recs") },
                                    onFocused = ctx.onContinueFocus, onClick = ctx.onJellyfinRecClick,
                                )
                            } else Text(stringResource(R.string.evening_empty_filter), fontSize = 12.sp, color = Color.White.copy(alpha = 0.7f), modifier = Modifier.padding(horizontal = startPad))
                        }
                    }
                }
            } else if (!ctx.child && ctx.jellyfinColdLoading) {
                item(key = "jellyfin-recs-skeleton", contentType = "skeleton_row") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                        if (ch.showTitle) ChannelRowHeader(ch.customTitle.ifBlank { stringResource(R.string.tv_row_for_you_jellyfin) }, headerSizeSp, FontWeight.Medium, 0.72f, ctx.rowStartPad, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_MEDIA)
                        SkeletonMediaRow(count = 5, cardWidth = mediaWidth, horizontalPadding = ctx.rowStartPad) } }
            }
            rowKey == "seerr_trending" -> if (!ctx.child && ctx.seerrTrending.isNotEmpty()) {
                val itemKey = "seerr-trending"
                item(key = itemKey, contentType = "seerr_row") {
                    val seerrCtx = LocalContext.current
                    val seerrScope = rememberCoroutineScope()
                    val seerrStore = remember(seerrCtx) { de.faserf.common.EcosystemConfigStore.get(seerrCtx) }
                    var dismissedIds by remember { mutableStateOf(emptySet<String>()) }
                    val visibleSeerr = remember(ctx.seerrTrending, dismissedIds, ch.maxItems) { ctx.seerrTrending.filterNot { "${it.mediaType}:${it.id}" in dismissedIds }.take(ch.maxItems) }
                    WrapChannel(itemKey) { startPad ->
                        val isRowActive = rememberRowActive()
                        val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                            if (ch.showTitle) ChannelRowHeader(ch.customTitle.ifBlank { stringResource(R.string.tv_row_trending_seerr) }, headerSizeSp, if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium, rowStyle.headerAlpha, startPad, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_MEDIA)
                            SeerrHomeRow(
                                items = visibleSeerr, scrollState = ctx.seerrHomeScroll, startPad = startPad,
                                enabled = ctx.backgroundEnabled, cardWidth = mediaWidth, focusedScale = rowStyle.cardFocusedScale,
                                itemModifier = { idx, s -> ctx.homeFocus("seerr:${s.mediaType}:${s.id}", idx == 0 && !showGutter, idx == visibleSeerr.lastIndex, "seerr_trending", idx) },
                                rowFocusRestorer = { ctx.rowFocusRestorer("seerr_trending") },
                                onFocused = ctx.onContinueFocus, onClick = ctx.onSeerrItemClick,
                                onDismiss = { item -> dismissedIds = dismissedIds + "${item.mediaType}:${item.id}"; seerrScope.launch { EveningQuickPresets.dismissItem(seerrStore, "seerr:${item.mediaType}:${item.id}") } },
                            )
                        }
                    }
                }
            } else if (!ctx.child && ctx.seerrColdLoading) {
                item(key = "seerr-trending-skeleton", contentType = "skeleton_row") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                        if (ch.showTitle) ChannelRowHeader(ch.customTitle.ifBlank { stringResource(R.string.tv_row_trending_seerr) }, headerSizeSp, FontWeight.Medium, 0.72f, ctx.rowStartPad, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_MEDIA)
                        SkeletonMediaRow(count = 5, cardWidth = mediaWidth, horizontalPadding = ctx.rowStartPad) } }
            }
            rowKey == "video_subscriptions" -> if (!ctx.child && ctx.videoSubscriptions.isNotEmpty()) {
                val itemKey = "video-subscriptions"
                val shownSubs = ctx.videoSubscriptions.take(ch.maxItems)
                item(key = itemKey, contentType = "video_row") {
                    WrapChannel(itemKey) { startPad ->
                        VideoHomeFeedRow(
                            title = ch.customTitle.ifBlank { "Subscriptions · Video" }, items = shownSubs,
                            onItemClick = ctx.onVideoItemClick, onSeeAllClick = ctx.onOpenVideoHub,
                            badgeText = "SUBS", cardWidth = mediaWidth, horizontalPadding = startPad,
                            scrollState = ctx.videoSubsScroll, rowFocusRestorer = { ctx.rowFocusRestorer("video_subscriptions") },
                            itemModifier = { idx, vid -> ctx.homeFocus("video:sub:${vid.id}", idx == 0 && !showGutter, idx == shownSubs.lastIndex, "video_subscriptions", idx) },
                            modifier = Modifier.padding(vertical = rowVPad),
                        )
                    }
                }
            }
            rowKey == "video_recommended" -> if (!ctx.child && ctx.videoRecommended.isNotEmpty()) {
                val itemKey = "video-recommended"
                val shownRecs = ctx.videoRecommended.take(ch.maxItems)
                item(key = itemKey, contentType = "video_row") {
                    WrapChannel(itemKey) { startPad ->
                        VideoHomeFeedRow(
                            title = ch.customTitle.ifBlank { "Recommended · Video" }, items = shownRecs,
                            onItemClick = ctx.onVideoItemClick, onSeeAllClick = ctx.onOpenVideoHub,
                            badgeText = "FOR YOU", cardWidth = mediaWidth, horizontalPadding = startPad,
                            scrollState = ctx.videoRecsScroll, rowFocusRestorer = { ctx.rowFocusRestorer("video_recommended") },
                            itemModifier = { idx, vid -> ctx.homeFocus("video:rec:${vid.id}", idx == 0 && !showGutter, idx == shownRecs.lastIndex, "video_recommended", idx) },
                            modifier = Modifier.padding(vertical = rowVPad),
                        )
                    }
                }
            }
            rowKey == "music_continue" -> if (!ctx.child) {
                val itemKey = "music-continue-row"
                item(key = itemKey, contentType = "music_row") {
                    val localCtx = LocalContext.current
                    val app = localCtx.applicationContext as? app.flick.tv.FlickApplication
                    val playbackReady = app?.ecosystem?.isPlaybackInitialized?.collectAsState()?.value == true
                    val ecoStore = remember(localCtx) { de.faserf.common.EcosystemConfigStore.get(localCtx) }
                    val ecoCfg by ecoStore.state.collectAsState()
                    if (ecoCfg.modularNav.homeMusicRowEnabled && playbackReady) {
                        val player = app.ecosystem.playbackController; val ui by player.uiState.collectAsState()
                        val shelfTracks = remember(ui.libraryTracks, ui.queue, ch.maxItems) { (ui.queue + ui.libraryTracks).distinctBy { "${it.source}:${it.id}" }.take(ch.maxItems) }
                        val keys = remember(shelfTracks) { shelfTracks.map { "music:${it.source}:${it.id}" } }
                        androidx.compose.runtime.LaunchedEffect(keys) { ctx.onMusicTrackKeysChanged(keys) }
                        if (shelfTracks.isNotEmpty()) {
                            WrapChannel(itemKey) { startPad ->
                                val isRowActive = rememberRowActive()
                                val rowStyle = computeEffectiveRowAlpha(rowKey, isRowActive, ctx.isIdle, ctx.state.settings.compactTiles, ctx.fontScale)
                                val headerAlpha = rowStyle.headerAlpha
                                val headerWeight = if (isRowActive && !ctx.isIdle) FontWeight.SemiBold else FontWeight.Medium
                                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(vertical = rowVPad)) {
                                    if (ch.showTitle) {
                                        ChannelRowHeader(ch.customTitle.ifBlank { stringResource(R.string.tv_row_music) }, headerSizeSp, headerWeight, headerAlpha, startPad, virtualAppId = de.faserf.virtualapps.VirtualAppRegistry.CORE_MUSIC)
                                    }
                                    MusicContinueHomeRow(
                                        tracks = shelfTracks, startPad = startPad, cardWidth = mediaWidth * 0.85f,
                                        scrollState = ctx.musicContinueScroll, rowFocusRestorer = { ctx.rowFocusRestorer("music_continue") },
                                        itemModifier = { idx, track -> ctx.homeFocus("music:${track.source}:${track.id}", idx == 0 && !showGutter, idx == shelfTracks.lastIndex, "music_continue", idx) },
                                        onPlayTrack = { track -> player.playTrack(track, shelfTracks) },
                                    )
                                }
                            }
                        }
                    } else { androidx.compose.runtime.LaunchedEffect(Unit) { ctx.onMusicTrackKeysChanged(emptyList()) } }
                }
            }
        }
    }; if (profile.child) return; flickHomePluginAndFooterItems(ctx)
}
