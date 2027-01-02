// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.cinema.ui

import de.faserf.designsystem.dpad.faserfFocus
import de.faserf.cinema.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.cinema.state.CinemaSessionCoordinator
import de.faserf.cinemaproto.api.AlphaIndexCount
import de.faserf.cinemaproto.api.BrowseQueryOptions
import de.faserf.cinemaproto.api.LibraryFilters
import de.faserf.cinemaproto.api.LibraryView
import de.faserf.cinemaproto.api.MediaItem
import de.faserf.cinemaproto.api.MediaSortBy
import de.faserf.cinemaproto.api.MediaSortOrder
import de.faserf.common.FaserfLogger
import de.faserf.designsystem.components.FaserfEmptyStateCard
import de.faserf.designsystem.components.FaserfGlassChip
import de.faserf.designsystem.components.FaserfGlassChipRow
import de.faserf.designsystem.components.LocalBottomBarInsetDp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private enum class LibraryMode(val label: String) {
    LIBRARY("Library"),
    COLLECTIONS("Collections"),
    PLAYLISTS("Playlists"),
    FOLDERS("Folders"),
}

/**
 * Library browser supporting Movies, Series, Collections, Playlists, Folder view,
 * Shuffle library, Filter/Sort bar, HDR/DV/Codec badges, and alphabetical jump sidebar.
 */
@Composable
fun LibraryBrowseTab(
    coordinator: CinemaSessionCoordinator,
    onOpenItem: (MediaItem) -> Unit,
    onShufflePlay: (MediaItem) -> Unit,
    initialFilter: String? = null,
) {
    val scope = rememberCoroutineScope()
    val vault by coordinator.vaultManager.vault.collectAsState()
    var libraries by remember { mutableStateOf<List<LibraryView>>(emptyList()) }
    var selectedLibrary by remember { mutableStateOf<LibraryView?>(null) }
    var mode by remember(initialFilter) {
        mutableStateOf(
            when (initialFilter?.trim()?.lowercase()) {
                "collections" -> LibraryMode.COLLECTIONS
                else -> LibraryMode.LIBRARY
            },
        )
    }
    var sortBy by remember { mutableStateOf(MediaSortBy.SORT_NAME) }
    var sortOrder by remember { mutableStateOf(MediaSortOrder.ASCENDING) }
    var unplayedOnly by remember { mutableStateOf(false) }
    var letterFilter by remember { mutableStateOf<String?>(null) }
    var availableFilters by remember { mutableStateOf(LibraryFilters()) }
    var facetState by remember { mutableStateOf(FacetFilterState()) }
    var alphaIndex by remember { mutableStateOf<List<AlphaIndexCount>>(emptyList()) }
    var items by remember { mutableStateOf<List<MediaItem>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableStateOf(0) }
    var contextItem by remember { mutableStateOf<MediaItem?>(null) }

    val srvKey = "${vault.activeServerId}|${vault.activeServer?.primaryBaseUrl.orEmpty()}|${vault.activeServer?.token.orEmpty().hashCode()}|${vault.servers.size}"
    LaunchedEffect(srvKey, initialFilter) {
        val srv = coordinator.vaultManager.ensureUserIdResolved()
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: run { isLoading = false; return@LaunchedEffect }
        try {
            val rawLibs = client.browse.getLibraries()
            libraries = de.faserf.cinemaproto.browse.CinemaLibraryViewFilter.filterVideoLibraries(rawLibs)
            selectedLibrary = pickDefaultCinemaLibrary(libraries, initialFilter)
            if (selectedLibrary == null) isLoading = false
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("LibraryBrowseTab", "Failed loading libraries", ex)
            isLoading = false
        }
    }

    LaunchedEffect(srvKey, selectedLibrary, mode) {
        items = emptyList()
        letterFilter = null
        facetState = FacetFilterState()
        loadError = null
        val lib = selectedLibrary
        if (mode != LibraryMode.LIBRARY || lib == null) {
            availableFilters = LibraryFilters()
            alphaIndex = emptyList()
            return@LaunchedEffect
        }
        val srv = coordinator.vaultManager.ensureUserIdResolved()
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: return@LaunchedEffect
        availableFilters = try {
            client.personAndFilters.getFilters(parentId = lib.id)
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            LibraryFilters()
        }
        alphaIndex = try {
            client.browse.getAlphabeticalIndexCounts(lib.id)
        } catch (ex: CancellationException) {
            throw ex
        } catch (_: Exception) {
            emptyList()
        }
    }

    val context = androidx.compose.ui.platform.LocalContext.current
    val playlistOrderPrefs = remember(context) {
        context.getSharedPreferences("cinema_playlist_orders", android.content.Context.MODE_PRIVATE)
    }
    LaunchedEffect(srvKey, selectedLibrary, mode, sortBy, sortOrder, unplayedOnly, letterFilter, facetState, reloadNonce) {
        if ((mode == LibraryMode.LIBRARY || mode == LibraryMode.FOLDERS) && selectedLibrary == null) {
            isLoading = false
            return@LaunchedEffect
        }
        val srv = coordinator.vaultManager.ensureUserIdResolved()
        val client = srv?.let(coordinator.vaultManager::clientFor) ?: run { isLoading = false; return@LaunchedEffect }
        isLoading = true
        loadError = null
        try {
            items = when (mode) {
                LibraryMode.COLLECTIONS -> client.browse.getCollections()
                LibraryMode.PLAYLISTS -> {
                    val fetched = client.browse.getPlaylists()
                    val savedIds = playlistOrderPrefs.getString(srvKey.orEmpty(), null)
                        ?.split(',')?.filter { it.isNotBlank() }.orEmpty()
                    if (savedIds.isEmpty()) fetched
                    else {
                        val rank = savedIds.withIndex().associate { it.value to it.index }
                        fetched.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
                    }
                }
                LibraryMode.FOLDERS -> selectedLibrary?.let { client.browse.getFolderItems(it.id).items }.orEmpty()
                LibraryMode.LIBRARY -> selectedLibrary?.let { lib ->
                    val includeTypes = libraryIncludeItemTypes(lib)
                    if (facetState.hasActiveFacets) {
                        client.personAndFilters.queryItemsByFacets(
                            facetState.toQuery(parentId = lib.id, includeItemTypes = includeTypes, unplayedOnly = unplayedOnly, sortBy = sortBy, sortOrder = sortOrder),
                        ).items
                    } else {
                        client.browse.getLibraryItems(
                            parentId = lib.id,
                            options = BrowseQueryOptions(
                                limit = 80,
                                sortBy = sortBy,
                                sortOrder = sortOrder,
                                filters = if (unplayedOnly) listOf("IsUnplayed") else emptyList(),
                                nameStartsWith = letterFilter,
                                includeItemTypes = includeTypes,
                                fields = listOf("Overview", "Genres", "ProviderIds", "DateCreated", "PremiereDate", "ParentId"),
                            ),
                        ).items
                    }
                }.orEmpty()
            }
        } catch (ex: CancellationException) {
            throw ex
        } catch (ex: Exception) {
            FaserfLogger.w("LibraryBrowseTab", "Failed loading library items (${selectedLibrary?.name}): ${ex.message}", ex)
            items = emptyList()
            loadError = ex.message ?: "Failed to load library"
        } finally {
            isLoading = false
        }
    }

    var showLibraryMenu by remember { mutableStateOf(false) }
    var showPlaylistReorder by remember { mutableStateOf(false) }
    val activeSourceLabel = if (mode == LibraryMode.LIBRARY) {
        selectedLibrary?.name ?: "Library"
    } else {
        mode.label
    }
    val bottomInset = LocalBottomBarInsetDp.current
    val accent = androidx.compose.material3.MaterialTheme.colorScheme.primary

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = CinemaColors.SurfaceElevated,
                    modifier = Modifier
                        .faserfFocus(RoundedCornerShape(999.dp), accent = accent, borderWidth = 2.dp, focusedScale = 1.04f)
                        .clickable { showLibraryMenu = true },
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(activeSourceLabel, color = CinemaColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        Icon(Icons.Rounded.ArrowDropDown, contentDescription = "Select library", tint = accent)
                    }
                }
                DropdownMenu(
                    expanded = showLibraryMenu,
                    onDismissRequest = { showLibraryMenu = false },
                ) {
                    libraries.forEach { lib ->
                        DropdownMenuItem(
                            text = { Text(lib.name) },
                            onClick = {
                                mode = LibraryMode.LIBRARY
                                selectedLibrary = lib
                                letterFilter = null
                                showLibraryMenu = false
                            },
                        )
                    }
                    if (libraries.isNotEmpty()) {
                        androidx.compose.material3.HorizontalDivider()
                    }
                    LibraryMode.entries.filter { it != LibraryMode.LIBRARY }.forEach { m ->
                        DropdownMenuItem(
                            text = { Text(m.label) },
                            onClick = {
                                mode = m
                                showLibraryMenu = false
                            },
                        )
                    }
                }
            }
            FaserfGlassChipRow(modifier = Modifier.weight(1f).padding(end = 4.dp)) {
                FaserfGlassChip(
                    label = "A–Z",
                    selected = sortBy == MediaSortBy.SORT_NAME,
                    onClick = { sortBy = MediaSortBy.SORT_NAME },
                    accentColor = accent,
                )
                FaserfGlassChip(
                    label = stringResource(R.string.cinema_recent),
                    selected = sortBy == MediaSortBy.DATE_CREATED,
                    onClick = { sortBy = MediaSortBy.DATE_CREATED; sortOrder = MediaSortOrder.DESCENDING },
                    accentColor = accent,
                )
                FaserfGlassChip(
                    label = stringResource(R.string.cinema_rating),
                    selected = sortBy == MediaSortBy.COMMUNITY_RATING,
                    onClick = { sortBy = MediaSortBy.COMMUNITY_RATING; sortOrder = MediaSortOrder.DESCENDING },
                    accentColor = accent,
                )
                FaserfGlassChip(
                    label = stringResource(R.string.cinema_unplayed),
                    selected = unplayedOnly,
                    onClick = { unplayedOnly = !unplayedOnly },
                    accentColor = accent,
                )
                if (mode == LibraryMode.PLAYLISTS && items.size > 1) {
                    FaserfGlassChip(
                        label = stringResource(R.string.cinema_reorder),
                        selected = showPlaylistReorder,
                        onClick = { showPlaylistReorder = true },
                        accentColor = accent,
                    )
                }
            }
            IconButton(
                onClick = {
                    val lib = selectedLibrary ?: return@IconButton
                    val client = coordinator.vaultManager.activeClient() ?: return@IconButton
                    scope.launch {
                        runCatching { client.browse.shuffleLibrary(lib.id, limit = 1).firstOrNull() }
                            .getOrNull()?.let(onShufflePlay)
                    }
                },
            ) { Icon(Icons.Rounded.Shuffle, "Shuffle Library", tint = accent) }
        }

        if (mode == LibraryMode.LIBRARY) {
            LibraryFacetFilterBar(
                available = availableFilters,
                state = facetState,
                onChange = { facetState = it },
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }

        if (isLoading) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = accent)
            }
        } else if (items.isEmpty()) {
            Box(
                modifier = Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(24.dp),
                contentAlignment = Alignment.Center,
            ) {
                val hasFilter = letterFilter != null || unplayedOnly
                FaserfEmptyStateCard(
                    title = when {
                        loadError != null -> "Couldn't load library"
                        hasFilter -> "No matching titles"
                        else -> "No library items found"
                    },
                    icon = Icons.Rounded.VideoLibrary,
                    actionLabel = when {
                        loadError != null -> "Retry"
                        hasFilter -> "Clear filters"
                        else -> null
                    },
                    onAction = when {
                        loadError != null -> ({ reloadNonce++ })
                        hasFilter -> ({ letterFilter = null; unplayedOnly = false })
                        else -> null
                    },
                    accentColor = accent,
                    compact = true,
                )
            }
        } else {
            Row(modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 148.dp),
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentPadding = PaddingValues(start = 16.dp, top = 12.dp, end = 16.dp, bottom = bottomInset + 24.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(items, key = { "${it.serverId}:${it.id}" }) { item ->
                        CinemaPosterCard(
                            item = item,
                            onClick = { onOpenItem(item) },
                            modifier = Modifier.dpadSelectHoldAndMenu(
                                onShortPress = { onOpenItem(item) },
                                onHoldMenu = { contextItem = item },
                            ),
                        )
                    }
                }
                contextItem?.let { target ->
                    MediaCardContextMenu(
                        item = target,
                        actions = MediaContextActions(
                            onToggleWatched = { mediaItem, watched ->
                                scope.launch {
                                    val client = coordinator.vaultManager.activeClient() ?: return@launch
                                    runCatching { client.browse.setPlayed(mediaItem.id, watched) }
                                        .onSuccess { items = items.map { cur -> if (cur.id == mediaItem.id) cur.copy(played = watched) else cur } }
                                }
                            },
                            onPlayFromBeginning = { onShufflePlay(it.copy(playbackPositionMs = 0L)) },
                            onToggleWatchlist = { mediaItem ->
                                scope.launch {
                                    val client = coordinator.vaultManager.activeClient() ?: return@launch
                                    runCatching { client.browse.setFavorite(mediaItem.id, !mediaItem.isFavorite) }
                                        .onSuccess { items = items.map { cur -> if (cur.id == mediaItem.id) cur.copy(isFavorite = !mediaItem.isFavorite) else cur } }
                                }
                            },
                        ),
                        onDismiss = { contextItem = null },
                    )
                }
                if (mode == LibraryMode.LIBRARY && alphaIndex.isNotEmpty()) {
                    LazyColumn(
                        modifier = Modifier.width(48.dp).fillMaxHeight().padding(top = 8.dp, bottom = bottomInset + 16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        item {
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .faserfFocus(RoundedCornerShape(8.dp), accent = CinemaColors.Accent, borderWidth = 2.dp, focusedScale = 1.06f)
                                    .clickable { letterFilter = null },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    "*",
                                    color = if (letterFilter == null) CinemaColors.Accent else CinemaColors.TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                        items(alphaIndex, key = { it.letter }) { entry ->
                            Box(
                                modifier = Modifier
                                    .size(48.dp)
                                    .faserfFocus(RoundedCornerShape(8.dp), accent = CinemaColors.Accent, borderWidth = 2.dp, focusedScale = 1.06f)
                                    .clickable { letterFilter = entry.letter },
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    entry.letter,
                                    color = if (letterFilter == entry.letter) CinemaColors.Accent else CinemaColors.TextMuted,
                                    fontSize = 11.sp,
                                    fontWeight = if (letterFilter == entry.letter) FontWeight.Bold else FontWeight.Normal,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
    if (showPlaylistReorder && mode == LibraryMode.PLAYLISTS) {
        PlaylistReorderSheet(
            playlistName = activeSourceLabel,
            initialItems = items.map { ReorderablePlaylistEntry(id = it.id, title = it.name, subtitle = it.productionYear?.toString().orEmpty()) },
            onCommitOrder = { orderedIds ->
                playlistOrderPrefs.edit().putString(srvKey.orEmpty(), orderedIds.joinToString(",")).apply()
                val byId = items.associateBy { it.id }
                items = orderedIds.mapNotNull { byId[it] }
                showPlaylistReorder = false
            },
            onDismiss = { showPlaylistReorder = false },
        )
    }
}

internal fun libraryIncludeItemTypes(lib: LibraryView): List<String> = when (lib.collectionType?.trim()?.lowercase()) {
    "tvshows" -> listOf("Series")
    "movies" -> listOf("Movie")
    null, "" -> when {
        listOf("series", "serien", "show").any { lib.name.contains(it, true) } -> listOf("Series")
        listOf("movie", "film").any { lib.name.contains(it, true) } -> listOf("Movie")
        else -> emptyList()
    }
    else -> emptyList()
}

internal fun pickDefaultCinemaLibrary(
    libraries: List<LibraryView>,
    initialFilter: String?,
): LibraryView? {
    if (libraries.isEmpty()) return null
    val excludedTypes = setOf("books", "music", "playlists", "boxsets"); val nonMediaTokens = listOf("bücher", "books", "manga", "music")
    fun LibraryView.isVideoLibrary(): Boolean { val ct = collectionType.orEmpty().lowercase(); val n = name.lowercase(); return ct !in excludedTypes && nonMediaTokens.none { n.contains(it) } }
    val filt = initialFilter?.trim()?.lowercase()
    val firstVideo = libraries.firstOrNull { it.isVideoLibrary() }
    return when (filt) {
        "movies" -> libraries.firstOrNull {
            it.collectionType.equals("movies", true) || it.name.contains("movie", true) || it.name.contains("film", true)
        } ?: firstVideo ?: libraries.firstOrNull()
        "series" -> libraries.firstOrNull {
            it.collectionType.equals("tvshows", true) || it.name.contains("series", true) || it.name.contains("show", true) || it.name.contains("serien", true)
        } ?: firstVideo ?: libraries.firstOrNull()
        else -> libraries.firstOrNull { it.collectionType.equals("movies", true) }
            ?: libraries.firstOrNull { it.collectionType.equals("tvshows", true) }
            ?: firstVideo
            ?: libraries.firstOrNull()
    }
}
