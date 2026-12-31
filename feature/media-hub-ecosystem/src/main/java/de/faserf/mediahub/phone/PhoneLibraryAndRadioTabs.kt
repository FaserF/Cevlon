// SPDX-License-Identifier: GPL-3.0-only
package de.faserf.mediahub.phone

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Album
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.LibraryOrderStore
import de.faserf.mediahub.controller.LibrarySort
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.toPlaybackTrack
import de.faserf.mediahub.ui.MusicCollectionDetail

@Composable
fun PhoneLibraryTab(
    controller: FaserfPlaybackController,
    modifier: Modifier = Modifier,
    onOpenCollection: ((MusicCollectionDetail) -> Unit)? = null,
    onCreatePlaylistClick: (() -> Unit)? = null,
) {
    val ui by controller.uiState.collectAsState()
    val context = androidx.compose.ui.platform.LocalContext.current
    val audioPerm = if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
        android.Manifest.permission.READ_MEDIA_AUDIO
    } else {
        android.Manifest.permission.READ_EXTERNAL_STORAGE
    }
    var hasAudioPerm by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(
            androidx.core.content.ContextCompat.checkSelfPermission(context, audioPerm) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED,
        )
    }
    val permLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        hasAudioPerm = granted
        if (granted) controller.refreshLocalAudio()
    }
    LaunchedEffect(hasAudioPerm) { if (hasAudioPerm) controller.refreshLocalAudio() }

    val allKnownTracks = (
        ui.libraryTracks +
            ui.homeShelves.flatMap { it.items } +
            ui.providerShelves.flatMap { s -> s.items.map { it.toPlaybackTrack() } } +
            ui.serverMusic.tracks +
            ui.queue
        ).distinctBy { it.id }
    val likedTracks = allKnownTracks.filter { it.id in ui.likedTrackIds }
    val localTracks = ui.localTracks.map { loc ->
        PlaybackTrack(
            id = loc.id,
            uri = loc.uri,
            title = loc.title,
            artist = loc.artist,
            album = "Local Audio",
            durationMs = loc.durationMs,
            source = "local",
        )
    }

    var sectionFilter by remember { mutableStateOf("all") }
    var findQuery by remember { mutableStateOf("") }
    var sortMode by remember { mutableStateOf(LibraryOrderStore.loadSort(context)) }
    var pinnedIds by remember { mutableStateOf(LibraryOrderStore.loadPinned(context)) }
    val showPlaylists = sectionFilter == "all" || sectionFilter == "playlists"
    val showLiked = sectionFilter == "all" || sectionFilter == "liked"
    val showAlbums = sectionFilter == "all" || sectionFilter == "albums"
    val showLocal = sectionFilter == "all" || sectionFilter == "local"

    val filteredLiked = LibraryOrderStore.arrange(
        entries = likedTracks.filter { matchesFindInList(findQuery, it.title, it.artist, it.album) },
        idOf = { it.id }, titleOf = { it.title }, creatorOf = { it.artist },
        sort = sortMode, pinnedIds = pinnedIds,
    )
    val filteredLocal = LibraryOrderStore.arrange(
        entries = localTracks.filter { matchesFindInList(findQuery, it.title, it.artist, it.album) },
        idOf = { it.id }, titleOf = { it.title }, creatorOf = { it.artist },
        sort = sortMode, pinnedIds = pinnedIds,
    )
    val filteredPlaylists = LibraryOrderStore.arrange(
        entries = ui.directPlaylists.distinctBy { "${it.provider}:${it.id}" }
            .filter { matchesFindInList(findQuery, it.title, it.provider) },
        idOf = { "dpl:${it.provider}:${it.id}" }, titleOf = { it.title }, creatorOf = { it.provider },
        sort = sortMode, pinnedIds = pinnedIds,
    )

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = de.faserf.designsystem.components.LocalBottomBarInsetDp.current + 24.dp),
    ) {
        val visibleAlbums = if (onOpenCollection != null) ui.serverMusic.albums.take(6) else emptyList()
        val albumCountLabel = if (visibleAlbums.size < ui.serverMusic.albums.size && visibleAlbums.isNotEmpty()) {
            "${visibleAlbums.size}/${ui.serverMusic.albums.size}"
        } else {
            "${visibleAlbums.size}"
        }
        item { OfflineModeBanner() }
        item {
            FindInListBar(
                query = findQuery,
                onQueryChange = { findQuery = it },
                placeholder = "Find in library…",
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        item {
            de.faserf.designsystem.components.FaserfScrollableChipBar(
                horizontalPadding = 0.dp,
                verticalPadding = 2.dp,
                spacing = 6.dp,
            ) {
                LibrarySort.entries.forEach { mode ->
                    item("sort_${mode.name}") {
                        de.faserf.designsystem.components.FaserfSingleLineFilterChip(
                            label = mode.label,
                            selected = sortMode == mode,
                            onClick = {
                                sortMode = mode
                                LibraryOrderStore.saveSort(context, mode)
                            },
                        )
                    }
                }
            }
        }
        item {
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                de.faserf.designsystem.components.FaserfScrollableChipBar(
                    horizontalPadding = 0.dp,
                    verticalPadding = 2.dp,
                    spacing = 6.dp,
                    modifier = Modifier.weight(1f),
                ) {
                    item("lib_all") { de.faserf.designsystem.components.FaserfSingleLineFilterChip("All", sectionFilter == "all", { sectionFilter = "all" }) }
                    item("lib_pl") { de.faserf.designsystem.components.FaserfSingleLineFilterChip("Playlists (${ui.directPlaylists.size})", sectionFilter == "playlists", { sectionFilter = "playlists" }) }
                    item("lib_lk") { de.faserf.designsystem.components.FaserfSingleLineFilterChip("Liked (${likedTracks.size})", sectionFilter == "liked", { sectionFilter = "liked" }) }
                    item("lib_al") { de.faserf.designsystem.components.FaserfSingleLineFilterChip("Albums ($albumCountLabel)", sectionFilter == "albums", { sectionFilter = "albums" }) }
                    item("lib_lc") { de.faserf.designsystem.components.FaserfSingleLineFilterChip("Local (${localTracks.size})", sectionFilter == "local", { sectionFilter = "local" }) }
                }
                if (onCreatePlaylistClick != null) {
                    Text(
                        "+ New",
                        color = M3ExpressiveTokens.AccentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .clickable(onClick = onCreatePlaylistClick)
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                    )
                }
            }
        }
        if (showPlaylists && filteredPlaylists.isNotEmpty()) {
            items(filteredPlaylists, key = { "dpl:${it.provider}:${it.id}" }) { pl ->
                val pinKey = "dpl:${pl.provider}:${pl.id}"
                SwipeToPinLibraryRow(
                    pinned = pinKey in pinnedIds,
                    onTogglePin = { pinnedIds = LibraryOrderStore.togglePinned(context, pinKey) },
                ) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable {
                            controller.searchCatalog(pl.title, ui.activeProviderFilter)
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Album, "Playlist", tint = if (pinKey in pinnedIds) FaserfDarkColors.Ok else M3ExpressiveTokens.AccentPrimary)
                    Column(Modifier.weight(1f)) {
                        Text(pl.title, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${de.faserf.mediahub.controller.providerBadgeLabel(pl.provider)} · ${pl.trackCount} tracks", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1)
                    }
                }
                }
            }
        }
        if (showLocal && !hasAudioPerm) {
            item {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { permLauncher.launch(audioPerm) }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        "Grant local audio permission to browse device music",
                        color = FaserfDarkColors.Text,
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        "Allow",
                        color = M3ExpressiveTokens.AccentPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 10.dp),
                    )
                }
            }
        }
        if (showAlbums && visibleAlbums.isNotEmpty()) {
            items(visibleAlbums.distinctBy { it.id }, key = { "alb:${it.id}" }) { alb ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(MaterialTheme.colorScheme.surfaceContainer)
                        .clickable {
                            val albTracks = ui.serverMusic.tracks.filter {
                                it.album.equals(alb.name, ignoreCase = true)
                            }
                            onOpenCollection?.invoke(
                                MusicCollectionDetail(
                                    id = alb.id,
                                    title = alb.name,
                                    subtitle = alb.artists.joinToString(", "),
                                    source = "jellyfin",
                                    artworkUrl = alb.primaryImageUrl.orEmpty(),
                                    tracks = albTracks,
                                ),
                            )
                        }
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Icon(Icons.Default.Album, "Album", tint = FaserfDarkColors.Info)
                    Column(Modifier.weight(1f)) {
                        Text(alb.name, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(alb.artists.joinToString(", "), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }
        }
        if (showLiked) items(filteredLiked.distinctBy { it.id }, key = { "lk:${it.id}" }) { t ->
            SwipeToQueueRow(onQueue = { controller.addToQueue(t) }) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(M3ExpressiveTokens.SurfaceContainerHigh)
                    .clickable { controller.playTrack(t, filteredLiked) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(t.title, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(t.artist, color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp, maxLines = 1)
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = FaserfDarkColors.Ok)
            }
            }
        }
        if (showLocal) items(filteredLocal.distinctBy { it.id }, key = { "loc:${it.id}" }) { loc ->
            SwipeToQueueRow(onQueue = { controller.addToQueue(loc) }) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(M3ExpressiveTokens.SurfaceContainer)
                    .clickable { controller.playTrack(loc, filteredLocal) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(loc.title, color = FaserfDarkColors.Text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${loc.artist} • Local", color = FaserfDarkColors.TextSubtle, fontSize = 11.sp, maxLines = 1)
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = M3ExpressiveTokens.AccentPrimary)
            }
            }
        }
    }
}

@Composable
fun PhoneRadioTab(controller: FaserfPlaybackController, modifier: Modifier = Modifier) {
    val ui by controller.uiState.collectAsState()
    LaunchedEffect(Unit) { if (ui.radioStations.isEmpty()) controller.refreshRadioTop() }

    val radioTracks = ui.radioStations.map { st ->
        PlaybackTrack(
            id = "radio:${st.stationUuid}",
            uri = st.streamUrl,
            title = st.name,
            artist = st.country.ifBlank { "Live Radio" },
            album = "Radio",
            artworkUrl = st.favicon,
            source = "radio",
        )
    }

    LazyColumn(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(8.dp),
        contentPadding = PaddingValues(bottom = de.faserf.designsystem.components.LocalBottomBarInsetDp.current + 24.dp),
    ) {
        item {
            Text(
                "Live Radio (HTTPS • ${ui.radioStations.size})",
                color = FaserfDarkColors.Ok,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        items(ui.radioStations.zip(radioTracks).distinctBy { it.first.stationUuid }, key = { it.first.stationUuid }) { (st, track) ->
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(FaserfDarkColors.Surface2)
                    .clickable { controller.playTrack(track, radioTracks) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(Icons.Default.Radio, "Radio", tint = FaserfDarkColors.Ok)
                Column(Modifier.weight(1f)) {
                    Text(st.name, color = FaserfDarkColors.Text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        "${st.country.ifBlank { "Global" }} • ${st.codec} ${if (st.bitrate > 0) "${st.bitrate}k" else ""}",
                        color = M3ExpressiveTokens.OnSurfaceSubtle,
                        fontSize = 11.sp,
                    )
                }
                Icon(Icons.Default.PlayArrow, "Play", tint = FaserfDarkColors.Ok)
            }
        }
    }
}
