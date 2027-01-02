// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.transit

import androidx.compose.ui.res.stringResource
import app.flick.tv.R
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.DirectionsWalk
import androidx.compose.material.icons.rounded.MyLocation
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Route
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material.icons.rounded.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import de.faserf.common.EcosystemConfigStore
import de.faserf.transit.TransitMapsDeepLink
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * Unified DB Navigator-style **Transit** Virtual App consolidating DBF (live boards & GPS nearby)
 * and Bahn-Vorhersage (A→B routing & ML transfer reliability) with zero manual provider selection.
 */
@Composable
fun TransitVirtualAppScreen(
    configStore: EcosystemConfigStore,
    isTv: Boolean,
    initialTab: String? = null,
    initialStation: String? = null,
    initialFrom: String? = null,
    initialTo: String? = null,
    onBack: () -> Unit,
    onOpenPluginSettings: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val controller = remember(context, configStore) { TransitVirtualAppController(context, configStore) }
    val state by controller.state.collectAsState()
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val german = remember(configuration) {
        configuration.locales[0]?.language?.startsWith("de", ignoreCase = true) == true
    }

    LaunchedEffect(initialTab, initialStation, initialFrom, initialTo) {
        controller.refreshCapabilitiesAndFavorites()
        if (!initialTab.isNullOrBlank()) controller.selectTab(TransitTab.fromId(initialTab))
        if (!initialFrom.isNullOrBlank()) controller.setStartStation(initialFrom)
        if (!initialTo.isNullOrBlank()) controller.setDestinationStation(initialTo)
        if (!initialStation.isNullOrBlank()) {
            controller.selectTab(TransitTab.LIVE_BOARD)
            controller.loadLiveBoard(initialStation)
        } else {
            controller.detectNearestAndLoad()
        }
        if (!initialFrom.isNullOrBlank() && !initialTo.isNullOrBlank()) {
            controller.searchJourneys()
        }
    }

    val navItems = listOf(
        Triple(TransitTab.CONNECTIONS, if (german) "Verbindungen" else "Connections", Icons.Rounded.Route),
        Triple(TransitTab.LIVE_BOARD, if (german) "Live-Tafel" else "Live Board", Icons.Rounded.Schedule),
        Triple(TransitTab.FAVORITES, if (german) "Favoriten" else "Favorites", Icons.Rounded.Star),
    )

    Scaffold(
        containerColor = Color(0xFF0A0F1A),
        bottomBar = {
            if (!isTv) {
                NavigationBar(containerColor = Color(0xFF0F172A)) {
                    navItems.forEach { (tab, label, icon) ->
                        NavigationBarItem(
                            selected = state.activeTab == tab,
                            onClick = { controller.selectTab(tab) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Row(modifier = Modifier.fillMaxSize().padding(padding)) {
            if (isTv) {
                NavigationRail(containerColor = Color(0xFF0F172A), modifier = Modifier.fillMaxHeight()) {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = Color.White)
                    }
                    Spacer(Modifier.height(12.dp))
                    navItems.forEach { (tab, label, icon) ->
                        NavigationRailItem(
                            selected = state.activeTab == tab,
                            onClick = { controller.selectTab(tab) },
                            icon = { Icon(icon, contentDescription = label) },
                            label = { Text(label) },
                        )
                    }
                }
            }
            Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (!isTv) {
                        IconButton(onClick = onBack) {
                            Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = Color.White)
                        }
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(if (german) "ÖPNV & Bahn" else "Transit", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                        state.nearestStation?.let { nearest ->
                            Text(
                                text = "${nearest.name} · ${nearest.distanceMeters}m (${nearest.walkMinutes} min)",
                                color = Color(0xFF34D399),
                                fontSize = 11.sp,
                            )
                        }
                    }
                    IconButton(onClick = { scope.launch { controller.detectNearestAndLoad() } }) {
                        Icon(Icons.Rounded.MyLocation, contentDescription = "GPS", tint = Color(0xFF38BDF8))
                    }
                    IconButton(onClick = { onOpenPluginSettings("dbf-transit") }) {
                        Icon(Icons.Rounded.Settings, contentDescription = "Settings", tint = Color(0xFF94A3B8))
                    }
                }

                if (!state.capabilities.isConfigured) {
                    TransitSetupCard(german = german, onOpenPluginSettings = onOpenPluginSettings)
                } else {
                    when (state.activeTab) {
                        TransitTab.CONNECTIONS -> ConnectionsTabContent(
                            state = state,
                            german = german,
                            controller = controller,
                            onOpenUrl = onOpenUrl,
                            onOpenPluginSettings = onOpenPluginSettings,
                            onSearch = { scope.launch { controller.searchJourneys() } },
                        )
                        TransitTab.LIVE_BOARD -> LiveBoardTabContent(
                            state = state,
                            german = german,
                            controller = controller,
                            onOpenUrl = onOpenUrl,
                            onRefresh = { scope.launch { controller.loadLiveBoard(state.activeStation) } },
                        )
                        TransitTab.FAVORITES -> FavoritesTabContent(
                            state = state,
                            german = german,
                            onSelectStation = { name ->
                                controller.selectTab(TransitTab.LIVE_BOARD)
                                scope.launch { controller.loadLiveBoard(name) }
                            },
                            onPlanFrom = { name ->
                                controller.setStartStation(name)
                                controller.selectTab(TransitTab.CONNECTIONS)
                            },
                            onRemoveFavorite = { controller.toggleFavoriteStation(it) },
                            onOpenUrl = onOpenUrl,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun TransitSetupCard(german: Boolean, onOpenPluginSettings: (String) -> Unit) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(20.dp)
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xFF131B2E))
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = if (german) "Selbstgehostete Server einrichten" else "Configure self-hosted servers",
            color = Color.White,
            fontSize = 18.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = if (german) {
                "Aus Rücksicht auf öffentliche Server ist kein Standard-Server hinterlegt. Hinterlege deinen eigenen DBF-Server (Live-Tafeln & GPS) und/oder Bahn-Vorhersage-Server (A→B-Verbindungen & Prognosen)."
            } else {
                "No public fallback server is enabled by default. Configure your own DBF server (live boards & GPS) and/or Bahn-Vorhersage server (A→B planning & ML scores)."
            },
            color = Color(0xFFCBD5E1),
            fontSize = 13.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = { onOpenPluginSettings("dbf-transit") },
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
            ) {
                Text(stringResource(R.string.transit_dbf_transit))
            }
            OutlinedButton(onClick = { onOpenPluginSettings("bahnvorhersage") }) {
                Text(stringResource(R.string.transit_bahn_vorhersage), color = Color(0xFF38BDF8))
            }
        }
    }
}

@Composable
private fun ConnectionsTabContent(
    state: TransitUiState,
    german: Boolean,
    controller: TransitVirtualAppController,
    onOpenUrl: (String) -> Unit,
    onOpenPluginSettings: (String) -> Unit,
    onSearch: () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color(0xFF131B2E))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = state.startStation,
                            onValueChange = controller::setStartStation,
                            label = { Text(if (german) "Start" else "From") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = state.destinationStation,
                            onValueChange = controller::setDestinationStation,
                            label = { Text(if (german) "Ziel" else "To") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    IconButton(onClick = controller::swapStations) {
                        Icon(Icons.Rounded.SwapVert, contentDescription = "Swap", tint = Color(0xFF38BDF8))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = state.onlyRegional,
                        onClick = controller::toggleOnlyRegional,
                        label = { Text(if (german) "Nahverkehr" else "Regional") },
                    )
                    FilterChip(
                        selected = state.bikeCarriage,
                        onClick = controller::toggleBike,
                        label = { Text(if (german) "Fahrrad" else "Bike") },
                    )
                    FilterChip(
                        selected = state.searchForArrival,
                        onClick = controller::toggleArriveBy,
                        label = { Text(if (german) "Ankunft" else "Arrive by") },
                    )
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onSearch,
                        enabled = state.startStation.isNotBlank() && state.destinationStation.isNotBlank() && !state.isLoadingJourneys,
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                        modifier = Modifier.weight(1f),
                    ) {
                        Text(if (german) "Verbindungen suchen" else "Search connections")
                    }
                    if (state.startStation.isNotBlank() && state.destinationStation.isNotBlank()) {
                        OutlinedButton(
                            onClick = {
                                onOpenUrl(TransitMapsDeepLink.transitRouteUrl(state.startStation, state.destinationStation, arriveBy = state.searchForArrival))
                            },
                        ) {
                            Text(stringResource(R.string.transit_maps), color = Color(0xFF38BDF8))
                        }
                    }
                }
            }
        }
        if (!state.capabilities.hasJourneyPlanning) {
            item {
                OutlinedButton(onClick = { onOpenPluginSettings("bahnvorhersage") }, modifier = Modifier.fillMaxWidth()) {
                    Text(if (german) "Bahn-Vorhersage für A→B-Suche einrichten" else "Configure Bahn-Vorhersage for A→B routing")
                }
            }
        }
        if (state.isLoadingJourneys) {
            item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        }
        state.journeyError?.let { err ->
            item { Text(err, color = Color(0xFFF87171), fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
        }
        items(state.journeys.withIndex().toList(), key = { (i, j) -> "j_${i}_${j.hashCode()}" }) { (_, journey) ->
            TransitJourneyCard(journey = journey, german = german, arriveBy = state.searchForArrival, onOpenUrl = onOpenUrl)
        }
    }
}

@Composable
private fun LiveBoardTabContent(
    state: TransitUiState,
    german: Boolean,
    controller: TransitVirtualAppController,
    onOpenUrl: (String) -> Unit,
    onRefresh: () -> Unit,
) {
    val context = LocalContext.current
    androidx.compose.runtime.LaunchedEffect(context) { app.flick.tv.home.TransitLiveUpdateStore.init(context) }
    val pinnedTrip by app.flick.tv.home.TransitLiveUpdateStore.pinnedTrip.collectAsState()
    val walkMinutes = controller.activeWalkMinutesFor(state.activeStation)
    val isFav = state.favorites.any { it.name.equals(state.activeStation, ignoreCase = true) }
    val departures = state.liveBoard?.departures.orEmpty()

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color(0xFF131B2E)).padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = state.activeStation.ifBlank { if (german) "Bahnhof wählen" else "Choose station" },
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (german) "Gehzeit: $walkMinutes min" else "Walk time: $walkMinutes min",
                        color = Color(0xFF94A3B8),
                        fontSize = 12.sp,
                    )
                }
                if (state.activeStation.isNotBlank()) {
                    IconButton(onClick = {
                        val url = state.nearestStation?.takeIf { it.name.equals(state.activeStation, true) }
                            ?.let(TransitMapsDeepLink::walkToStationUrl)
                            ?: TransitMapsDeepLink.walkToStationUrl(state.activeStation)
                        onOpenUrl(url)
                    }) {
                        Icon(Icons.Rounded.DirectionsWalk, contentDescription = "Walk in Maps", tint = Color(0xFF34D399))
                    }
                    IconButton(onClick = { controller.toggleFavoriteStation(state.activeStation, walkMinutes) }) {
                        Icon(if (isFav) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder, null, tint = Color(0xFFFBBF24))
                    }
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh", tint = Color(0xFF38BDF8))
                }
            }
        }
        if (state.isLoadingBoard) {
            item { Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() } }
        }
        state.boardError?.let { err ->
            item { Text(err, color = Color(0xFFF87171), fontSize = 13.sp) }
        }
        items(departures.withIndex().toList(), key = { (i, d) -> "dep_${i}_${d.train}_${d.scheduledDeparture}" }) { (_, dep) ->
            val tracked = app.flick.tv.home.TransitLiveUpdatePolicy.matchesPinnedTrip(
                pinnedTrip, state.activeStation, dep.train, dep.destination, dep.scheduledDeparture,
            )
            LiveDepartureRow(
                station = state.activeStation, dep = dep, walkMinutes = walkMinutes,
                german = german, onOpenUrl = onOpenUrl, isTracked = tracked,
                onToggleTrack = { app.flick.tv.home.TransitLiveUpdateStore.toggleTrackedFromUi(context, state.activeStation, dep, walkMinutes, german) },
            )
        }
    }
}

@Composable
private fun FavoritesTabContent(
    state: TransitUiState,
    german: Boolean,
    onSelectStation: (String) -> Unit,
    onPlanFrom: (String) -> Unit,
    onRemoveFavorite: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (state.favorites.isEmpty()) {
            item {
                Text(
                    text = if (german) "Noch keine Favoriten gespeichert. Tippe in der Live-Tafel auf das Lesezeichen." else "No favorites pinned yet. Tap the bookmark icon on Live Board.",
                    color = Color(0xFF94A3B8),
                    fontSize = 13.sp,
                )
            }
        }
        items(state.favorites.withIndex().toList(), key = { (i, e) -> "fav_${i}_${e.name}" }) { (_, entry) ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF131B2E))
                    .clickable { onSelectStation(entry.name) }
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(entry.name, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("${entry.walkMinutes} min walk", color = Color(0xFF94A3B8), fontSize = 12.sp)
                }
                IconButton(onClick = { onOpenUrl(TransitMapsDeepLink.walkToStationUrl(entry.name)) }) {
                    Icon(Icons.Rounded.DirectionsWalk, null, tint = Color(0xFF34D399))
                }
                OutlinedButton(onClick = { onPlanFrom(entry.name) }) {
                    Text(if (german) "Route" else "Plan", fontSize = 12.sp)
                }
                IconButton(onClick = { onRemoveFavorite(entry.name) }) {
                    Icon(Icons.Rounded.Bookmark, null, tint = Color(0xFFFBBF24))
                }
            }
        }
    }
}
