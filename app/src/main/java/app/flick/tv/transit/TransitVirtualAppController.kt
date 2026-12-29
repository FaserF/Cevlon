// SPDX-License-Identifier: GPL-3.0-only
package app.flick.tv.transit

import android.annotation.SuppressLint
import android.content.Context
import android.location.Location
import android.location.LocationManager
import de.faserf.common.EcosystemConfigStore
import de.faserf.integrations.dbf.UnifiedTransitProviderFactory
import de.faserf.transit.NearbyTransitStation
import de.faserf.transit.TransitCapabilities
import de.faserf.transit.TransitConnectionQuery
import de.faserf.transit.TransitJourney
import de.faserf.transit.TransitLocationResolver
import de.faserf.transit.TransitStationBoard
import de.faserf.transit.TransitStationEntry
import de.faserf.transit.UnifiedTransitRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

enum class TransitTab(val id: String) {
    CONNECTIONS("connections"),
    LIVE_BOARD("live"),
    FAVORITES("favorites"),
    ;

    companion object {
        fun fromId(raw: String?): TransitTab = when (raw?.trim()?.lowercase()) {
            "live", "board", "departures", "nearby" -> LIVE_BOARD
            "favorites", "favs", "stations" -> FAVORITES
            else -> CONNECTIONS
        }
    }
}

data class TransitUiState(
    val activeTab: TransitTab = TransitTab.CONNECTIONS,
    val capabilities: TransitCapabilities = TransitCapabilities(hasDbf = false, hasBahnvorhersage = false),
    val startStation: String = "",
    val destinationStation: String = "",
    val onlyRegional: Boolean = false,
    val bikeCarriage: Boolean = false,
    val searchForArrival: Boolean = false,
    val customDateTimeBerlin: String = "",
    val activeStation: String = "",
    val nearestStation: NearbyTransitStation? = null,
    val nearbyStations: List<NearbyTransitStation> = emptyList(),
    val favorites: List<TransitStationEntry> = emptyList(),
    val defaultWalkMinutes: Int = 5,
    val liveBoard: TransitStationBoard? = null,
    val journeys: List<TransitJourney> = emptyList(),
    val suggestions: List<NearbyTransitStation> = emptyList(),
    val isLoadingBoard: Boolean = false,
    val isLoadingJourneys: Boolean = false,
    val isLocating: Boolean = false,
    val boardError: String? = null,
    val journeyError: String? = null,
    val userLat: Double? = null,
    val userLon: Double? = null,
    val lastUpdatedMs: Long = 0L,
)

/**
 * State controller backing the unified **Transit** Virtual App (DBF + Bahn-Vorhersage consolidated).
 */
class TransitVirtualAppController(
    private val context: Context,
    private val configStore: EcosystemConfigStore,
) {
    private val repository: UnifiedTransitRepository = UnifiedTransitProviderFactory.build(configStore)
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<TransitUiState> = _state.asStateFlow()

    private fun initialState(): TransitUiState {
        val cfg = configStore.current
        val favs = TransitLocationResolver.parseStationConfigs(cfg.dbfFavoriteStations, cfg.dbfWalkTimeMinutes)
        return TransitUiState(
            capabilities = repository.capabilities(),
            favorites = favs,
            activeStation = favs.firstOrNull()?.name.orEmpty(),
            startStation = favs.firstOrNull()?.name.orEmpty(),
            defaultWalkMinutes = cfg.dbfWalkTimeMinutes.coerceIn(1, 45),
        )
    }

    fun refreshCapabilitiesAndFavorites() {
        val cfg = configStore.current
        val favs = TransitLocationResolver.parseStationConfigs(cfg.dbfFavoriteStations, cfg.dbfWalkTimeMinutes)
        _state.update { cur ->
            cur.copy(
                capabilities = repository.capabilities(),
                favorites = favs,
                defaultWalkMinutes = cfg.dbfWalkTimeMinutes.coerceIn(1, 45),
                activeStation = cur.activeStation.ifBlank { favs.firstOrNull()?.name.orEmpty() },
                startStation = cur.startStation.ifBlank { favs.firstOrNull()?.name.orEmpty() },
            )
        }
    }

    fun selectTab(tab: TransitTab) {
        _state.update { it.copy(activeTab = tab) }
    }

    fun setStartStation(value: String) {
        _state.update { it.copy(startStation = value) }
    }

    fun setDestinationStation(value: String) {
        _state.update { it.copy(destinationStation = value) }
    }

    fun swapStations() {
        _state.update { it.copy(startStation = it.destinationStation, destinationStation = it.startStation) }
    }

    fun toggleOnlyRegional() = _state.update { it.copy(onlyRegional = !it.onlyRegional) }
    fun toggleBike() = _state.update { it.copy(bikeCarriage = !it.bikeCarriage) }
    fun toggleArriveBy() = _state.update { it.copy(searchForArrival = !it.searchForArrival) }

    fun setCustomDateTime(value: String) {
        _state.update { it.copy(customDateTimeBerlin = value) }
    }

    fun clearSuggestions() {
        _state.update { it.copy(suggestions = emptyList()) }
    }

    suspend fun searchStationSuggestions(query: String) {
        val favNames = _state.value.favorites.map(TransitStationEntry::name)
        val cur = _state.value
        val results = repository.searchStations(
            query = query,
            favorites = favNames,
            lat = cur.userLat,
            lon = cur.userLon,
            limit = 12,
        )
        _state.update { it.copy(suggestions = results) }
    }

    suspend fun detectNearestAndLoad() {
        refreshCapabilitiesAndFavorites()
        val cfg = configStore.current
        if (!cfg.dbfAutoLocationEnabled || !repository.capabilities().hasGeolocation) {
            if (_state.value.activeStation.isNotBlank()) loadLiveBoard(_state.value.activeStation)
            return
        }
        _state.update { it.copy(isLocating = true) }
        val loc = readBestLastKnownLocation()
        if (loc == null) {
            _state.update { it.copy(isLocating = false) }
            if (_state.value.activeStation.isNotBlank()) loadLiveBoard(_state.value.activeStation)
            return
        }
        _state.update { it.copy(userLat = loc.latitude, userLon = loc.longitude) }
        val nearby = repository.fetchNearbyStations(loc.latitude, loc.longitude, cfg.dbfWalkTimeMinutes).getOrNull().orEmpty()
        val nearest = nearby.firstOrNull()
        _state.update { cur ->
            val resolvedStation = nearest?.name ?: cur.activeStation
            cur.copy(
                isLocating = false,
                nearbyStations = nearby,
                nearestStation = nearest,
                activeStation = resolvedStation,
                startStation = cur.startStation.ifBlank { resolvedStation },
            )
        }
        val target = _state.value.activeStation
        if (target.isNotBlank()) loadLiveBoard(target)
    }

    suspend fun loadLiveBoard(station: String) {
        val clean = station.trim()
        if (clean.isEmpty()) return
        refreshCapabilitiesAndFavorites()
        if (!_state.value.capabilities.isConfigured) {
            _state.update { it.copy(activeStation = clean, liveBoard = null, isLoadingBoard = false, boardError = null) }
            return
        }
        _state.update { it.copy(activeStation = clean, isLoadingBoard = true, boardError = null) }
        repository.loadLiveBoard(clean, limit = 16).fold(
            onSuccess = { board ->
                _state.update {
                    it.copy(
                        liveBoard = board,
                        isLoadingBoard = false,
                        boardError = null,
                        lastUpdatedMs = System.currentTimeMillis(),
                    )
                }
            },
            onFailure = { err ->
                _state.update {
                    it.copy(
                        isLoadingBoard = false,
                        boardError = err.message ?: "Live board unavailable",
                    )
                }
            },
        )
    }

    suspend fun searchJourneys() {
        refreshCapabilitiesAndFavorites()
        val cur = _state.value
        val start = cur.startStation.trim()
        val dest = cur.destinationStation.trim()
        if (start.isEmpty() || dest.isEmpty()) return
        if (!cur.capabilities.hasJourneyPlanning) {
            _state.update { it.copy(journeyError = "Configure a self-hosted Bahn-Vorhersage server to plan A→B connections.") }
            return
        }
        val dateStr = cur.customDateTimeBerlin.trim().ifEmpty {
            ZonedDateTime.now(BERLIN_ZONE).format(BERLIN_DATE_FORMATTER)
        }
        _state.update { it.copy(isLoadingJourneys = true, journeyError = null, activeTab = TransitTab.CONNECTIONS) }
        val query = TransitConnectionQuery(
            start = start,
            destination = dest,
            dateTimeBerlin = dateStr,
            searchForArrival = cur.searchForArrival,
            onlyRegional = cur.onlyRegional,
            bike = cur.bikeCarriage,
        )
        repository.planJourneys(query).fold(
            onSuccess = { list ->
                _state.update {
                    it.copy(
                        journeys = list,
                        isLoadingJourneys = false,
                        journeyError = null,
                        lastUpdatedMs = System.currentTimeMillis(),
                    )
                }
            },
            onFailure = { err ->
                _state.update {
                    it.copy(
                        isLoadingJourneys = false,
                        journeyError = err.message ?: "Journey lookup failed",
                    )
                }
            },
        )
    }

    fun toggleFavoriteStation(stationName: String, walkMinutes: Int = _state.value.defaultWalkMinutes) {
        val clean = stationName.trim()
        if (clean.isEmpty()) return
        val current = _state.value.favorites.toMutableList()
        val idx = current.indexOfFirst { it.name.equals(clean, ignoreCase = true) }
        if (idx >= 0) {
            current.removeAt(idx)
        } else {
            current.add(TransitStationEntry(clean, walkMinutes.coerceIn(1, 45)))
        }
        val serialized = current.joinToString(", ") { "${it.name}:${it.walkMinutes}" }
        configStore.update { it.copy(dbfFavoriteStations = serialized) }
        _state.update { it.copy(favorites = current) }
    }

    fun activeWalkMinutesFor(station: String): Int {
        val cur = _state.value
        cur.nearbyStations.firstOrNull { it.name.equals(station, ignoreCase = true) }?.let { return it.walkMinutes }
        cur.favorites.firstOrNull { it.name.equals(station, ignoreCase = true) }?.let { return it.walkMinutes }
        return cur.defaultWalkMinutes
    }

    @SuppressLint("MissingPermission")
    private fun readBestLastKnownLocation(): Location? = runCatching {
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
        providers.mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .maxByOrNull(Location::getTime)
    }.getOrNull()

    companion object {
        private val BERLIN_ZONE: ZoneId = ZoneId.of("Europe/Berlin")
        private val BERLIN_DATE_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm", Locale.ROOT)
    }
}
