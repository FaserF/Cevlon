// SPDX-License-Identifier: MIT
package app.flick.tv.phone

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Dns
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Router
import androidx.compose.material.icons.rounded.Savings
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.Train
import androidx.compose.material.icons.rounded.Widgets
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import app.flick.tv.EcosystemOverlay
import app.flick.tv.home.SmartWidgetId
import app.flick.tv.weather.WeatherReading
import app.flick.tv.weather.icon
import de.faserf.common.FaserfRuntimeConfig
import de.faserf.ecosystem.ha.HaLiveEntity
import de.faserf.mediahub.controller.FaserfPlaybackController

@Immutable
data class PhoneSmartWidgetContext(
    val haEntities: List<HaLiveEntity> = emptyList(),
    val weather: WeatherReading? = null,
    val playbackController: FaserfPlaybackController? = null,
    val onToggleHaEntity: (HaLiveEntity) -> Unit = {},
    val onOpenSmartHome: () -> Unit = {},
    val onOpenMediaPlayer: () -> Unit = {},
    val onOpenMediaHub: () -> Unit = {},
    val onOpenCinemaItem: ((String) -> Unit)? = null,
    val onOpenHermes: () -> Unit = {},
    val onOpenDiscover: () -> Unit = {},
    val onOpenSettings: () -> Unit = {},
    val onOpenAtAGlance: () -> Unit = {},
    val onOpenOverlay: (EcosystemOverlay) -> Unit = {},
)

object PhoneSmartWidgetHelpers {
    private val CONTROLLABLE_DOMAINS = setOf("light", "switch", "fan", "cover", "climate", "scene", "script", "media_player")

    fun isEntityActive(entity: HaLiveEntity): Boolean =
        entity.state.equals("on", true) || entity.state.equals("playing", true) || entity.state.equals("open", true)

    fun maxHaItemsForSpan(spanX: Int, spanY: Int): Int = when {
        spanX >= 3 && spanY >= 2 -> 6
        spanX >= 2 && spanY >= 2 -> 4
        spanX >= 3 -> 3
        else -> 2
    }

    fun selectFeaturedHaEntities(entities: List<HaLiveEntity>, maxCount: Int): List<HaLiveEntity> {
        if (maxCount <= 0 || entities.isEmpty()) return emptyList()
        val eligible = entities.filter {
            it.domain in CONTROLLABLE_DOMAINS &&
                !it.state.equals("unavailable", true) &&
                !app.flick.tv.home.HaEntityFilter.isRegistryExcluded(it) &&
                !app.flick.tv.home.HaEntityFilter.isAutoNoisy(it.entityId, it.state, it.name, it.domain)
        }
        return eligible.sortedWith(
            compareByDescending<HaLiveEntity> { isEntityActive(it) }
                .thenBy { domainSortOrder(it.domain) }
                .thenBy { it.name.lowercase() },
        ).take(maxCount)
    }

    fun haSummaryLabel(entities: List<HaLiveEntity>, german: Boolean): String {
        val curated = entities.filter {
            !app.flick.tv.home.HaEntityFilter.isRegistryExcluded(it) &&
                !app.flick.tv.home.HaEntityFilter.isAutoNoisy(it.entityId, it.state, it.name, it.domain)
        }
        val lightsOn = curated.count { it.domain == "light" && isEntityActive(it) }
        val activeTotal = curated.count { it.domain in setOf("light", "switch", "fan") && isEntityActive(it) }
        val temp = curated.firstOrNull { it.domain == "climate" && it.currentTemp.isNotBlank() }?.currentTemp?.trim()
        val parts = buildList {
            when {
                lightsOn > 0 -> add(if (german) "$lightsOn Licht" else "$lightsOn light${if (lightsOn == 1) "" else "s"} on")
                activeTotal > 0 -> add(if (german) "$activeTotal an" else "$activeTotal on")
                else -> add(if (german) "Alles aus" else "All off")
            }
            if (!temp.isNullOrBlank()) add(if (temp.endsWith("°")) temp else "$temp°")
        }
        return parts.joinToString(" · ")
    }

    fun resolveTapTargetKey(widgetId: String): String = when (widgetId.uppercase()) {
        "HOME_CONTROLS" -> "smart_home"
        "MEDIA_NOW_PLAYING" -> "media_player"
        "JELLYFIN_PICKS" -> "media_hub"
        "HERMES_AI" -> "hermes"
        "AT_A_GLANCE" -> "at_a_glance"
        "LIVE_UPDATES" -> "notifications"
        "PRIVATE_DNS" -> "private_dns"
        "TAILSCALE" -> "tailscale"
        "DBF_DEPARTURES" -> "dbf"
        "WEATHER", "CALENDAR", "WEATHER_TRANSIT", "DOCS_FINANCE" -> "discover"
        "FLEET_STATUS", "INFRA_STATUS" -> "agents"
        "FINANCE_HUB", "PAPERLESS_NGX", "SHIELD_DNS", "OPENWRT", "AEGIS_BOT" -> "integrations"
        else -> "discover"
    }

    internal fun parseSmartWidgetId(raw: String): SmartWidgetId? =
        SmartWidgetId.entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }

    private fun domainSortOrder(domain: String): Int = when (domain) {
        "light" -> 0
        "climate" -> 1
        "switch" -> 2
        "scene", "script" -> 3
        "cover" -> 4
        "fan" -> 5
        else -> 6
    }
}

internal data class GenericWidgetMeta(
    val title: String,
    val subtitle: String,
    val icon: ImageVector,
    val accent: Color,
)

internal fun resolveGenericWidgetMeta(
    id: String,
    eco: FaserfRuntimeConfig,
    weather: WeatherReading?,
    german: Boolean,
): GenericWidgetMeta = when (id) {
    "AT_A_GLANCE" -> GenericWidgetMeta(if (german) "Auf einen Blick" else "At a Glance", if (german) "Datum & Wetter" else "Date & weather", Icons.Rounded.AutoAwesome, Color(0xFF93C5FD))
    "WEATHER" -> GenericWidgetMeta(
        if (german) "Wetter" else "Weather",
        weather?.let { w ->
            listOfNotNull(
                w.condition.label.takeIf(String::isNotBlank),
                if (w.highTemp != null && w.lowTemp != null) "H ${w.highTemp}° / L ${w.lowTemp}°" else null,
                w.apparentTemp?.takeIf { it != w.temperature }?.let { a -> "${if (german) "Gef." else "Feels"} ${a}°" },
            ).joinToString(" · ")
        }.orEmpty(),
        weather?.icon ?: Icons.Rounded.Cloud,
        Color(0xFF38BDF8),
    )
    "DBF_DEPARTURES" -> GenericWidgetMeta(if (german) "Pendeln" else "Commute", eco.dbfFavoriteStations.ifBlank { if (german) "Live-Abfahrten" else "Live departures" }, Icons.Rounded.Train, Color(0xFFF59E0B))
    "CALENDAR" -> GenericWidgetMeta(if (german) "Kalender" else "Calendar", if (german) "Nächste Termine & Timer" else "Upcoming schedule & timers", Icons.Rounded.CalendarMonth, Color(0xFFFB7185))
    "FINANCE_HUB" -> GenericWidgetMeta("Finance Hub", if (german) "Portfolio & Watchlist" else "Portfolio & watchlist summary", Icons.Rounded.Savings, Color(0xFF4ADE80))
    "PAPERLESS_NGX" -> GenericWidgetMeta("Paperless", if (german) "Letzte Dokumente" else "Recent inbox documents", Icons.Rounded.Description, Color(0xFF2DD4BF))
    "SHIELD_DNS", "PRIVATE_DNS" -> GenericWidgetMeta("Private DNS", eco.shieldDnsDotHost.ifBlank { if (german) "Privater DNS-Schutz" else "Private DNS protection" }, Icons.Rounded.Security, Color(0xFF22D3EE))
    "OPENWRT" -> GenericWidgetMeta("OpenWrt", if (german) "Router-Status & WoL" else "Router telemetry & WoL", Icons.Rounded.Router, Color(0xFFFBBF24))
    "TAILSCALE" -> GenericWidgetMeta("Tailscale", if (german) "Mesh-Netzwerkstatus" else "Encrypted mesh status", Icons.Rounded.Dns, Color(0xFF818CF8))
    "LIVE_UPDATES" -> GenericWidgetMeta(if (german) "Live-Updates" else "Live Updates", if (german) "Hinweise, Pakete & Timer" else "Alerts, packages & timers", Icons.Rounded.NotificationsActive, Color(0xFFFB923C))
    "FLEET_STATUS" -> GenericWidgetMeta(if (german) "Flotte" else "Fleet Status", "TV, Desktop & Virtual Android", Icons.Rounded.Hub, Color(0xFF94A3B8))
    "CUSTOM_METRIC" -> GenericWidgetMeta(if (german) "Eigenes Widget" else "Custom Metric", if (german) "HA-Entitäten oder JSON-API" else "HA entities or JSON API", Icons.Rounded.Widgets, Color(0xFF38BDF8))
    else -> GenericWidgetMeta(id.replace('_', ' '), "Launcher Smart Widget", Icons.Rounded.Widgets, Color(0xFF93C5FD))
}

internal fun routeSmartWidgetTap(widgetId: String, ctx: PhoneSmartWidgetContext) {
    when (PhoneSmartWidgetHelpers.resolveTapTargetKey(widgetId)) {
        "smart_home" -> ctx.onOpenSmartHome()
        "media_player" -> ctx.onOpenMediaPlayer()
        "media_hub" -> ctx.onOpenMediaHub()
        "hermes" -> ctx.onOpenHermes()
        "at_a_glance" -> ctx.onOpenAtAGlance()
        "agents" -> ctx.onOpenOverlay(EcosystemOverlay.Agents())
        "notifications" -> ctx.onOpenOverlay(EcosystemOverlay.AiNotificationHub())
        "private_dns" -> ctx.onOpenOverlay(EcosystemOverlay.PrivateDns)
        "tailscale" -> ctx.onOpenOverlay(EcosystemOverlay.Tailscale)
        "dbf" -> ctx.onOpenOverlay(EcosystemOverlay.DbfDepartures)
        "integrations" -> ctx.onOpenOverlay(EcosystemOverlay.IntegrationsHub)
        "settings" -> ctx.onOpenSettings()
        else -> ctx.onOpenDiscover()
    }
}

internal fun buildPhoneSmartWidgetContext(
    haEntities: List<HaLiveEntity>,
    weather: WeatherReading?,
    playbackController: FaserfPlaybackController?,
    onToggleHaEntity: (HaLiveEntity) -> Unit,
    onOpenSmartHome: () -> Unit,
    onOpenMediaPlayer: () -> Unit,
    onOpenMediaHub: () -> Unit,
    onOpenCinemaItem: ((String) -> Unit)?,
    onOpenHermes: () -> Unit,
    onOpenDiscover: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenOverlay: (EcosystemOverlay) -> Unit,
): PhoneSmartWidgetContext = PhoneSmartWidgetContext(
    haEntities = haEntities, weather = weather, playbackController = playbackController,
    onToggleHaEntity = onToggleHaEntity, onOpenSmartHome = onOpenSmartHome,
    onOpenMediaPlayer = onOpenMediaPlayer, onOpenMediaHub = onOpenMediaHub,
    onOpenCinemaItem = onOpenCinemaItem, onOpenHermes = onOpenHermes,
    onOpenDiscover = onOpenDiscover, onOpenSettings = onOpenSettings,
    onOpenAtAGlance = onOpenSmartHome, onOpenOverlay = onOpenOverlay,
)
