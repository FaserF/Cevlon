package app.flick.tv.home

import android.content.pm.ApplicationInfo
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed as lazyRowItemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.tv.material3.*
import app.flick.tv.R
import app.flick.tv.apps.AppEntry
import app.flick.tv.apps.VirtualAppCatalogueBuilder
import app.flick.tv.ui.theme.FlickColors
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

internal enum class AllAppsFilter(val label: String) {
    All("All"),
    Pinned("Pinned on Home"),
    Virtual("Integrated Apps"),
    Other("Not on Home"),
}

internal data class TvAppCategorySection(
    val id: String,
    val title: String,
    val apps: List<AppEntry>,
)

/**
 * Pure Projectivy-style categorizer grouping installed & virtual TV apps into clean rows
 * while preserving deterministic ordering and zero duplicate placements across rows.
 */
internal fun categorizeTvAllApps(
    apps: List<AppEntry>,
    pinnedPackages: Set<String>,
): List<TvAppCategorySection> {
    if (apps.isEmpty()) return emptyList()
    val favorites = apps.filter { it.packageName in pinnedPackages }
    val virtual = apps.filter { VirtualAppCatalogueBuilder.isVirtualPackage(it.packageName) }
    val virtualSet = virtual.mapTo(HashSet()) { it.packageName }
    val media = apps.filter { app ->
        app.packageName !in virtualSet && isMediaOrStreamingApp(app)
    }
    val mediaSet = media.mapTo(HashSet()) { it.packageName }
    val games = apps.filter { app ->
        app.packageName !in mediaSet && app.category == ApplicationInfo.CATEGORY_GAME
    }
    val gameSet = games.filterNot { it.packageName in virtualSet }.mapTo(HashSet()) { it.packageName }
    val toolsAndSystem = apps.filter { app ->
        app.packageName !in virtualSet && app.packageName !in mediaSet && app.packageName !in gameSet
    }
    return buildList {
        if (favorites.isNotEmpty()) add(TvAppCategorySection("favorites", "Favorites", favorites))
        if (media.isNotEmpty()) add(TvAppCategorySection("media", "Media & Streaming", media))
        if (virtual.isNotEmpty()) add(TvAppCategorySection("integrated", "Integrated Apps", virtual))
        if (games.isNotEmpty()) add(TvAppCategorySection("games", "Games", games))
        if (toolsAndSystem.isNotEmpty()) add(TvAppCategorySection("system", "Tools & System", toolsAndSystem))
    }
}

private fun isMediaOrStreamingApp(app: AppEntry): Boolean {
    if (app.category == ApplicationInfo.CATEGORY_VIDEO || app.category == ApplicationInfo.CATEGORY_AUDIO) return true
    val pkg = app.packageName.lowercase()
    return listOf(
        "youtube", "smarttube", "netflix", "disney", "amazonvideo", "prime", "jellyfin",
        "plex", "kodi", "twitch", "spotify", "zdf", "ard", "dazn", "wow", "paramount", "crunchyroll",
    ).any { it in pkg }
}

/**
 * Projectivy-style Android TV All Apps view seamlessly integrated with Home:
 * - Single clean dark scrim matching Home (zero extra Mali-G31 blur FBO passes)
 * - Exact same 142.dp x 16:9 [AppCard] tiles across categorized rows and filtered grids
 * - Unified Google Sans Flex typography from [MaterialTheme.typography]
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
internal fun AllAppsDrawer(
    state: HomeState,
    actions: HomeActions,
    scroll: LazyGridState,
    focusedApp: String?,
    onFocusedApp: (String) -> Unit,
    onPanel: (HomePanel) -> Unit,
    onClose: () -> Unit,
    isInteractive: () -> Boolean,
) {
    val interactive = isInteractive()
    val windowFocused = LocalWindowInfo.current.isWindowFocused
    val pinnedPackages = remember(state.settings, state.apps) {
        HomePolicy.homeAppPackages(state.settings, state.apps).toSet()
    }
    var filter by remember { mutableStateOf(AllAppsFilter.All) }
    val filteredApps = remember(state.apps, pinnedPackages, filter) {
        when (filter) {
            AllAppsFilter.All -> state.apps
            AllAppsFilter.Pinned -> state.apps.filter { it.packageName in pinnedPackages }
            AllAppsFilter.Virtual -> state.apps.filter { VirtualAppCatalogueBuilder.isVirtualPackage(it.packageName) }
            AllAppsFilter.Other -> state.apps.filter { it.packageName !in pinnedPackages }
        }
    }
    val sections = remember(state.apps, pinnedPackages) {
        categorizeTvAllApps(state.apps, pinnedPackages)
    }
    val sectionsListState = androidx.compose.foundation.lazy.rememberLazyListState()
    val packages = remember(filteredApps) { filteredApps.map { it.packageName } }
    var lastFocusedIndex by remember { mutableIntStateOf(scroll.firstVisibleItemIndex) }
    val focusTarget = remember(packages, focusedApp, lastFocusedIndex) {
        drawerFocusTarget(packages, focusedApp, lastFocusedIndex)
    }
    val sectionFocusTarget = remember(sections, focusedApp) {
        categorizedDrawerFocusTarget(sections, focusedApp)
    }
    val fallbackChipRequester = remember { FocusRequester() }
    var focusPending by remember { mutableStateOf(true) }
    var chipFocused by remember { mutableStateOf(false) }
    var drawerHasFocus by remember { mutableStateOf(false) }

    val drawerBackScrub = de.faserf.designsystem.motion.rememberPredictiveBackScrubState(enabled = interactive, onBack = onClose)
    LaunchedEffect(interactive, windowFocused, drawerHasFocus, chipFocused, filter, focusedApp, packages) {
        if (!interactive || !windowFocused || chipFocused) return@LaunchedEffect
        val staleFocused = focusedApp != null && packages.isNotEmpty() && focusedApp !in packages
        if (staleFocused) {
            val replacement = if (filter == AllAppsFilter.All) sectionFocusTarget?.second else focusTarget
            if (replacement != null) onFocusedApp(replacement)
        }
        if (staleFocused || !drawerHasFocus) {
            androidx.compose.runtime.withFrameNanos { }
            if (filteredApps.isEmpty()) {
                runCatching { fallbackChipRequester.requestFocus() }
            } else {
                if (filter == AllAppsFilter.All && sectionFocusTarget != null) {
                    runCatching { sectionsListState.scrollToItem(sectionFocusTarget.first) }
                } else if (focusTarget != null) {
                    packages.indexOf(focusTarget).takeIf { it >= 0 }?.let { runCatching { scroll.scrollToItem(it) } }
                }
                focusPending = true
            }
        }
    }

    val tileWidth = 142.dp
    val baseBg = FlickColors.Background
    val ambientAccent = MaterialTheme.colorScheme.primary
    Box(
        Modifier
            .fillMaxSize()
            .graphicsLayer {
                val p = drawerBackScrub.progress.coerceIn(0f, 1f)
                val s = 1f - 0.05f * p
                scaleX = s
                scaleY = s
                alpha = 1f - 0.14f * p
            }
            .background(
                Brush.verticalGradient(
                    0.0f to baseBg.copy(alpha = 0.84f),
                    0.45f to baseBg.copy(alpha = 0.88f),
                    1.0f to baseBg.copy(alpha = 0.94f),
                ),
            )
            .background(
                Brush.radialGradient(
                    colors = listOf(ambientAccent.copy(alpha = 0.08f), Color.Transparent),
                    radius = 920f,
                ),
            )
            .pointerInput(Unit) { detectTapGestures(onTap = {}) },
    ) {
        Column(
            Modifier
                .fillMaxSize()
                .padding(start = 44.dp, end = 44.dp, top = 40.dp, bottom = 20.dp)
                .onFocusChanged { drawerHasFocus = it.hasFocus }
                .focusProperties { exit = { FocusRequester.Cancel } }
                .focusGroup(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        stringResource(R.string.ui_all_apps),
                        style = MaterialTheme.typography.headlineMedium,
                        color = FlickColors.Foreground,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        stringResource(R.string.all_apps_hint_long_press),
                        style = MaterialTheme.typography.bodySmall,
                        color = FlickColors.Secondary,
                    )
                }
                Text(
                    stringResource(R.string.all_apps_count, filteredApps.size),
                    style = MaterialTheme.typography.labelMedium,
                    color = FaserfDarkColors.Info,
                )
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AllAppsFilter.entries.forEach { f ->
                    val count = when (f) {
                        AllAppsFilter.All -> state.apps.size
                        AllAppsFilter.Pinned -> state.apps.count { it.packageName in pinnedPackages }
                        AllAppsFilter.Virtual -> state.apps.count { VirtualAppCatalogueBuilder.isVirtualPackage(it.packageName) }
                        AllAppsFilter.Other -> state.apps.count { it.packageName !in pinnedPackages }
                    }
                    if (!shouldShowAllAppsChip(f, count)) return@forEach
            val active = f == filter
            Surface(onClick = { filter = f; focusPending = false },
                modifier = Modifier.let { m -> if (f == AllAppsFilter.All) m.focusRequester(fallbackChipRequester) else m }
                    .onFocusChanged { chipFocused = it.isFocused },
                        shape = ClickableSurfaceDefaults.shape(CircleShape),
                        colors = ClickableSurfaceDefaults.colors(
                            containerColor = if (active) FlickColors.Foreground.copy(alpha = 0.20f) else FlickColors.Foreground.copy(alpha = 0.09f),
                            contentColor = if (active) FlickColors.Foreground else FlickColors.Foreground.copy(alpha = 0.80f),
                            focusedContainerColor = FlickColors.FocusBackground.copy(alpha = 0.95f),
                            focusedContentColor = FlickColors.FocusForeground,
                        ),
                        border = ClickableSurfaceDefaults.border(
                            border = if (active) Border(BorderStroke(1.dp, FlickColors.Foreground.copy(alpha = 0.44f)), shape = CircleShape) else Border.None,
                            focusedBorder = Border.None,
                        ),
                        scale = ClickableSurfaceDefaults.scale(focusedScale = 1.0f),
                    ) {
                        val chipLabel = when (f) {
                            AllAppsFilter.All -> stringResource(R.string.all_apps_filter_all)
                            AllAppsFilter.Pinned -> stringResource(R.string.all_apps_filter_pinned)
                            AllAppsFilter.Virtual -> stringResource(R.string.all_apps_filter_integrated)
                            AllAppsFilter.Other -> stringResource(R.string.all_apps_filter_other)
                        }
                        Text(
                            "$chipLabel ($count)",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                        )
                    }
                }
            }

            if (filteredApps.isEmpty()) {
                if (state.loading) {
                    de.faserf.designsystem.glass.SkeletonAppGrid(columns = 5, rows = 2, itemSize = 72.dp)
                } else {
                    Text(
                        stringResource(R.string.all_apps_empty_filter),
                        style = MaterialTheme.typography.bodyMedium,
                        color = FlickColors.Secondary,
                    )
                }
            } else if (filter == AllAppsFilter.All) {
                LazyColumn(
                    state = sectionsListState,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                    contentPadding = PaddingValues(top = 4.dp, bottom = 24.dp),
                ) {
                    items(
                        count = sections.size,
                        key = { idx -> sections[idx].id },
                    ) { sIdx ->
                        val section = sections[sIdx]
                        val secTitle = when (section.id) {
                            "favorites" -> stringResource(R.string.all_apps_section_favorites)
                            "media" -> stringResource(R.string.all_apps_section_media)
                            "integrated" -> stringResource(R.string.all_apps_filter_integrated)
                            "games" -> stringResource(R.string.all_apps_section_games)
                            "system" -> stringResource(R.string.all_apps_section_system)
                            else -> section.title
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                "$secTitle (${section.apps.size})",
                                style = MaterialTheme.typography.titleMedium,
                                color = FlickColors.Foreground,
                                fontWeight = FontWeight.SemiBold,
                            )
                            LazyRow(
                                horizontalArrangement = Arrangement.spacedBy(16.dp),
                                contentPadding = PaddingValues(horizontal = 2.dp, vertical = 2.dp),
                            ) {
                                lazyRowItemsIndexed(
                                    section.apps,
                                    key = { _, app -> "${section.id}:${app.packageName}" },
                                    contentType = { _, _ -> "tv_app_tile" },
                                ) { index, app ->
                                    TvAllAppsTile(
                                        app = app,
                                        tileWidth = tileWidth,
                                        isPinned = app.packageName in pinnedPackages,
                                        shouldRequestInitialFocus = focusPending && sectionFocusTarget?.first == sIdx && sectionFocusTarget.second == app.packageName,
                                        interactive = interactive,
                                        windowFocused = windowFocused,
                                        canManage = HomePolicy.canManage(state.settings),
                                        onFocused = {
                                            focusPending = false
                                            chipFocused = false
                                            lastFocusedIndex = index
                                            onFocusedApp(app.packageName)
                                        },
                                        onClick = {
                                            if (isInteractive()) {
                                                lastFocusedIndex = index
                                                onFocusedApp(app.packageName)
                                                actions.launchApp(app)
                                            }
                                        },
                                        onLongClick = {
                                            if (isInteractive()) {
                                                lastFocusedIndex = index
                                                onFocusedApp(app.packageName)
                                                onPanel(HomePanel.AppOptions(app, fromAllApps = true))
                                            }
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(tileWidth),
                    state = scroll,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp, start = 2.dp, end = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(
                        filteredApps,
                        key = { _, app -> app.packageName },
                        contentType = { _, _ -> "tv_app_tile" },
                    ) { index, app ->
                        TvAllAppsTile(
                            app = app,
                            tileWidth = tileWidth,
                            isPinned = app.packageName in pinnedPackages,
                            shouldRequestInitialFocus = focusPending && focusTarget == app.packageName,
                            interactive = interactive,
                            windowFocused = windowFocused,
                            canManage = HomePolicy.canManage(state.settings),
                            onFocused = {
                                focusPending = false
                                chipFocused = false
                                lastFocusedIndex = index
                                onFocusedApp(app.packageName)
                            },
                            onClick = {
                                if (isInteractive()) {
                                    lastFocusedIndex = index
                                    onFocusedApp(app.packageName)
                                    actions.launchApp(app)
                                }
                            },
                            onLongClick = {
                                if (isInteractive()) {
                                    lastFocusedIndex = index
                                    onFocusedApp(app.packageName)
                                    onPanel(HomePanel.AppOptions(app, fromAllApps = true))
                                }
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TvAllAppsTile(
    app: AppEntry,
    tileWidth: androidx.compose.ui.unit.Dp,
    isPinned: Boolean,
    shouldRequestInitialFocus: Boolean,
    interactive: Boolean,
    windowFocused: Boolean,
    canManage: Boolean,
    onFocused: () -> Unit,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val focus = remember { FocusRequester() }
    var placed by remember { mutableStateOf(false) }
    if (shouldRequestInitialFocus) {
        LaunchedEffect(placed, interactive, windowFocused) {
            if (placed && interactive && windowFocused) {
                if (runCatching { focus.requestFocus() }.isSuccess) onFocused()
                else { kotlinx.coroutines.delay(50L); if (runCatching { focus.requestFocus() }.isSuccess) onFocused() }
            }
        }
    }
    Column(
        modifier = Modifier.width(tileWidth),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box {
            AppCard(
                app = app, compact = false, tileWidth = tileWidth,
                modifier = Modifier.focusRequester(focus).onPlaced { placed = true }
                    .onFocusChanged { if (it.isFocused && interactive && windowFocused) onFocused() },
                onClick = onClick, onLongClick = if (canManage) onLongClick else null,
            )
            if (isPinned) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(18.dp)
                        .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.87f), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Default.PushPin, stringResource(R.string.all_apps_pinned_cd), tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(11.dp))
                }
            }
        }
        Text(
            app.name,
            style = MaterialTheme.typography.labelMedium,
            color = FaserfDarkColors.Text,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {},
        )
    }
}

internal fun categorizedDrawerFocusTarget(
    sections: List<TvAppCategorySection>,
    focusedPackage: String?,
): Pair<Int, String>? {
    if (sections.isEmpty()) return null
    if (focusedPackage != null) {
        sections.forEachIndexed { idx, sec ->
            if (sec.apps.any { it.packageName == focusedPackage }) return idx to focusedPackage
        }
    }
    val firstPkg = sections.firstOrNull()?.apps?.firstOrNull()?.packageName ?: return null
    return 0 to firstPkg
}

internal fun categorizedDrawerInitialFocusTarget(sections: List<TvAppCategorySection>, focusedPackage: String?): String? {
    val first = sections.firstOrNull()?.apps?.map { it.packageName }.orEmpty()
    return if (first.isEmpty()) null else focusedPackage?.takeIf { it in first } ?: first.first()
}

/** Package identity survives reorder; removal selects the nearest remaining position. */
internal fun drawerFocusTarget(packages: List<String>, focusedPackage: String?, lastIndex: Int): String? {
    if (packages.isEmpty()) return null
    return focusedPackage?.takeIf { it in packages } ?: packages[lastIndex.coerceIn(0, packages.lastIndex)]
}

internal fun resolveFocusedDrawerApp(apps: List<AppEntry>, focusTarget: String?): AppEntry? {
    if (apps.isEmpty() || focusTarget == null) return null
    return apps.firstOrNull { it.packageName == focusTarget }
}

internal fun allAppsBackdropAlpha(hasArtwork: Boolean, isBanner: Boolean): Float {
    if (!hasArtwork) return 0f
    return if (isBanner) 0.28f else 0.20f
}
