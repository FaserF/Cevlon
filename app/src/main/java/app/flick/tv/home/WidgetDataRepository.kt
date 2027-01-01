// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import androidx.compose.runtime.Immutable
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.widgets.WidgetDesignSpec
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.common.widgets.WidgetSnapshotCache
import de.faserf.feature.privatedns.PrivateDnsTileController
import de.faserf.integration.IntegrationId
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integrations.IntegrationsRegistryFactory
import de.faserf.integrations.tailscale.TailscaleMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Immutable
internal data class WidgetBoardState(
    val snapshots: Map<SmartWidgetId, WidgetSnapshot> = emptyMap(),
    val dbfState: DbfWidgetState? = null,
    val isRefreshing: Boolean = false,
    val hasLoadedOnce: Boolean = false,
    val lastRefreshEpochMs: Long = 0L,
    val actionFeedback: String = "",
    val actionFeedbackIsError: Boolean = false,
    val actionFeedbackSeq: Long = 0L,
)

/**
 * Single shared coordinator for all launcher widget surfaces:
 * - Warm-starts instantly from [WidgetSnapshotCache]
 * - Performs single-flight refreshes across OS, connectors, HA, Hermes, Jellyfin, Fleet, Updates & DBF
 * - Executes inline quick actions (DNS cycle, Tailscale toggle, OpenWrt WoL/Guest Wi-Fi, DBF refresh)
 */
internal object WidgetDataRepository {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val refreshMutex = Mutex()
    private val _state = MutableStateFlow(WidgetBoardState())
    val state: StateFlow<WidgetBoardState> = _state.asStateFlow()

    @Volatile
    private var hydratedFromDisk = false

    fun hydrateFromCache(context: Context) {
        if (hydratedFromDisk) return
        hydratedFromDisk = true
        val cached = WidgetSnapshotCache.loadAll(context)
            .entries
            .associate { (k, v) -> SmartWidgetId.fromSnapshotId(k) to v }
        val lastMs = WidgetSnapshotCache.lastRefreshEpochMs(context)
        val ecoCfg = EcosystemConfigStore.get(context).current
        val stationEntry = TransitLocationResolver
            .parseStationConfigs(ecoCfg.dbfFavoriteStations, ecoCfg.dbfWalkTimeMinutes)
            .firstOrNull()
        val cachedDbf = stationEntry?.let { entry ->
            WidgetStructuredPersistence.loadTransit(context, entry.name)?.let { (deps, cachedAtMs) ->
                val upcoming = TransitDepartureTimeHelper.resolveUpcoming(
                    departures = deps,
                    fetchedAtMs = cachedAtMs,
                ).map { it.departure }
                if (upcoming.isEmpty()) {
                    null
                } else {
                    val board = de.faserf.integration.transit.TransitStationBoard(
                        station = entry.name,
                        departures = upcoming,
                        fetchedAtMs = cachedAtMs,
                    )
                    val display = TransitDepartureTimeHelper.selectDisplayDepartures(
                        board = board,
                        walkMinutes = entry.walkMinutes,
                        german = false,
                        maxItems = 4,
                    )
                    if (display.isEmpty()) null else DbfWidgetState(board = board, displayDepartures = display, walkMinutes = entry.walkMinutes)
                }
            }
        }
        if (cached.isNotEmpty() || lastMs > 0L || cachedDbf != null) {
            _state.update {
                it.copy(
                    snapshots = cached,
                    dbfState = cachedDbf ?: it.dbfState,
                    lastRefreshEpochMs = lastMs,
                    hasLoadedOnce = cached.isNotEmpty(),
                )
            }
        }
    }

    suspend fun refresh(context: Context, german: Boolean, force: Boolean = false) {
        val appCtx = context.applicationContext
        hydrateFromCache(appCtx)
        val now = System.currentTimeMillis()
        val age = now - _state.value.lastRefreshEpochMs
        val dbfExpired = _state.value.dbfState?.let { dbf ->
            TransitDepartureTimeHelper.resolveUpcoming(
                departures = dbf.board.departures.ifEmpty { dbf.displayDepartures },
                fetchedAtMs = dbf.board.fetchedAtMs,
                nowMs = now,
            ).isEmpty()
        } == true
        if (!force && !dbfExpired && _state.value.hasLoadedOnce && age < WidgetDesignSpec.AUTO_REFRESH_INTERVAL_MS / 2) {
            return
        }
        refreshMutex.withLock {
            _state.update { it.copy(isRefreshing = true) }
            try {
                val ecoCfg = EcosystemConfigStore.get(appCtx).current
                val freshSnapshots = loadLiveIntegrationSnapshots(appCtx, german, now)
                val cleanedSnapshots = sanitizeWidgetSnapshots(freshSnapshots)
                val stationEntry = TransitLocationResolver
                    .parseStationConfigs(ecoCfg.dbfFavoriteStations, ecoCfg.dbfWalkTimeMinutes)
                    .firstOrNull()
                val station = stationEntry?.name.orEmpty()
                val walkMinutes = stationEntry?.walkMinutes ?: ecoCfg.dbfWalkTimeMinutes
                val baseUrl = ecoCfg.dbfBaseUrl.trim().trimEnd('/')
                val freshDbf = if (station.isNotBlank() && baseUrl.isNotBlank()) {
                    loadDbfWidgetBoard(baseUrl, station, walkMinutes, german, ecoCfg.dbfDataSource)
                } else null

                val merged = LinkedHashMap(_state.value.snapshots)
                merged.putAll(cleanedSnapshots)
                merged.putAll(loadGlanceBaseSnapshots(appCtx, german, merged, now))
                var resolvedNextDbf: DbfWidgetState? = freshDbf
                if (station.isNotBlank()) {
                    val previousDbf = _state.value.dbfState
                    val previousSnap = _state.value.snapshots[SmartWidgetId.DBF_DEPARTURES]
                    val depCount = freshDbf?.displayDepartures?.size ?: 0
                    if (depCount > 0 && freshDbf != null) {
                        WidgetStructuredPersistence.saveTransit(appCtx, station, freshDbf.board.departures.ifEmpty { freshDbf.displayDepartures }, now)
                    }
                    val retainedPrevious = if (depCount == 0 && previousDbf != null) {
                        val upcomingPrev = TransitDepartureTimeHelper.resolveUpcoming(
                            departures = previousDbf.board.departures.ifEmpty { previousDbf.displayDepartures },
                            fetchedAtMs = previousDbf.board.fetchedAtMs,
                            nowMs = now,
                            german = german,
                        )
                        if (upcomingPrev.isEmpty()) {
                            null
                        } else {
                            val liveBoard = previousDbf.board.copy(departures = upcomingPrev.map { it.departure })
                            val liveDisplay = TransitDepartureTimeHelper.selectDisplayDepartures(
                                board = liveBoard,
                                walkMinutes = previousDbf.walkMinutes,
                                german = german,
                                nowMs = now,
                                maxItems = 4,
                            )
                            if (liveDisplay.isEmpty()) null else previousDbf.copy(board = liveBoard, displayDepartures = liveDisplay)
                        }
                    } else {
                        null
                    }
                    resolvedNextDbf = freshDbf ?: retainedPrevious
                    val retainedDeps = resolvedNextDbf?.displayDepartures.orEmpty()
                    val usingCache = depCount == 0 && retainedDeps.isNotEmpty()
                    val errText = if (depCount == 0) {
                        if (german) "Live-Abruf fehlgeschlagen" else "Live fetch failed"
                    } else ""
                    merged[SmartWidgetId.DBF_DEPARTURES] = WidgetSnapshot(
                        id = SmartWidgetId.DBF_DEPARTURES.toSnapshotId(),
                        title = station,
                        headline = retainedDeps.firstOrNull()?.let { "${it.train} → ${it.destination}" }.orEmpty(),
                        subtitle = when {
                            depCount > 0 -> if (german) "$depCount erreichbare Abfahrten" else "$depCount reachable departures"
                            usingCache -> if (german) "Zwischengespeicherte Abfahrten" else "Showing cached departures"
                            else -> if (german) "Keine anstehenden Abfahrten" else "No upcoming departures"
                        },
                        badge = when {
                            depCount > 0 -> "LIVE"
                            usingCache -> if (german) "CACHE" else "CACHED"
                            else -> "OFFLINE"
                        },
                        heroValue = retainedDeps.size.toString(),
                        health = when {
                            depCount > 0 -> de.faserf.common.widgets.WidgetHealth.OK
                            usingCache -> de.faserf.common.widgets.WidgetHealth.WARN
                            else -> de.faserf.common.widgets.WidgetHealth.OFFLINE
                        },
                        updatedAtEpochMs = if (depCount > 0) now else (previousSnap?.updatedAtEpochMs ?: now),
                        isConfigured = true,
                        isStale = usingCache,
                        errorReason = errText,
                        cachedFallback = usingCache,
                        category = SmartWidgetId.DBF_DEPARTURES.category(),
                        defaultSpan = SmartWidgetId.DBF_DEPARTURES.defaultSpanHint(),
                    )
                }

                WidgetSnapshotCache.saveAll(appCtx, merged.mapKeys { it.key.toSnapshotId() }, now)
                app.flick.tv.widgets.glance.updateAllCevlonGlanceWidgets(appCtx)
                val liveUpdatesOn = runCatching {
                    val prefs = app.flick.tv.phone.PhoneLauncherPrefsStore.get(appCtx).state.value
                    prefs.liveUpdatesEnabled && prefs.publishLauncherLiveUpdates
                }.getOrDefault(false)
                TransitLiveUpdateNotifier.update(
                    context = appCtx,
                    enabled = liveUpdatesOn && station.isNotBlank(),
                    dbfState = resolvedNextDbf,
                    german = german,
                )
                _state.update {
                    it.copy(
                        snapshots = merged,
                        dbfState = if (station.isNotBlank()) resolvedNextDbf else (freshDbf ?: it.dbfState),
                        isRefreshing = false,
                        hasLoadedOnce = true,
                        lastRefreshEpochMs = now,
                    )
                }
            } finally {
                _state.update { it.copy(isRefreshing = false) }
            }
        }
    }

    fun requestRefreshAsync(context: Context, german: Boolean, force: Boolean = true) {
        scope.launch { refresh(context, german, force) }
    }

    fun clearFeedback() {
        _state.update { it.copy(actionFeedback = "") }
    }

    internal fun sanitizeWidgetSnapshots(
        raw: Map<SmartWidgetId, WidgetSnapshot>,
    ): Map<SmartWidgetId, WidgetSnapshot> {
        val idleTokens = setOf("aus", "off", "idle", "standby", "bereit", "ready", "inaktiv", "unavailable", "unknown")
        val rawSlugRe = Regex("""\b(?:automation|script|scene|input_select|input_text|input_boolean|button)\.[a-z0-9_]+\b""", RegexOption.IGNORE_CASE)
        fun isNoise(text: String): Boolean {
            val low = text.trim().lowercase()
            if (low.isBlank()) return false
            if (rawSlugRe.containsMatchIn(low)) return true
            if ("reiskocher fertig" in low && ("läuft" in low || "running" in low)) return true
            if (("waschmaschine" in low || "trockner" in low || "spülmaschine" in low) && idleTokens.any { low.endsWith(": $it") || low.endsWith("— $it") }) return true
            return false
        }
        val seenLines = HashSet<String>()
        return raw.mapValues { (_, snap) ->
            val cleanExtra = snap.extraLines
                .map { it.trim() }
                .filter { it.isNotBlank() && !isNoise(it) && seenLines.add(it.lowercase()) }
            val cleanHeadline = snap.headline.takeUnless(::isNoise).orEmpty()
            val cleanSubtitle = snap.subtitle.takeUnless { isNoise(it) || it == cleanHeadline }.orEmpty()
            snap.copy(
                headline = cleanHeadline,
                subtitle = cleanSubtitle,
                extraLines = cleanExtra,
            )
        }
    }

    fun clearActionFeedback() {
        _state.update { if (it.actionFeedback.isEmpty()) it else it.copy(actionFeedback = "", actionFeedbackIsError = false) }
    }

    suspend fun executeQuickAction(
        context: Context,
        widgetId: SmartWidgetId,
        actionId: String,
        german: Boolean,
    ): String {
        val appCtx = context.applicationContext
        var isError = false
        val feedback = runCatching {
            when {
                widgetId == SmartWidgetId.PRIVATE_DNS && actionId == "cycle_dns" -> {
                    when (val res = PrivateDnsTileController.create(appCtx).toggleNext()) {
                        is de.faserf.privatedns.PrivateDnsApplyResult.Success ->
                            if (german) "Private DNS: ${res.state.displayLabel()}" else "Private DNS: ${res.state.displayLabel()}"
                        is de.faserf.privatedns.PrivateDnsApplyResult.ElevationRequired -> {
                            isError = true
                            res.reason.ifBlank { if (german) "Berechtigung erforderlich" else "Permission required" }
                        }
                        is de.faserf.privatedns.PrivateDnsApplyResult.Failure -> {
                            isError = true
                            res.error.ifBlank { if (german) "DNS-Fehler" else "DNS change failed" }
                        }
                    }
                }
                widgetId == SmartWidgetId.TAILSCALE && actionId == "toggle" -> {
                    TailscaleMonitor(appCtx).toggle().fold(
                        onSuccess = { if (german) "Tailscale umgeschaltet" else "Tailscale toggled" },
                        onFailure = { err ->
                            isError = true
                            err.message ?: (if (german) "Tailscale fehlgeschlagen" else "Tailscale toggle failed")
                        },
                    )
                }
                widgetId == SmartWidgetId.DBF_DEPARTURES && actionId == "refresh" -> {
                    refresh(appCtx, german, force = true)
                    if (german) "Abfahrten aktualisiert" else "Departures refreshed"
                }
                else -> {
                    val integrationId = when (widgetId) {
                        SmartWidgetId.TAILSCALE -> IntegrationId.TAILSCALE
                        SmartWidgetId.SHIELD_DNS -> IntegrationId.SHIELD_DNS
                        SmartWidgetId.AEGIS_BOT -> IntegrationId.AEGIS_BOT
                        SmartWidgetId.PAPERLESS_NGX -> IntegrationId.PAPERLESS_NGX
                        SmartWidgetId.FINANCE_HUB -> IntegrationId.FINANCE_HUB
                        SmartWidgetId.OPENWRT -> IntegrationId.OPENWRT
                        else -> null
                    } ?: return@runCatching ""
                    val registry = IntegrationsRegistryFactory.build(appCtx, EcosystemConfigStore.get(appCtx))
                    val conn = registry.get(integrationId) ?: return@runCatching ""
                    conn.executeQuickAction(actionId).getOrElse {
                        isError = true
                        it.message?.takeIf(String::isNotBlank) ?: (if (german) "Aktion fehlgeschlagen" else "Action failed")
                    }
                }
            }
        }.getOrElse { err ->
            isError = true
            err.message?.takeIf(String::isNotBlank) ?: (if (german) "Aktion fehlgeschlagen" else "Action failed")
        }

        if (feedback.isNotBlank()) {
            _state.update { it.copy(actionFeedback = feedback, actionFeedbackIsError = isError, actionFeedbackSeq = it.actionFeedbackSeq + 1L) }
        }
        refresh(appCtx, german, force = true)
        return feedback
    }
}
