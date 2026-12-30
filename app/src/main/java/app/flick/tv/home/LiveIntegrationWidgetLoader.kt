// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import androidx.compose.ui.graphics.Color
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.JellyfinRecommendationEngine
import de.faserf.common.NowPlayingDreamBus
import de.faserf.common.notify.LauncherNotificationHub
import de.faserf.common.widgets.WidgetActionSpec
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetMetric
import de.faserf.common.widgets.WidgetSnapshot
import de.faserf.ecosystem.http.FaserfHttpPool
import de.faserf.hermesjarvis.HermesTvDreamConfig
import de.faserf.integration.IntegrationId
import de.faserf.integration.live.LiveIntegrationFormatter
import de.faserf.integration.live.LiveIntegrationHealth
import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitDepartureFormatter
import de.faserf.integration.transit.TransitLocationResolver
import de.faserf.integration.transit.TransitReachability
import de.faserf.integration.transit.TransitStationBoard
import de.faserf.integrations.IntegrationsRegistryFactory
import de.faserf.privatedns.PrivateDnsController
import de.faserf.privatedns.PrivateDnsMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

internal data class DbfWidgetState(
    val board: TransitStationBoard,
    val displayDepartures: List<TransitDeparture>,
    val walkMinutes: Int,
)

private val liveWidgetHttpClient = FaserfHttpPool.client(connectTimeoutMs = 4_000, readTimeoutMs = 6_000)

private val directConnectorMap = listOf(
    IntegrationId.TAILSCALE to SmartWidgetId.TAILSCALE,
    IntegrationId.SHIELD_DNS to SmartWidgetId.SHIELD_DNS,
    IntegrationId.AEGIS_BOT to SmartWidgetId.AEGIS_BOT,
    IntegrationId.PAPERLESS_NGX to SmartWidgetId.PAPERLESS_NGX,
    IntegrationId.FINANCE_HUB to SmartWidgetId.FINANCE_HUB,
    IntegrationId.OPENWRT to SmartWidgetId.OPENWRT,
)

private val haSnapshotKeyMap = listOf(
    "finance_hub" to SmartWidgetId.FINANCE_HUB,
    "openwrt" to SmartWidgetId.OPENWRT,
    "shield_dns" to SmartWidgetId.SHIELD_DNS,
    "aegis_bot" to SmartWidgetId.AEGIS_BOT,
    "paperless_ngx" to SmartWidgetId.PAPERLESS_NGX,
    "tailscale" to SmartWidgetId.TAILSCALE,
)

internal fun widgetHealthAccent(health: WidgetHealth): Color = when (health) {
    WidgetHealth.OK -> Color(0xFF34D399)
    WidgetHealth.WARN -> Color(0xFFFBBF24)
    WidgetHealth.ERROR -> Color(0xFFF87171)
    WidgetHealth.LOADING -> Color(0xFF38BDF8)
    WidgetHealth.OFFLINE, WidgetHealth.UNCONFIGURED -> Color(0xFF94A3B8)
}

internal fun walkAdviceColor(reachability: TransitReachability): Color = when (reachability) {
    TransitReachability.LEAVE_IN_X -> Color(0xFF34D399)
    TransitReachability.LEAVE_NOW -> Color(0xFFFBBF24)
    TransitReachability.UNREACHABLE -> Color(0xFFFA233B)
    TransitReachability.UNKNOWN -> Color(0xFF94A3B8)
}

private fun LiveIntegrationHealth.toWidgetHealth(): WidgetHealth = when (this) {
    LiveIntegrationHealth.OK -> WidgetHealth.OK
    LiveIntegrationHealth.WARN -> WidgetHealth.WARN
    LiveIntegrationHealth.ERROR -> WidgetHealth.ERROR
    LiveIntegrationHealth.OFFLINE -> WidgetHealth.OFFLINE
}

/**
 * Loads live [WidgetSnapshot]s for all connector, OS, Hermes, Jellyfin, Fleet,
 * and Live Updates widgets using Smart Split routing with zero raw enum fallbacks.
 */
internal suspend fun loadLiveIntegrationSnapshots(
    context: Context,
    german: Boolean,
    nowMs: Long = System.currentTimeMillis(),
): Map<SmartWidgetId, WidgetSnapshot> = withContext(Dispatchers.IO) {
    val result = LinkedHashMap<SmartWidgetId, WidgetSnapshot>()
    val configStore = EcosystemConfigStore.get(context)
    val eco = configStore.current

    // 1) Local OS Private DNS status (always available)
    runCatching {
        val state = PrivateDnsController.create(context).currentState()
        val label = state.displayLabel()
        val subtitle = when (state.mode) {
            PrivateDnsMode.OFF -> if (german) "Deaktiviert · Tippen zum Wechseln" else "Disabled · Tap to cycle"
            PrivateDnsMode.OPPORTUNISTIC -> if (german) "Automatisch (System DoT)" else "Automatic (System DoT)"
            PrivateDnsMode.HOSTNAME -> if (german) "DoT aktiv: $label" else "DoT active: $label"
        }
        val badge = when (state.mode) {
            PrivateDnsMode.OFF -> if (german) "AUS" else "OFF"
            PrivateDnsMode.OPPORTUNISTIC -> "AUTO"
            PrivateDnsMode.HOSTNAME -> "DoT"
        }
        val health = if (state.mode == PrivateDnsMode.OFF) WidgetHealth.WARN else WidgetHealth.OK
        val tierLabel = state.elevationTier.name.lowercase().replace('_', ' ')
        result[SmartWidgetId.PRIVATE_DNS] = WidgetSnapshot(
            id = SmartWidgetId.PRIVATE_DNS.toSnapshotId(),
            title = "Private DNS",
            headline = label,
            subtitle = subtitle,
            badge = badge,
            heroValue = badge,
            metrics = listOf(WidgetMetric("Host", label), WidgetMetric("Tier", tierLabel)),
            actions = listOf(WidgetActionSpec("cycle_dns", if (german) "Wechseln" else "Cycle", "security", isPrimary = true)),
            health = health,
            updatedAtEpochMs = nowMs,
            isConfigured = true,
            category = SmartWidgetId.PRIVATE_DNS.category(),
            defaultSpan = SmartWidgetId.PRIVATE_DNS.defaultSpanHint(),
        )
    }

    // 2) Direct API connectors
    val registry = runCatching { IntegrationsRegistryFactory.build(context, configStore) }.getOrNull()
    if (registry != null) {
        for ((integrationId, widgetId) in directConnectorMap) {
            val connector = registry.get(integrationId) ?: continue
            val configured = runCatching { connector.isConfigured() }.getOrDefault(false)
            if (!configured) continue
            val snapshot = runCatching { connector.fetchWidgetSnapshot() }.getOrNull() ?: continue
            val badgeLower = snapshot.badge.lowercase()
            val hasAlert = snapshot.isAlert || snapshot.metrics.any { it.isAlert }
            val health = when {
                hasAlert -> WidgetHealth.ERROR
                badgeLower.contains("offline") -> WidgetHealth.OFFLINE
                badgeLower.contains("warn") || badgeLower.contains("off") || badgeLower.contains("pause") -> WidgetHealth.WARN
                else -> WidgetHealth.OK
            }
            val metrics = snapshot.metrics.take(3).map { WidgetMetric(it.label, it.value, it.isAlert) }
            val actions = snapshot.quickActions.take(2).mapIndexed { idx, a ->
                WidgetActionSpec(a.id, a.label, a.iconKey, isPrimary = idx == 0)
            }
            result[widgetId] = WidgetSnapshot(
                id = widgetId.toSnapshotId(),
                title = snapshot.title.ifBlank { widgetFallbackTitle(widgetId, german) },
                headline = snapshot.subtitle.ifBlank { widgetFallbackSubtitle(widgetId, german) },
                subtitle = snapshot.subtitle.ifBlank { widgetFallbackSubtitle(widgetId, german) },
                badge = snapshot.badge.ifBlank { LiveIntegrationFormatter.formatHealthBadge(LiveIntegrationHealth.OK, german) },
                heroValue = metrics.firstOrNull()?.value.orEmpty(),
                metrics = metrics,
                actions = actions,
                health = health,
                updatedAtEpochMs = nowMs,
                isConfigured = true,
                category = widgetId.category(),
                defaultSpan = widgetId.defaultSpanHint(),
            )
        }
    }

    // 3) Home Assistant /api/states enrichment & fallback
    val haUrl = eco.haUrl.trim().trimEnd('/')
    if (haUrl.startsWith("http") && eco.haToken.isNotBlank()) {
        val haSnapshots = runCatching {
            val req = Request.Builder()
                .url("$haUrl/api/states")
                .header("Authorization", "Bearer ${eco.haToken}")
                .build()
            liveWidgetHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyMap()
                val arr = JSONArray(resp.body?.string().orEmpty())
                LiveIntegrationFormatter.extractFromHaStates(arr, german)
            }
        }.getOrDefault(emptyMap())

        for ((haKey, widgetId) in haSnapshotKeyMap) {
            val snap = haSnapshots[haKey] ?: continue
            val existing = result[widgetId]
            if (existing == null || existing.metrics.isEmpty() || existing.health == WidgetHealth.OFFLINE) {
                val subtitle = listOf(snap.headline, snap.subtitle)
                    .filter(String::isNotBlank)
                    .joinToString(" · ")
                    .ifBlank { widgetFallbackSubtitle(widgetId, german) }
                val mappedMetrics = snap.metrics.take(3).map { line ->
                    if (":" in line) WidgetMetric(line.substringBefore(":").trim(), line.substringAfter(":").trim())
                    else WidgetMetric("", line)
                }
                result[widgetId] = WidgetSnapshot(
                    id = widgetId.toSnapshotId(),
                    title = snap.title.ifBlank { widgetFallbackTitle(widgetId, german) },
                    headline = snap.headline,
                    subtitle = subtitle,
                    badge = snap.badge.ifBlank { LiveIntegrationFormatter.formatHealthBadge(snap.health, german) },
                    heroValue = mappedMetrics.firstOrNull()?.value.orEmpty(),
                    metrics = mappedMetrics,
                    actions = existing?.actions.orEmpty(),
                    health = snap.health.toWidgetHealth(),
                    updatedAtEpochMs = nowMs,
                    isConfigured = true,
                    category = widgetId.category(),
                    defaultSpan = widgetId.defaultSpanHint(),
                )
            }
        }
    }

    // 4) HERMES_AI snapshot (previously missing -> showed raw enum name!)
    val dreamIntel = runCatching { HermesTvDreamConfig.loadCachedDreamState(context) }.getOrNull()
    val agySnap = if (eco.agyPluginEnabled) {
        runCatching { (context.applicationContext as? app.flick.tv.FlickApplication)?.ecosystem?.agyController?.state?.value?.snapshot }.getOrNull()
    } else null
    val hermesConfigured = eco.hermesHubEnabled && eco.hermesHubUrl.isNotBlank() || dreamIntel != null || eco.omniRouteUrl.isNotBlank()
    val activeAgents = maxOf(dreamIntel?.activeAgents ?: 0, agySnap?.runningCount ?: 0)
    val cleanWarning = dreamIntel?.warning?.trim().orEmpty().takeUnless { w ->
        val low = w.lowercase()
        low in setOf("aus", "off", "idle", "standby", "unavailable", "unknown", "none", "null")
    }.orEmpty()
    val visibleLights = dreamIntel?.activeLights.orEmpty().filterNot {
        val low = it.lowercase()
        low.contains("stehlampe_oben") || low.contains("stehlampe_unten")
    }
    val hermesHeadline = dreamIntel?.aiGreeting?.takeIf(String::isNotBlank)
        ?: dreamIntel?.aiNarrative?.takeIf(String::isNotBlank)
        ?: if (activeAgents > 0) {
            if (german) "$activeAgents Agenten aktiv" else "$activeAgents agents active"
        } else {
            widgetFallbackSubtitle(SmartWidgetId.HERMES_AI, german)
        }
    val hermesMetrics = buildList {
        add(WidgetMetric(if (german) "Agenten" else "Agents", activeAgents.toString()))
        dreamIntel?.powerWatts?.takeIf { it > 0 }?.let { add(WidgetMetric(if (german) "Strom" else "Power", "${it}W")) }
        if (visibleLights.isNotEmpty()) add(WidgetMetric(if (german) "Lichter" else "Lights", visibleLights.size.toString()))
        if (cleanWarning.isNotBlank()) {
            add(WidgetMetric(if (german) "Hinweis" else "Alert", cleanWarning.take(24), isAlert = true))
        }
    }
    val hermesSubtitle = dreamIntel?.aiNarrative?.takeIf { it.isNotBlank() && it != hermesHeadline }.orEmpty()
    result[SmartWidgetId.HERMES_AI] = WidgetSnapshot(
        id = SmartWidgetId.HERMES_AI.toSnapshotId(),
        title = "Hermes AI",
        headline = hermesHeadline,
        subtitle = hermesSubtitle,
        badge = if (activeAgents > 0) (if (german) "$activeAgents AKTIV" else "$activeAgents ACTIVE") else (if (hermesConfigured) "READY" else "LOCAL"),
        heroValue = activeAgents.toString(),
        metrics = hermesMetrics,
        actions = listOf(
            WidgetActionSpec("ask_hermes", if (german) "Jarvis fragen" else "Ask Jarvis", "auto_awesome", isPrimary = true),
            WidgetActionSpec("open_fleet", "Fleet", "hub"),
        ),
        health = when {
            cleanWarning.isNotBlank() -> WidgetHealth.WARN
            hermesConfigured -> WidgetHealth.OK
            else -> WidgetHealth.UNCONFIGURED
        },
        updatedAtEpochMs = nowMs,
        isConfigured = hermesConfigured,
        category = SmartWidgetId.HERMES_AI.category(),
        defaultSpan = SmartWidgetId.HERMES_AI.defaultSpanHint(),
    )

    // 5) FLEET_STATUS snapshot (previously missing!)
    val nodes = agySnap?.instances.orEmpty()
    val onlineNodes = nodes.count { it.online || it.sleepingIdle }
    val fleetConfigured = eco.agyPluginEnabled && nodes.isNotEmpty()
    result[SmartWidgetId.FLEET_STATUS] = WidgetSnapshot(
        id = SmartWidgetId.FLEET_STATUS.toSnapshotId(),
        title = "Fleet Status",
        headline = when {
            agySnap != null && agySnap.attentionCount > 0 ->
                if (german) "${agySnap.attentionCount} Knoten brauchen Aufmerksamkeit" else "${agySnap.attentionCount} nodes need attention"
            fleetConfigured -> if (german) "$onlineNodes von ${nodes.size} Knoten bereit" else "$onlineNodes of ${nodes.size} nodes ready"
            else -> widgetFallbackSubtitle(SmartWidgetId.FLEET_STATUS, german)
        },
        subtitle = nodes.take(3).joinToString(" · ") { it.remoteName }.ifBlank { widgetFallbackSubtitle(SmartWidgetId.FLEET_STATUS, german) },
        badge = when {
            (agySnap?.attentionCount ?: 0) > 0 -> "ALERT"
            fleetConfigured -> "$onlineNodes/${nodes.size}"
            else -> if (german) "AUS" else "IDLE"
        },
        heroValue = if (fleetConfigured) "$onlineNodes/${nodes.size}" else "—",
        metrics = buildList {
            if (fleetConfigured) {
                add(WidgetMetric(if (german) "Online" else "Online", onlineNodes.toString()))
                add(WidgetMetric(if (german) "Aktiv" else "Running", (agySnap?.runningCount ?: 0).toString()))
                if ((agySnap?.attentionCount ?: 0) > 0) {
                    add(WidgetMetric(if (german) "Hinweise" else "Alerts", agySnap?.attentionCount.toString(), isAlert = true))
                }
            }
        },
        health = when {
            (agySnap?.attentionCount ?: 0) > 0 -> WidgetHealth.ERROR
            fleetConfigured -> WidgetHealth.OK
            else -> WidgetHealth.UNCONFIGURED
        },
        updatedAtEpochMs = nowMs,
        isConfigured = fleetConfigured,
        extraLines = nodes.take(3).map { "${it.remoteName} · ${if (it.online) "online" else if (it.sleepingIdle) "idle" else "offline"}" },
        category = SmartWidgetId.FLEET_STATUS.category(),
        defaultSpan = SmartWidgetId.FLEET_STATUS.defaultSpanHint(),
    )

    // 6) JELLYFIN_PICKS snapshot (triggers refresh if empty and configured!)
    val jfConfigured = eco.jellyfinUrl.isNotBlank() && eco.jellyfinApiKey.isNotBlank()
    var jfPicks = JellyfinRecommendationEngine.peekCached()
    if (jfPicks.isEmpty() && jfConfigured) {
        jfPicks = runCatching { JellyfinRecommendationEngine.fetchRecommendations(eco, forceRefresh = false, limit = 6) }
            .getOrDefault(emptyList())
    }
    result[SmartWidgetId.JELLYFIN_PICKS] = WidgetSnapshot(
        id = SmartWidgetId.JELLYFIN_PICKS.toSnapshotId(),
        title = "Jellyfin Picks",
        headline = jfPicks.firstOrNull()?.title ?: widgetFallbackSubtitle(SmartWidgetId.JELLYFIN_PICKS, german),
        subtitle = if (jfPicks.isNotEmpty()) {
            if (german) "${jfPicks.size} Empfehlungen bereit" else "${jfPicks.size} picks ready to watch"
        } else {
            widgetFallbackSubtitle(SmartWidgetId.JELLYFIN_PICKS, german)
        },
        badge = if (jfPicks.isNotEmpty()) "${jfPicks.size} NEW" else (if (jfConfigured) "SYNC" else "SETUP"),
        heroValue = if (jfPicks.isNotEmpty()) jfPicks.size.toString() else "—",
        extraLines = jfPicks.take(3).map { it.title },
        health = when {
            jfPicks.isNotEmpty() -> WidgetHealth.OK
            jfConfigured -> WidgetHealth.OFFLINE
            else -> WidgetHealth.UNCONFIGURED
        },
        updatedAtEpochMs = nowMs,
        isConfigured = jfConfigured || jfPicks.isNotEmpty(),
        category = SmartWidgetId.JELLYFIN_PICKS.category(),
        defaultSpan = SmartWidgetId.JELLYFIN_PICKS.defaultSpanHint(),
    )

    // 7) LIVE_UPDATES snapshot (LauncherNotificationHub.inbox)
    val inboxItems = runCatching { LauncherNotificationHub.inbox.snapshot() }.getOrDefault(emptyList())
    val clusters = runCatching {
        de.faserf.notify.feed.SmartChannelNotificationAggregator.buildClusterCards(inboxItems, maxClusters = 3)
    }.getOrDefault(emptyList())
    val activeSnap = NowPlayingDreamBus.state.value
    val topLines = clusters.take(5).mapNotNull { c ->
        val t = c.title.trim()
        val s = c.subtitle.trim()
        if (t.isBlank()) return@mapNotNull null
        val tLow = t.lowercase()
        val sLow = s.lowercase()
        if ("reiskocher fertig" in tLow && ("läuft" in sLow || "running" in sLow)) return@mapNotNull null
        if (sLow in setOf("aus", "off", "idle", "standby", "bereit", "unavailable", "unknown")) return@mapNotNull null
        if (s.isNotBlank() && s != t) "$t — $s" else t
    }.distinct().take(3)
    result[SmartWidgetId.LIVE_UPDATES] = WidgetSnapshot(
        id = SmartWidgetId.LIVE_UPDATES.toSnapshotId(),
        title = "Live Updates",
        headline = topLines.firstOrNull() ?: widgetFallbackSubtitle(SmartWidgetId.LIVE_UPDATES, german),
        subtitle = when {
            inboxItems.isNotEmpty() -> if (german) "${inboxItems.size} aktive Hinweise" else "${inboxItems.size} active updates"
            activeSnap?.isPlaying == true -> "${activeSnap.title} · ${activeSnap.artist}".trim(' ', '·')
            else -> widgetFallbackSubtitle(SmartWidgetId.LIVE_UPDATES, german)
        },
        badge = if (inboxItems.isNotEmpty()) "${inboxItems.size}" else (if (german) "RUHIG" else "CALM"),
        heroValue = inboxItems.size.toString(),
        extraLines = topLines,
        health = if (inboxItems.isNotEmpty()) WidgetHealth.WARN else WidgetHealth.OK,
        updatedAtEpochMs = nowMs,
        isConfigured = true,
        category = SmartWidgetId.LIVE_UPDATES.category(),
        defaultSpan = SmartWidgetId.LIVE_UPDATES.defaultSpanHint(),
    )

    result
}

internal suspend fun loadDbfWidgetBoard(
    baseUrl: String,
    station: String,
    walkMinutes: Int,
    german: Boolean,
    dataSource: String = "auto",
): DbfWidgetState? = withContext(Dispatchers.IO) {
    val cleanBase = baseUrl.trim().trimEnd('/')
    if (cleanBase.isBlank() || station.isBlank()) return@withContext null
    runCatching {
        val board = de.faserf.transit.DbfTransitClient(
            baseUrlProvider = { cleanBase },
            defaultDataSourceProvider = { dataSource.ifBlank { "auto" } },
        ).fetchDepartures(station, limit = 8).getOrNull()
            ?.takeIf { it.departures.isNotEmpty() } ?: return@runCatching null
        val legacyBoard = de.faserf.integration.transit.TransitStationBoard(
            station = board.station,
            departures = board.departures.map { dep ->
                TransitDeparture(
                    train = dep.train,
                    destination = dep.destination,
                    platform = dep.platform,
                    scheduledPlatform = dep.scheduledPlatform,
                    scheduledDeparture = dep.scheduledDeparture,
                    scheduledArrival = dep.scheduledArrival,
                    delayDepartureMinutes = dep.delayDepartureMinutes,
                    delayArrivalMinutes = dep.delayArrivalMinutes,
                    minutesUntilDeparture = dep.minutesUntilDeparture,
                    isCancelled = dep.isCancelled,
                    via = dep.via,
                    messages = dep.messages,
                    occupancy = dep.occupancy,
                )
            },
            fetchedAtMs = board.fetchedAtMs,
        )
        val resolvedDeps = TransitDepartureTimeHelper.resolveUpcoming(
            departures = legacyBoard.departures,
            fetchedAtMs = legacyBoard.fetchedAtMs,
            german = german,
        ).map { it.departure }
        val resolvedBoard = legacyBoard.copy(departures = resolvedDeps)
        val display = TransitDepartureTimeHelper.selectDisplayDepartures(
            board = legacyBoard,
            walkMinutes = walkMinutes,
            german = german,
            maxItems = 4,
        )
        if (display.isEmpty()) return@runCatching null
        DbfWidgetState(board = resolvedBoard, displayDepartures = display, walkMinutes = walkMinutes)
    }.getOrNull()
}

internal fun widgetFallbackTitle(id: SmartWidgetId, german: Boolean = false): String = when (id) {
    SmartWidgetId.AT_A_GLANCE -> if (german) "Auf einen Blick" else "At a Glance"
    SmartWidgetId.WEATHER -> if (german) "Wetter" else "Weather"
    SmartWidgetId.CALENDAR -> if (german) "Kalender" else "Calendar"
    SmartWidgetId.HOME_CONTROLS -> if (german) "Zuhause" else "Smart Home"
    SmartWidgetId.MEDIA_NOW_PLAYING -> if (german) "Wiedergabe" else "Now Playing"
    SmartWidgetId.QUICK_ACTIONS -> if (german) "Schnellzugriff" else "Quick Actions"
    SmartWidgetId.PRIVATE_DNS -> "Private DNS"
    SmartWidgetId.TAILSCALE -> "Tailscale"
    SmartWidgetId.DBF_DEPARTURES -> if (german) "Abfahrten" else "Departures"
    SmartWidgetId.FINANCE_HUB -> "Finance Hub"
    SmartWidgetId.OPENWRT -> "OpenWrt"
    SmartWidgetId.SHIELD_DNS -> "Shield DNS"
    SmartWidgetId.AEGIS_BOT -> "Aegis Bot"
    SmartWidgetId.PAPERLESS_NGX -> "Paperless-ngx"
    SmartWidgetId.HERMES_AI -> "Hermes AI"
    SmartWidgetId.JELLYFIN_PICKS -> if (german) "Jellyfin-Tipps" else "Jellyfin Picks"
    SmartWidgetId.LIVE_UPDATES -> if (german) "Live-Updates" else "Live Updates"
    SmartWidgetId.FLEET_STATUS -> if (german) "Flottenstatus" else "Fleet Status"
    SmartWidgetId.CUSTOM_METRIC -> if (german) "Eigener Wert" else "Custom Metric"
}

internal fun widgetFallbackSubtitle(id: SmartWidgetId, german: Boolean): String = when (id) {
    SmartWidgetId.AT_A_GLANCE -> if (german) "Datum, Wetter & Highlights" else "Date, weather & highlights"
    SmartWidgetId.WEATHER -> if (german) "Standort in Einstellungen setzen" else "Set location in Settings"
    SmartWidgetId.CALENDAR -> if (german) "Keine anstehenden Termine" else "No upcoming events right now"
    SmartWidgetId.HOME_CONTROLS -> if (german) "Home Assistant verbinden" else "Connect Home Assistant"
    SmartWidgetId.MEDIA_NOW_PLAYING -> if (german) "Bereit für Musik oder TV" else "Ready for music or TV"
    SmartWidgetId.QUICK_ACTIONS -> if (german) "Lichter, Medien, Remote & AI" else "Lights, media, remote & AI"
    SmartWidgetId.PRIVATE_DNS -> if (german) "Status wird geladen · Tippen zum Wechseln" else "Loading status · Tap to cycle"
    SmartWidgetId.TAILSCALE -> if (german) "VPN verbinden oder konfigurieren" else "Connect or configure VPN"
    SmartWidgetId.DBF_DEPARTURES -> if (german) "Lieblingsbahnhof festlegen" else "Choose a favorite station"
    SmartWidgetId.FINANCE_HUB -> if (german) "HA-Finanzsensoren verbinden" else "Connect HA finance sensors"
    SmartWidgetId.OPENWRT -> if (german) "Router-Integration einrichten" else "Set up router integration"
    SmartWidgetId.SHIELD_DNS -> if (german) "DNS-Blocker verbinden" else "Connect DNS blocker"
    SmartWidgetId.AEGIS_BOT -> if (german) "Bot-Endpunkt konfigurieren" else "Configure bot endpoint"
    SmartWidgetId.PAPERLESS_NGX -> if (german) "Paperless-Server verbinden" else "Connect Paperless server"
    SmartWidgetId.HERMES_AI -> if (german) "Jarvis fragen oder verbinden" else "Ask Jarvis or connect Hermes"
    SmartWidgetId.JELLYFIN_PICKS -> if (german) "Jellyfin für Empfehlungen verbinden" else "Connect Jellyfin for picks"
    SmartWidgetId.LIVE_UPDATES -> if (german) "Keine offenen Hinweise oder Pakete" else "No active alerts or packages"
    SmartWidgetId.FLEET_STATUS -> if (german) "TV, Desktop & Testbed verbinden" else "Connect TV, desktop & testbed"
    SmartWidgetId.CUSTOM_METRIC -> if (german) "HA-Entitäten oder JSON-API" else "HA entities or JSON API"
}

internal fun widgetFallbackBadge(id: SmartWidgetId, german: Boolean): String = when (id) {
    SmartWidgetId.AT_A_GLANCE -> if (german) "LIVE" else "LIVE"
    SmartWidgetId.WEATHER -> if (german) "WETTER" else "WX"
    SmartWidgetId.CALENDAR -> if (german) "PLAN" else "CAL"
    SmartWidgetId.HOME_CONTROLS -> "HA"
    SmartWidgetId.MEDIA_NOW_PLAYING -> "HUB"
    SmartWidgetId.QUICK_ACTIONS -> "FAST"
    SmartWidgetId.PRIVATE_DNS -> "DNS"
    SmartWidgetId.TAILSCALE -> "VPN"
    SmartWidgetId.DBF_DEPARTURES -> "LIVE"
    SmartWidgetId.FINANCE_HUB -> "HA"
    SmartWidgetId.OPENWRT -> "NET"
    SmartWidgetId.SHIELD_DNS -> "SEC"
    SmartWidgetId.AEGIS_BOT -> "BOT"
    SmartWidgetId.PAPERLESS_NGX -> "DOC"
    SmartWidgetId.HERMES_AI -> "AI"
    SmartWidgetId.JELLYFIN_PICKS -> "MEDIA"
    SmartWidgetId.LIVE_UPDATES -> if (german) "RUHIG" else "CALM"
    SmartWidgetId.FLEET_STATUS -> "FLEET"
    SmartWidgetId.CUSTOM_METRIC -> "CUSTOM"
}
