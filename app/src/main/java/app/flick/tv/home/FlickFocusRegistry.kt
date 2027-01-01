// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.home

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.ui.focus.FocusRequester
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.ContinueItem
import app.flick.tv.apps.PreviewChannel
import de.faserf.common.JellyfinRecItem
import de.faserf.common.SmartFeedCard
import de.faserf.mediahub.SeerrDiscoverItem
import de.faserf.videohub.VideoHubItem

/**
 * Computes the complete set of active Home focus requester keys so recomposition
 * never purges `"jfrec:*"`, `"seerr:*"`, `"video:*"`, or `"tv_input:*"` requesters.
 */
internal fun computeValidHomeFocusKeys(
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
    previewChannels: List<PreviewChannel>,
    jellyfinRecs: List<JellyfinRecItem>,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    tvInputIds: List<String> = emptyList(),
    hasHeroCarousel: Boolean = false,
    customCategoryApps: Map<String, List<AppEntry>> = emptyMap(),
    pluginShelves: List<de.faserf.plugin.PluginShelf> = emptyList(),
    musicTrackKeys: List<String> = emptyList(),
): Set<String> = buildSet {
    if (hasHeroCarousel) {
        add("hero:carousel")
        add("media:hero:card")
    }
    add("media:continue:lead")
    displayedApps.forEach { add("app:${it.packageName}") }
    continueItems.forEach { add("show:${it.id}") }
    smartFeed.forEach { add("feed:${it.id}") }
    if (smartFeed.isNotEmpty()) add("feed:hero")
    previewChannels.forEach { ch ->
        ch.items.forEach { add("channel:${ch.id}:${it.id}") }
    }
    customCategoryApps.forEach { (chId, apps) ->
        apps.forEach { add("custom:$chId:${it.packageName}") }
    }
    pluginShelves.forEach { shelf ->
        shelf.items.forEach { add("plugin:${shelf.id}:${it.id}") }
    }
    jellyfinRecs.forEach { add("jfrec:${it.id}") }
    seerrTrending.forEach { add("seerr:${it.mediaType}:${it.id}") }
    videoSubscriptions.forEach { add("video:sub:${it.id}") }
    videoRecommended.forEach { add("video:rec:${it.id}") }
    tvInputIds.forEach { add("tv_input:$it") }
    musicTrackKeys.forEach { add(it) }
    add("video:sub:row")
    add("video:rec:row")
    add("home-assistant")
    add("settings")
    add("wallpaper")
    add("all-apps")
    add("customize-channels")
}

internal fun retainValidHomeRequesters(
    requesters: MutableMap<String, FocusRequester>,
    validKeys: Set<String>,
) {
    requesters.keys.retainAll { key -> key in validKeys || key.startsWith("music:") || key.startsWith("gutter:") || key.startsWith("jfchip:") }
}

/**
 * Ensures `"smart_feed"` is always ordered after `"your_apps"` whenever both are present.
 * Leaves `"smart_feed"` untouched if it is already after `"your_apps"` or if `"your_apps"` is absent.
 */
internal fun <T> ensureSmartFeedAfterYourApps(items: List<T>, idOf: (T) -> String): List<T> {
    val appsIdx = items.indexOfFirst { idOf(it) == "your_apps" }
    val feedIdx = items.indexOfFirst { idOf(it) == "smart_feed" }
    if (appsIdx < 0 || feedIdx < 0 || feedIdx > appsIdx) return items
    val mutable = items.toMutableList()
    val feed = mutable.removeAt(feedIdx)
    val newAppsIdx = mutable.indexOfFirst { idOf(it) == "your_apps" }
    mutable.add(newAppsIdx + 1, feed)
    return mutable
}

internal fun resolveEffectiveOrderedRows(
    rowOrder: List<String>,
    hiddenRows: Set<String>,
    hasTvInputs: Boolean,
): List<String> {
    val base = ensureSmartFeedAfterYourApps(
        rowOrder.filter { it !in hiddenRows }.distinct().ifEmpty { listOf("your_apps") },
    ) { it }
    if (!hasTvInputs || "tv_inputs" in hiddenRows) return base
    // Always place tv_inputs at the very bottom of the For you feed.
    return base.filterNot { it == "tv_inputs" } + "tv_inputs"
}

/**
 * Computes the exact list of rendered row keys in [FlickHomeRows] order.
 * Always places `"tv_inputs"` at the very bottom when connected inputs exist
 * and `"tv_inputs"` is not hidden.
 */
internal fun computeVisibleHomeRowKeys(
    orderedRows: List<String>,
    hiddenRows: Set<String>,
    child: Boolean,
    showContinue: Boolean,
    hasSmartFeed: Boolean,
    hasContinue: Boolean,
    hasJellyfinRecs: Boolean,
    hasSeerrTrending: Boolean,
    hasVideoSubs: Boolean,
    hasVideoRecs: Boolean,
    hasChannels: Boolean,
    hasTvInputs: Boolean,
    hasHeroCarousel: Boolean = false,
    previewChannelIds: Set<String> = emptySet(),
    customCategoryIds: Set<String> = emptySet(),
    pluginShelfChannelIds: Set<String> = emptySet(),
    includeCustomizeFooter: Boolean = false,
    hasMusicContinue: Boolean = false,
): List<String> {
    val withInputs = resolveEffectiveOrderedRows(orderedRows, hiddenRows, hasTvInputs)
    val rows = withInputs.filter { key ->
        when {
            key == "hero_carousel" -> !child && hasHeroCarousel
            key == "smart_feed" -> !child && hasSmartFeed
            key == "your_apps" -> true
            key == "tv_inputs" -> !child && hasTvInputs
            key == "continue_watching" -> !child && showContinue && hasContinue
            key == "jellyfin_recs" -> !child && hasJellyfinRecs
            key == "seerr_trending" -> !child && hasSeerrTrending
            key == "video_subscriptions" -> !child && hasVideoSubs
            key == "video_recommended" -> !child && hasVideoRecs
            key == "music_continue" -> !child && hasMusicContinue
            key == "channels" -> !child && showContinue && hasChannels
            key in previewChannelIds -> !child && showContinue
            key in customCategoryIds -> !child
            key in pluginShelfChannelIds -> !child
            else -> false
        }
    }
    return if (includeCustomizeFooter && !child) rows + "customize_channels" else rows
}

internal data class HomeRowJumpTarget(
    val requesterKey: String?,
    val scrollState: LazyListState,
)

internal data class UpwardRowFocusTarget(
    val rowKey: String,
    val focusKey: String,
)

internal fun resolveRowStartKey(
    rowKey: String,
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
    previewChannels: List<PreviewChannel>,
    jellyfinRecs: List<JellyfinRecItem>,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    tvInputIds: List<String> = emptyList(),
    hasHeroCarousel: Boolean = false,
    customCategoryApps: Map<String, List<AppEntry>> = emptyMap(),
    pluginShelves: List<de.faserf.plugin.PluginShelf> = emptyList(),
    musicTrackKeys: List<String> = emptyList(),
    hasContinueLeadMedia: Boolean = false,
): String? = when {
    rowKey == "hero_carousel" -> "hero:carousel".takeIf { hasHeroCarousel }
    rowKey == "smart_feed" -> smartFeed.firstOrNull()?.let { "feed:${it.id}" } ?: "feed:hero"
    rowKey == "your_apps" -> displayedApps.firstOrNull()?.let { "app:${it.packageName}" } ?: "all-apps"
    rowKey == "tv_inputs" -> tvInputIds.firstOrNull()?.let { "tv_input:$it" }
    rowKey == "continue_watching" -> continueItems.firstOrNull()?.let { "show:${it.id}" } ?: "media:continue:lead".takeIf { hasContinueLeadMedia }
    rowKey == "jellyfin_recs" -> jellyfinRecs.firstOrNull()?.let { "jfrec:${it.id}" }
    rowKey == "seerr_trending" -> seerrTrending.firstOrNull()?.let { "seerr:${it.mediaType}:${it.id}" }
    rowKey == "video_subscriptions" -> videoSubscriptions.firstOrNull()?.let { "video:sub:${it.id}" }
    rowKey == "video_recommended" -> videoRecommended.firstOrNull()?.let { "video:rec:${it.id}" }
    rowKey == "music_continue" -> musicTrackKeys.firstOrNull()
    rowKey == "channels" -> previewChannels.firstOrNull()?.let { ch -> ch.items.firstOrNull()?.let { "channel:${ch.id}:${it.id}" } }
    rowKey.startsWith("preview:") -> {
        val chId = rowKey.removePrefix("preview:").toLongOrNull()
        previewChannels.firstOrNull { it.id == chId }?.let { ch -> ch.items.firstOrNull()?.let { "channel:${ch.id}:${it.id}" } }
    }
    rowKey.startsWith("custom:") -> customCategoryApps[rowKey]?.firstOrNull()?.let { "custom:$rowKey:${it.packageName}" }
    rowKey.startsWith("plugin:") -> {
        val rawId = rowKey.removePrefix("plugin:")
        pluginShelves.firstOrNull { it.id == rawId }?.items?.firstOrNull()?.let { "plugin:$rawId:${it.id}" }
    }
    rowKey == "customize_channels" -> "customize-channels"
    else -> displayedApps.firstOrNull()?.let { "app:${it.packageName}" } ?: "all-apps"
}

/**
 * Resolves the target row and item key when pressing D-Pad Up from [activeRowKey].
 * Returns `null` only when already at the topmost visible row (idx <= 0), signalling header focus.
 */
internal const val JELLYFIN_CHIPS_ROW_KEY = "jellyfin_chips"
internal const val JELLYFIN_FIRST_CHIP_KEY = "jfchip:all"

internal fun resolveUpwardRowFocusTarget(
    activeRowKey: String,
    visibleRowKeys: List<String>,
    lastFocusedKeyByRow: Map<String, String>,
    rowStartKey: (String) -> String?,
): UpwardRowFocusTarget? {
    if (activeRowKey == "jellyfin_recs" && "jellyfin_recs" in visibleRowKeys) {
        return UpwardRowFocusTarget(
            rowKey = JELLYFIN_CHIPS_ROW_KEY,
            focusKey = lastFocusedKeyByRow[JELLYFIN_CHIPS_ROW_KEY] ?: JELLYFIN_FIRST_CHIP_KEY,
        )
    }
    val effectiveKey = if (activeRowKey == JELLYFIN_CHIPS_ROW_KEY) "jellyfin_recs" else activeRowKey
    val idx = visibleRowKeys.indexOf(effectiveKey)
    if (idx <= 0) return null
    for (i in (idx - 1) downTo 0) {
        val targetRow = visibleRowKeys[i]
        val focusKey = lastFocusedKeyByRow[targetRow] ?: rowStartKey(targetRow)
        if (focusKey != null) return UpwardRowFocusTarget(rowKey = targetRow, focusKey = focusKey)
    }
    return null
}

internal fun resolveDownwardRowFocusTarget(
    activeRowKey: String,
    visibleRowKeys: List<String>,
    lastFocusedKeyByRow: Map<String, String>,
    rowStartKey: (String) -> String?,
): UpwardRowFocusTarget? {
    if (activeRowKey == JELLYFIN_CHIPS_ROW_KEY && "jellyfin_recs" in visibleRowKeys) {
        val cardKey = lastFocusedKeyByRow["jellyfin_recs"] ?: rowStartKey("jellyfin_recs")
        if (cardKey != null) return UpwardRowFocusTarget(rowKey = "jellyfin_recs", focusKey = cardKey)
        val idx = visibleRowKeys.indexOf("jellyfin_recs")
        if (idx < 0 || idx >= visibleRowKeys.lastIndex) return null
        for (i in (idx + 1)..visibleRowKeys.lastIndex) {
            val targetRow = visibleRowKeys[i]
            val focusKey = lastFocusedKeyByRow[targetRow] ?: rowStartKey(targetRow)
            if (focusKey != null) return UpwardRowFocusTarget(targetRow, focusKey)
        }
        return null
    }
    val idx = visibleRowKeys.indexOf(activeRowKey)
    if (idx < 0 || idx >= visibleRowKeys.lastIndex) return null
    for (i in (idx + 1)..visibleRowKeys.lastIndex) {
        val targetRow = visibleRowKeys[i]
        if (targetRow == "jellyfin_recs") {
            return UpwardRowFocusTarget(
                rowKey = JELLYFIN_CHIPS_ROW_KEY,
                focusKey = lastFocusedKeyByRow[JELLYFIN_CHIPS_ROW_KEY] ?: JELLYFIN_FIRST_CHIP_KEY,
            )
        }
        val focusKey = lastFocusedKeyByRow[targetRow] ?: rowStartKey(targetRow)
        if (focusKey != null) return UpwardRowFocusTarget(rowKey = targetRow, focusKey = focusKey)
    }
    return null
}

/**
 * Resolves the target row and item key when pressing D-Pad Down from the top header bar.
 * Always targets row 0 (`visibleRowKeys.firstOrNull()`) to prevent jumping back to a lower row.
 */
internal fun resolveTopRowFocusTarget(
    visibleRowKeys: List<String>,
    lastFocusedKeyByRow: Map<String, String>,
    rowStartKey: (String) -> String?,
): UpwardRowFocusTarget? {
    val topRow = visibleRowKeys.firstOrNull() ?: return null
    val focusKey = lastFocusedKeyByRow[topRow] ?: rowStartKey(topRow) ?: return null
    return UpwardRowFocusTarget(rowKey = topRow, focusKey = focusKey)
}

internal fun orderVisibleChannelsForHome(
    channels: List<de.faserf.common.TvHomeChannelConfig>,
): List<de.faserf.common.TvHomeChannelConfig> {
    val visible = ensureSmartFeedAfterYourApps(
        channels.filter { it.visible && !de.faserf.common.TvHomeChannelsCodec.isShadowedByVisibleBuiltin(it, channels) },
    ) { it.id }
    val tvInputs = visible.filter { it.id == "tv_inputs" }
    return if (tvInputs.isEmpty()) visible else visible.filterNot { it.id == "tv_inputs" } + tvInputs
}

/**
 * Computes an exact map of rowKey -> LazyColumn item index accounting for banner/moving headers,
 * `music_continue`, and any cold-start skeleton rows emitted before or between focusable rows.
 */
internal fun computeRenderedLazyIndexMap(
    channels: List<de.faserf.common.TvHomeChannelConfig>,
    visibleRowKeys: List<String>,
    headerItemsCount: Int,
    child: Boolean,
    showContinue: Boolean,
    continueSkeleton: Boolean = false,
    heroSkeleton: Boolean = false,
    jellyfinSkeleton: Boolean = false,
    seerrSkeleton: Boolean = false,
    previewSkeletonIds: Set<String> = emptySet(),
): Map<String, Int> {
    val visibleSet = visibleRowKeys.toSet()
    val result = HashMap<String, Int>()
    var idx = headerItemsCount.coerceAtLeast(0)
    orderVisibleChannelsForHome(channels).forEach { ch ->
        val id = ch.id
        when {
            id in visibleSet -> {
                result[id] = idx
                idx++
            }
            !child && id == "hero_carousel" && heroSkeleton -> idx++
            !child && showContinue && id == "continue_watching" && continueSkeleton -> idx++
            !child && id == "jellyfin_recs" && jellyfinSkeleton -> idx++
            !child && id == "seerr_trending" && seerrSkeleton -> idx++
            !child && showContinue && ch.kind == de.faserf.common.TvChannelKind.PREVIEW_CHANNEL && id in previewSkeletonIds -> idx++
        }
    }
    if (!child && "customize_channels" in visibleSet) {
        result["customize_channels"] = idx
    }
    return result
}

internal fun rowLazyColumnIndex(
    targetRowKey: String,
    visibleRowKeys: List<String>,
    headerItemsCount: Int,
    lazyIndexByRowKey: Map<String, Int> = emptyMap(),
): Int {
    val effectiveKey = if (targetRowKey == JELLYFIN_CHIPS_ROW_KEY) "jellyfin_recs" else targetRowKey
    lazyIndexByRowKey[effectiveKey]?.let { return it }
    val idx = visibleRowKeys.indexOf(effectiveKey).coerceAtLeast(0)
    return headerItemsCount.coerceAtLeast(0) + idx
}

internal suspend fun scrollAndFocusRowTarget(
    target: UpwardRowFocusTarget,
    visibleRowKeys: List<String>,
    headerItemsCount: Int,
    homeListState: LazyListState,
    requesters: Map<String, FocusRequester>,
    rowStartKey: (String) -> String?,
    lazyIndexByRowKey: Map<String, Int> = emptyMap(),
) {
    val lazyIdx = rowLazyColumnIndex(target.rowKey, visibleRowKeys, headerItemsCount, lazyIndexByRowKey)
    runCatching { homeListState.animateScrollToItem(lazyIdx) }
    val fallbackKey = rowStartKey(target.rowKey)
    repeat(2) {
        androidx.compose.runtime.withFrameNanos { }
        val ok = requesters[target.focusKey]?.let { r -> runCatching { val res: Any? = r.requestFocus(); (res as? Boolean) ?: true }.getOrDefault(false) } == true
        if (ok) return
        if (fallbackKey != null && fallbackKey != target.focusKey) {
            val fbOk = requesters[fallbackKey]?.let { r -> runCatching { val res: Any? = r.requestFocus(); (res as? Boolean) ?: true }.getOrDefault(false) } == true
            if (fbOk) return
        }
    }
}

/**
 * Resolves the target row-start focus key and scroll state for TV Double-Back jump.
 * Supports `"tv_inputs"`, `"jellyfin_recs"`, `"seerr_trending"`, `"video_subscriptions"`, and `"video_recommended"`.
 */
internal fun resolveHomeRowStartTarget(
    activeRowKey: String,
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
    previewChannels: List<PreviewChannel>,
    jellyfinRecs: List<JellyfinRecItem>,
    seerrTrending: List<SeerrDiscoverItem>,
    videoSubscriptions: List<VideoHubItem>,
    videoRecommended: List<VideoHubItem>,
    feedScroll: LazyListState,
    appsScroll: LazyListState,
    continueScroll: LazyListState,
    jellyfinRecsScroll: LazyListState,
    seerrHomeScroll: LazyListState,
    videoSubsScroll: LazyListState,
    videoRecsScroll: LazyListState,
    channelScroll: LazyListState,
    tvInputIds: List<String> = emptyList(),
    tvInputsScroll: LazyListState = appsScroll,
    musicTrackKeys: List<String> = emptyList(),
    musicContinueScroll: LazyListState = appsScroll,
): HomeRowJumpTarget {
    val key = resolveRowStartKey(
        activeRowKey, displayedApps, continueItems, smartFeed, previewChannels,
        jellyfinRecs, seerrTrending, videoSubscriptions, videoRecommended, tvInputIds,
        musicTrackKeys = musicTrackKeys,
    )
    val scroll = when (activeRowKey) {
        "smart_feed" -> feedScroll
        "your_apps" -> appsScroll
        "tv_inputs" -> tvInputsScroll
        "continue_watching" -> continueScroll
        "jellyfin_recs" -> jellyfinRecsScroll
        "seerr_trending" -> seerrHomeScroll
        "video_subscriptions" -> videoSubsScroll
        "video_recommended" -> videoRecsScroll
        "music_continue" -> musicContinueScroll
        "channels" -> channelScroll
        else -> appsScroll
    }
    return HomeRowJumpTarget(key, scroll)
}

internal fun resolveInitialHomeFocusCandidates(
    returnFocus: String,
    visibleAppKeys: List<String>,
    displayedApps: List<AppEntry>,
    continueItems: List<ContinueItem>,
    smartFeed: List<SmartFeedCard>,
): List<String> = buildList {
    if (returnFocus.isNotBlank() && returnFocus != "all-apps") add(returnFocus)
    addAll(displayedApps.map { "app:${it.packageName}" })
    addAll(visibleAppKeys.filter { it != "all-apps" })
    addAll(continueItems.take(5).map { "show:${it.id}" })
    if (smartFeed.isNotEmpty()) add("feed:hero")
    add("all-apps")
}.distinct()
