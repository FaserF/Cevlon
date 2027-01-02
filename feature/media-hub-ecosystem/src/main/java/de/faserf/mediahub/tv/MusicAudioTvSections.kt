package de.faserf.mediahub.tv

import de.faserf.mediahub.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Border
import androidx.tv.material3.ClickableSurfaceDefaults
import androidx.tv.material3.Icon
import androidx.tv.material3.Surface
import androidx.tv.material3.Text
import de.faserf.common.MusicRecItem
import de.faserf.common.MusicRecShelf
import de.faserf.common.SmartMusicDiscovery
import de.faserf.designsystem.tokens.FaserfTvTokens
import de.faserf.mediacore.sync.PlaybackTrack
import de.faserf.mediahub.controller.FaserfPlaybackController
import de.faserf.mediahub.controller.NativePlayerUiState
import de.faserf.mediahub.controller.refreshLocalAudio
import de.faserf.mediahub.controller.refreshRadioTop
import de.faserf.mediahub.controller.searchCatalog
import de.faserf.mediahub.controller.toPlaybackTrack
import de.faserf.common.M3ExpressiveTokens
import de.faserf.designsystem.tokens.FaserfDarkColors

internal val AI_MUSIC_MOODS: List<String> = listOf("Focus", "Chill", "Workout", "Synthwave", "Party")

private fun LazyListState.firstVisibleFocusIndex(): Int =
    layoutInfo.visibleItemsInfo.firstOrNull { it.offset >= 0 }?.index ?: firstVisibleItemIndex

@Composable
internal fun ActionChip(label: String, selected: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
        colors = ClickableSurfaceDefaults.colors(
            containerColor = if (selected) M3ExpressiveTokens.AccentPrimary else M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.40f),
            contentColor = if (selected) M3ExpressiveTokens.SurfaceBase else Color.White,
            focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
        ),
    ) {
        Text(label, Modifier.padding(horizontal = 14.dp, vertical = 8.dp), fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
internal fun MoodChipRow(
    activeMood: String,
    isGenerating: Boolean,
    onSelectMood: (String) -> Unit,
    firstChipFocusRequester: FocusRequester? = null,
) {
    val rowState = rememberLazyListState()
    val focusIdx by remember(rowState) { derivedStateOf { rowState.firstVisibleFocusIndex() } }
    LazyRow(state = rowState, horizontalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 2.dp)) {
        itemsIndexed(AI_MUSIC_MOODS, key = { _, m -> m }) { idx, mood ->
            val selected = activeMood.equals(mood, ignoreCase = true)
            val attach = firstChipFocusRequester != null && idx == focusIdx
            Surface(
                onClick = { onSelectMood(mood) },
                modifier = if (attach) Modifier.focusRequester(firstChipFocusRequester) else Modifier,
                shape = ClickableSurfaceDefaults.shape(RoundedCornerShape(999.dp)),
                colors = ClickableSurfaceDefaults.colors(
                    containerColor = if (selected) M3ExpressiveTokens.AccentTertiary else M3ExpressiveTokens.SurfaceContainerLow.copy(alpha = 0.40f),
                    contentColor = if (selected) M3ExpressiveTokens.SurfaceBase else FaserfDarkColors.Text,
                    focusedContainerColor = FaserfTvTokens.FocusFill, focusedContentColor = FaserfTvTokens.FocusInverseText,
                ),
                border = ClickableSurfaceDefaults.border(
                    border = Border(BorderStroke(1.dp, if (selected) M3ExpressiveTokens.AccentTertiary else M3ExpressiveTokens.GlassHairline), shape = RoundedCornerShape(999.dp)),
                    focusedBorder = Border(BorderStroke(FaserfTvTokens.FocusBorderDp.dp, Color.White), shape = RoundedCornerShape(999.dp)),
                ),
            ) {
                Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(13.dp))
                    Text(if (selected && isGenerating) "$mood…" else mood, fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
internal fun PairMediaHubBanner(catalogError: String, onOpenQrLogin: () -> Unit, onRetry: () -> Unit) {
    val isAuthError = catalogError.contains("401")
    val tint = if (isAuthError) M3ExpressiveTokens.AccentWarning else M3ExpressiveTokens.AccentDanger
    val bg = if (isAuthError) M3ExpressiveTokens.AccentWarning.copy(alpha = 0.15f) else M3ExpressiveTokens.AccentDanger.copy(alpha = 0.15f)
    val msg = if (isAuthError) "Pair Media Hub — AI picks remain active below" else catalogError
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(bg)
            .border(1.dp, tint.copy(alpha = 0.42f), RoundedCornerShape(12.dp)).padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically,
    ) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isAuthError) Icon(Icons.Default.QrCode2, contentDescription = null, tint = tint, modifier = Modifier.size(16.dp))
            Text(msg, color = tint, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (isAuthError) ActionChip("Pair QR", selected = true, onClick = onOpenQrLogin)
            ActionChip("Retry", onClick = onRetry)
        }
    }
}

@Composable
private fun RecShelfHeader(title: String, badge: String, count: Int) {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (badge.isNotBlank()) {
            Text(
                badge.uppercase(), color = FaserfDarkColors.Info, fontSize = 9.5.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.background(M3ExpressiveTokens.AccentPrimary.copy(alpha = 0.20f), RoundedCornerShape(999.dp)).padding(horizontal = 7.dp, vertical = 2.dp),
            )
        }
        Text("$count", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 11.sp)
    }
}

@Composable
private fun TrackShelfRow(
    tracks: List<PlaybackTrack>,
    keyBuilder: (Int, PlaybackTrack) -> Any,
    focusRequester: FocusRequester?,
    onPlay: (PlaybackTrack) -> Unit,
) {
    val rowState = rememberLazyListState()
    val focusIdx by remember(rowState) { derivedStateOf { rowState.firstVisibleFocusIndex() } }
    LazyRow(state = rowState, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(tracks, key = keyBuilder) { idx, t ->
            val mod = if (focusRequester != null && idx == focusIdx) Modifier.focusRequester(focusRequester) else Modifier
            TrackCard(t, mod) { onPlay(t) }
        }
    }
}

@Composable
private fun RecShelfRow(
    items: List<MusicRecItem>,
    shelfId: String,
    focusRequester: FocusRequester?,
    onRecFocused: (MusicRecItem) -> Unit,
    onPlayRec: (MusicRecItem) -> Unit,
) {
    val rowState = rememberLazyListState()
    val focusIdx by remember(rowState) { derivedStateOf { rowState.firstVisibleFocusIndex() } }
    LazyRow(state = rowState, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        itemsIndexed(items, key = { _, it -> "${shelfId}_${it.id}" }) { idx, rec ->
            val mod = if (focusRequester != null && idx == focusIdx) Modifier.focusRequester(focusRequester) else Modifier
            MusicRecCard(rec, mod, onFocused = { onRecFocused(rec) }, onClick = { onPlayRec(rec) })
        }
    }
}

@Composable
internal fun ShelvesAndLibrarySection(
    ui: NativePlayerUiState,
    isLibrary: Boolean,
    onRetry: () -> Unit,
    onOpenQrLogin: () -> Unit = {},
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
    discovery: SmartMusicDiscovery? = null,
    aiPlaylistShelf: MusicRecShelf? = null,
    activeMood: String = "",
    isGeneratingMood: Boolean = false,
    onSelectMood: (String) -> Unit = {},
    onRecFocused: (MusicRecItem) -> Unit = {},
    onPlayRec: (MusicRecItem) -> Unit = {},
    bannerContent: (@Composable () -> Unit)? = null,
    heroContent: (@Composable (FocusRequester?) -> Unit)? = null,
    bodyFocusRequester: FocusRequester? = null,
) {
    val filteredServerTracks = ui.serverMusic.tracks.filter { ui.activeProviderFilter.matchesTrack(it) }
    val listState = rememberLazyListState()
    val nonFocusableKeys = remember {
        setOf("music_banner", "lib_banner", "pair_banner", "lib_err", "lib_hdr", "lib_empty", "srv_hdr", "loc_hdr", "empty_state")
    }
    val firstVisibleKey by remember(listState) {
        derivedStateOf {
            val focusable = listState.layoutInfo.visibleItemsInfo.filter { it.key !in nonFocusableKeys }
            (focusable.firstOrNull { it.offset >= 0 }
                ?: focusable.firstOrNull { it.offset + it.size > 48 }
                ?: focusable.firstOrNull())?.key
        }
    }
    if (isLibrary) {
        val filteredLibrary = ui.libraryTracks.filter { ui.activeProviderFilter.matchesTrack(it) }
        LazyColumn(
            state = listState,
            verticalArrangement = Arrangement.spacedBy(14.dp),
            contentPadding = PaddingValues(top = 8.dp, bottom = 110.dp),
        ) {
            if (bannerContent != null) item(key = "lib_banner") { bannerContent() }
            if (ui.catalogError.isNotBlank()) item(key = "lib_err") { PairMediaHubBanner(ui.catalogError, onOpenQrLogin, onRetry) }
            item(key = "lib_hdr") { Text("Library · ${ui.activeProviderFilter.label}", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
            if (filteredLibrary.isEmpty()) {
                item(key = "lib_empty") {
                    val hasFallbackTracks = filteredServerTracks.isNotEmpty() || ui.localTracks.isNotEmpty()
                    if (ui.isLoadingCatalog) {
                        de.faserf.designsystem.glass.SkeletonMediaRow(titleWidth = 0.dp, count = 5, cardWidth = 176.dp, aspectRatio = 1f)
                    } else if (!hasFallbackTracks) {
                        Text("No tracks loaded for ${ui.activeProviderFilter.label} yet.", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
                    }
                }
            } else {
                item(key = "lib_row") {
                    TrackShelfRow(
                        tracks = filteredLibrary,
                        keyBuilder = { i, t -> "lib_${i}_${t.source}_${t.id}" },
                        focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == "lib_row" },
                        onPlay = { t -> onPlay(t, filteredLibrary) },
                    )
                }
            }
            if (filteredServerTracks.isNotEmpty()) {
                item(key = "srv_hdr") { Text("${ui.serverMusic.serverName.ifBlank { "Jellyfin" }} Music", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                item(key = "srv_row") {
                    TrackShelfRow(
                        tracks = filteredServerTracks,
                        keyBuilder = { i, t -> "srv_${i}_${t.id}" },
                        focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == "srv_row" },
                        onPlay = { t -> onPlay(t, filteredServerTracks) },
                    )
                }
            }
            if (ui.localTracks.isNotEmpty()) {
                item(key = "loc_hdr") { Text(stringResource(R.string.mediahub_local_offline_audio), color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold) }
                item(key = "loc_row") {
                    val locals = ui.localTracks.map { loc -> PlaybackTrack(id = loc.id, uri = loc.uri, title = loc.title, artist = loc.artist, album = "Local Audio", durationMs = loc.durationMs, source = "local") }
                    TrackShelfRow(
                        tracks = locals,
                        keyBuilder = { i, t -> "loc_${i}_${t.id}" },
                        focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == "loc_row" },
                        onPlay = { t -> onPlay(t, locals) },
                    )
                }
            }
        }
        return
    }

    LazyColumn(state = listState, verticalArrangement = Arrangement.spacedBy(14.dp), contentPadding = PaddingValues(top = 12.dp, bottom = 110.dp)) {
        if (bannerContent != null) item(key = "music_banner") { bannerContent() }
        if (heroContent != null) {
            item(key = "music_hero") {
                heroContent(bodyFocusRequester?.takeIf { firstVisibleKey == "music_hero" })
            }
        }
        if (ui.catalogError.isNotBlank()) item(key = "pair_banner") { PairMediaHubBanner(ui.catalogError, onOpenQrLogin, onRetry) }
        item(key = "mood_chips") {
            MoodChipRow(
                activeMood,
                isGeneratingMood,
                onSelectMood,
                firstChipFocusRequester = if (bodyFocusRequester != null && firstVisibleKey == "mood_chips") bodyFocusRequester else null,
            )
        }
        if (aiPlaylistShelf != null && aiPlaylistShelf.items.isNotEmpty()) {
            val shelfKey = "ai_mix_${aiPlaylistShelf.id}"
            item(key = shelfKey) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecShelfHeader(aiPlaylistShelf.title, aiPlaylistShelf.badge, aiPlaylistShelf.items.size)
                    RecShelfRow(
                        items = aiPlaylistShelf.items,
                        shelfId = aiPlaylistShelf.id,
                        focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == shelfKey },
                        onRecFocused = onRecFocused,
                        onPlayRec = onPlayRec,
                    )
                }
            }
        }
        val recShelves = discovery?.shelves.orEmpty().filter { it.items.isNotEmpty() }
        items(recShelves, key = { "rec_${it.id}" }) { shelf ->
            val shelfKey = "rec_${shelf.id}"
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecShelfHeader(shelf.title, shelf.badge, shelf.items.size)
                RecShelfRow(
                    items = shelf.items,
                    shelfId = shelf.id,
                    focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == shelfKey },
                    onRecFocused = onRecFocused,
                    onPlayRec = onPlayRec,
                )
            }
        }
        val filteredProviderShelves = ui.providerShelves.mapNotNull { shelf ->
            val items = shelf.items.map { it.toPlaybackTrack() }.filter { ui.activeProviderFilter.matchesTrack(it) }
            if (items.isEmpty()) null else shelf.id to (shelf.title to items)
        }
        items(filteredProviderShelves, key = { "multi_${it.first}" }) { (id, titleAndItems) ->
            val shelfKey = "multi_$id"
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecShelfHeader(titleAndItems.first, ui.activeProviderFilter.shortLabel, titleAndItems.second.size)
                TrackShelfRow(
                    tracks = titleAndItems.second,
                    keyBuilder = { _, it -> "${it.source}_${it.id}" },
                    focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == shelfKey },
                    onPlay = { t -> onPlay(t, titleAndItems.second) },
                )
            }
        }
        val filteredHomeShelves = ui.homeShelves.mapNotNull { shelf ->
            val items = shelf.items.filter { ui.activeProviderFilter.matchesTrack(it) }
            if (items.isEmpty()) null else shelf.copy(items = items)
        }
        items(filteredHomeShelves, key = { "hub_${it.id}" }) { shelf ->
            val shelfKey = "hub_${shelf.id}"
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                RecShelfHeader(shelf.title, "Media Hub", shelf.items.size)
                TrackShelfRow(
                    tracks = shelf.items,
                    keyBuilder = { _, it -> "${shelf.id}_${it.id}" },
                    focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == shelfKey },
                    onPlay = { t -> onPlay(t, shelf.items) },
                )
            }
        }
        if (filteredServerTracks.isNotEmpty()) {
            item(key = "server_music_rail") {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    RecShelfHeader("${ui.serverMusic.serverName.ifBlank { "Jellyfin" }} Music", "Direct", filteredServerTracks.size)
                    TrackShelfRow(
                        tracks = filteredServerTracks,
                        keyBuilder = { i, t -> "srv_home_${i}_${t.id}" },
                        focusRequester = bodyFocusRequester?.takeIf { firstVisibleKey == "server_music_rail" },
                        onPlay = { t -> onPlay(t, filteredServerTracks) },
                    )
                }
            }
        }
        if (recShelves.isEmpty() && aiPlaylistShelf == null && filteredHomeShelves.isEmpty() && filteredProviderShelves.isEmpty() && filteredServerTracks.isEmpty()) {
            item(key = "empty_state") {
                if (ui.isLoadingCatalog) {
                    de.faserf.designsystem.glass.SkeletonMediaRow(titleWidth = 180.dp, count = 5, cardWidth = 190.dp, aspectRatio = 1f)
                } else {
                    Text(stringResource(R.string.media_no_music_shelves), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
internal fun SearchSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    entryFocusRequester: FocusRequester? = null,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var inputFocused by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(340.dp).clip(RoundedCornerShape(12.dp))
                    .background(M3ExpressiveTokens.SurfaceContainer.copy(alpha = 0.60f))
                    .border(if (inputFocused) 2.dp else 1.dp, if (inputFocused) M3ExpressiveTokens.AccentPrimary else Color.White.copy(alpha = 0.16f), RoundedCornerShape(12.dp))
                    .padding(horizontal = 14.dp, vertical = 10.dp),
            ) {
                if (query.isEmpty()) Text(stringResource(R.string.media_search_music_placeholder), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 14.sp)
                BasicTextField(
                    value = query, onValueChange = { query = it }, singleLine = true,
                    textStyle = TextStyle(color = Color.White, fontSize = 14.sp),
                    cursorBrush = SolidColor(M3ExpressiveTokens.AccentPrimary),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = androidx.compose.ui.text.input.ImeAction.Search),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onSearch = { controller.searchCatalog(query, ui.activeProviderFilter) }),
                    modifier = Modifier.fillMaxWidth()
                        .then(if (entryFocusRequester != null) Modifier.focusRequester(entryFocusRequester) else Modifier)
                        .onFocusChanged { inputFocused = it.isFocused },
                )
            }
            ActionChip("Search") { controller.searchCatalog(query, ui.activeProviderFilter) }
            ActionChip("Lo-Fi") { query = "lofi"; controller.searchCatalog(query, ui.activeProviderFilter) }
            ActionChip("Synthwave") { query = "synthwave"; controller.searchCatalog(query, ui.activeProviderFilter) }
        }
        if (ui.catalogError.isNotBlank()) {
            Text(ui.catalogError, color = M3ExpressiveTokens.AccentDanger, fontSize = 13.sp, maxLines = 2)
        } else if (ui.isLoadingCatalog) {
            Text(stringResource(R.string.media_searching), color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
        } else if (ui.searchResults.isEmpty()) {
            Text(if (query.isBlank()) "Enter a query or pick a preset chip above." else "No results for \"$query\".", color = M3ExpressiveTokens.OnSurfaceSubtle, fontSize = 13.sp)
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(ui.searchResults.mapIndexed { i, t -> i to t }, key = { (i, t) -> "srch_${i}_${t.source}_${t.id}" }) { (_, t) ->
                    TrackCard(t) { onPlay(t, ui.searchResults) }
                }
            }
        }
    }
}

@Composable
internal fun RadioTvSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    entryFocusRequester: FocusRequester? = null,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Live Radio (HTTPS • ${radioTracks.size})", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (radioTracks.isEmpty()) {
            ActionChip(
                "Load Stations",
                modifier = if (entryFocusRequester != null) Modifier.focusRequester(entryFocusRequester) else Modifier,
            ) { controller.refreshRadioTop() }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                itemsIndexed(radioTracks, key = { _, it -> it.id }) { idx, t ->
                    TrackCard(t, if (idx == 0 && entryFocusRequester != null) Modifier.focusRequester(entryFocusRequester) else Modifier) { onPlay(t, radioTracks) }
                }
            }
        }
    }
}

@Composable
internal fun LocalTvSection(
    ui: NativePlayerUiState,
    controller: FaserfPlaybackController,
    onPlay: (PlaybackTrack, List<PlaybackTrack>) -> Unit,
) {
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Local Audio (${localTracks.size})", color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (localTracks.isEmpty()) {
            ActionChip("Scan Local Audio") { controller.refreshLocalAudio() }
        } else {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                items(localTracks, key = { it.id }) { t -> TrackCard(t) { onPlay(t, localTracks) } }
            }
        }
    }
}
