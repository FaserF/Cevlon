// SPDX-License-Identifier: MIT
package de.faserf.integrations.dbf

import de.faserf.integration.transit.NearbyTransitStation
import de.faserf.transit.DbfTransitClient
import de.faserf.transit.TransitStationBoard
import okhttp3.OkHttpClient

/**
 * Android integration wrapper delegating to centralized `de.faserf.transit.DbfTransitClient`.
 * Strictly requires a configured self-hosted DBF base URL (no silent public fallback).
 */
class DbfApiClient(
    private val baseUrlProvider: () -> String,
    private val dataSourceProvider: () -> String = { DbfTransitClient.DATA_SOURCE_AUTO },
    client: OkHttpClient? = null,
) {
    private val delegate: DbfTransitClient = if (client != null) {
        DbfTransitClient(baseUrlProvider, dataSourceProvider, client)
    } else {
        DbfTransitClient(baseUrlProvider, dataSourceProvider)
    }

    fun normalizedBaseUrl(): String = delegate.normalizedBaseUrl()

    fun isConfigured(): Boolean = delegate.isConfigured()

    suspend fun fetchDepartures(
        station: String,
        limit: Int = 12,
        dataSource: String = dataSourceProvider(),
    ): Result<DbfStationBoard> = delegate.fetchDepartures(station, limit, dataSource).map { it.toLegacyBoard() }

    suspend fun fetchNearbyStations(
        lat: Double,
        lon: Double,
        defaultWalkMinutes: Int = 5,
    ): Result<List<NearbyTransitStation>> = delegate.fetchNearbyStations(lat, lon, defaultWalkMinutes).map { list ->
        list.map {
            NearbyTransitStation(
                name = it.name,
                evaId = it.ds100.ifBlank { it.evaId },
                latitude = it.latitude,
                longitude = it.longitude,
                distanceMeters = it.distanceMeters,
                walkMinutes = it.walkMinutes,
            )
        }
    }

    companion object {
        internal fun parseBoard(station: String, json: String, limit: Int = 12): DbfStationBoard =
            de.faserf.transit.TransitDepartureFormatter.parseDbfJson(station, json, limit).toLegacyBoard()

        private fun TransitStationBoard.toLegacyBoard(): DbfStationBoard = DbfStationBoard(
            station = station,
            departures = departures.map { dep ->
                DbfDeparture(
                    train = dep.train,
                    destination = dep.destination,
                    platform = dep.platform,
                    scheduledDeparture = dep.scheduledDeparture,
                    scheduledArrival = dep.scheduledArrival,
                    delayDepartureMinutes = dep.delayDepartureMinutes,
                    delayArrivalMinutes = dep.delayArrivalMinutes,
                    isCancelled = dep.isCancelled,
                    messages = dep.messages,
                    scheduledPlatform = dep.scheduledPlatform,
                    minutesUntilDeparture = dep.minutesUntilDeparture,
                    via = dep.via,
                    occupancy = dep.occupancy,
                )
            },
            fetchedAtMs = fetchedAtMs,
        )
    }
}
