// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import app.flick.tv.FlickApplication
import app.flick.tv.phone.PhoneSmartWidgetHelpers
import app.flick.tv.weather.WeatherReadingCache
import de.faserf.common.EcosystemConfigStore
import de.faserf.common.OsDateTimeFormat
import de.faserf.common.widgets.WidgetHealth
import de.faserf.common.widgets.WidgetMetric
import de.faserf.common.widgets.WidgetSnapshot
import java.util.Date

private const val WEATHER_STALE_MS = 30 * 60 * 1000L

/**
 * Builds cached snapshots for `WEATHER`, `HOME_CONTROLS`, and `AT_A_GLANCE`
 * so both launcher Bento tiles and system Glance AppWidgets stay hydrated.
 */
internal fun loadGlanceBaseSnapshots(
    context: Context,
    german: Boolean,
    existing: Map<SmartWidgetId, WidgetSnapshot>,
    nowMs: Long = System.currentTimeMillis(),
): Map<SmartWidgetId, WidgetSnapshot> {
    val result = LinkedHashMap<SmartWidgetId, WidgetSnapshot>()
    val eco = EcosystemConfigStore.get(context).current

    // 1) WEATHER
    val weatherPair = WidgetStructuredPersistence.loadWeather(context, "default")
        ?: WeatherReadingCache.load(context)
    val weatherReading = weatherPair?.first
    val weatherAtMs = weatherPair?.second ?: 0L
    val weatherStale = weatherReading != null && weatherAtMs > 0L && (nowMs - weatherAtMs) > WEATHER_STALE_MS
    val weatherBadge = weatherReading?.takeIf { it.highTemp != null && it.lowTemp != null }
        ?.let { "${it.highTemp}°/${it.lowTemp}°" }
        ?: if (weatherReading != null) "${weatherReading.temperature}°" else widgetFallbackBadge(SmartWidgetId.WEATHER, german)
    val weatherSub = when {
        weatherReading != null -> buildList {
            if (weatherReading.condition.label.isNotBlank()) add(weatherReading.condition.label)
            weatherReading.apparentTemp?.takeIf { it != weatherReading.temperature }?.let {
                add(if (german) "Gefühlt ${it}°" else "Feels ${it}°")
            }
            weatherReading.humidityPct?.let { add("${it}%") }
        }.joinToString(" · ")
        else -> widgetFallbackSubtitle(SmartWidgetId.WEATHER, german)
    }
    result[SmartWidgetId.WEATHER] = WidgetSnapshot(
        id = SmartWidgetId.WEATHER.toSnapshotId(),
        title = widgetFallbackTitle(SmartWidgetId.WEATHER, german),
        headline = weatherReading?.condition?.label.orEmpty(),
        subtitle = weatherSub,
        badge = weatherBadge,
        heroValue = weatherReading?.let { "${it.temperature}°" }.orEmpty(),
        metrics = buildList {
            weatherReading?.highTemp?.let { add(WidgetMetric("H", "${it}°")) }
            weatherReading?.lowTemp?.let { add(WidgetMetric("L", "${it}°")) }
            weatherReading?.windKmh?.let { add(WidgetMetric(if (german) "Wind" else "Wind", "${it} km/h")) }
        },
        health = when {
            weatherReading == null -> WidgetHealth.UNCONFIGURED
            weatherStale -> WidgetHealth.WARN
            else -> WidgetHealth.OK
        },
        updatedAtEpochMs = if (weatherAtMs > 0L) weatherAtMs else nowMs,
        isConfigured = weatherReading != null,
        isStale = weatherStale,
        cachedFallback = weatherStale,
        category = SmartWidgetId.WEATHER.category(),
        defaultSpan = SmartWidgetId.WEATHER.defaultSpanHint(),
    )

    // 2) HOME_CONTROLS (curated through HaEntityFilter for parity with Smart Home & Hub)
    val flickApp = context.applicationContext as? FlickApplication
    val rawHaEntities = runCatching { flickApp?.ecosystem?.haLiveRepo?.state?.value?.entities.orEmpty() }.getOrDefault(emptyList())
    val tuning = runCatching { flickApp?.ecosystem?.tuning?.current }.getOrNull()
    val haEntities = HaEntityFilter.curate(
        items = rawHaEntities,
        entityIdOf = { it.entityId },
        stateOf = { it.state },
        syncedCsv = "",
        pinnedCsv = tuning?.haPinnedEntities.orEmpty(),
        hiddenCsv = tuning?.haHiddenEntities.orEmpty(),
        showHidden = false,
        ignoreSyncedAllowlist = true,
        excludedPatternsCsv = tuning?.haExcludedPatterns.orEmpty(),
        isHaHiddenOf = { it.hiddenBy.isNotBlank() },
    )
    val featured = PhoneSmartWidgetHelpers.selectFeaturedHaEntities(haEntities, maxCount = 3)
    val activeLights = haEntities.count { it.domain == "light" && PhoneSmartWidgetHelpers.isEntityActive(it) }
    val activeTotal = haEntities.count {
        it.domain in setOf("light", "switch", "fan", "cover") && PhoneSmartWidgetHelpers.isEntityActive(it)
    }
    val homeSummary = when {
        haEntities.isEmpty() -> widgetFallbackSubtitle(SmartWidgetId.HOME_CONTROLS, german)
        activeLights > 0 -> if (german) "$activeLights Lichter an" else "$activeLights lights on"
        activeTotal > 0 -> if (german) "$activeTotal aktiv" else "$activeTotal active"
        else -> if (german) "Alles ruhig" else "All clear"
    }
    val homeLines = featured.map { ent ->
        val stateLabel = if (ent.domain == "climate" && ent.currentTemp.isNotBlank()) "${ent.currentTemp}°" else ent.state
        "${ent.name} · $stateLabel"
    }
    result[SmartWidgetId.HOME_CONTROLS] = WidgetSnapshot(
        id = SmartWidgetId.HOME_CONTROLS.toSnapshotId(),
        title = widgetFallbackTitle(SmartWidgetId.HOME_CONTROLS, german),
        headline = homeSummary,
        subtitle = if (eco.haConfigured) homeSummary else widgetFallbackSubtitle(SmartWidgetId.HOME_CONTROLS, german),
        badge = when {
            activeTotal > 0 -> if (german) "$activeTotal AN" else "$activeTotal ON"
            eco.haConfigured -> "HA"
            else -> if (german) "SETUP" else "SETUP"
        },
        heroValue = if (haEntities.isNotEmpty()) "$activeTotal" else "",
        extraLines = homeLines,
        health = when {
            haEntities.isNotEmpty() -> WidgetHealth.OK
            eco.haConfigured -> WidgetHealth.WARN
            else -> WidgetHealth.UNCONFIGURED
        },
        updatedAtEpochMs = nowMs,
        isConfigured = eco.haConfigured || haEntities.isNotEmpty(),
        category = SmartWidgetId.HOME_CONTROLS.category(),
        defaultSpan = SmartWidgetId.HOME_CONTROLS.defaultSpanHint(),
    )

    // 3) AT_A_GLANCE
    val dateStr = OsDateTimeFormat.formatShortDate(context, Date(nowMs))
    val liveTop = existing[SmartWidgetId.LIVE_UPDATES]?.extraLines?.firstOrNull().orEmpty()
    val aagHeadline = liveTop.ifBlank {
        weatherReading?.let { "${it.temperature}° · ${it.condition.label}".trim(' ', '·') }
            ?: homeSummary.takeIf { eco.haConfigured }
            ?: (if (german) "Alles ruhig" else "All clear")
    }
    result[SmartWidgetId.AT_A_GLANCE] = WidgetSnapshot(
        id = SmartWidgetId.AT_A_GLANCE.toSnapshotId(),
        title = dateStr,
        headline = aagHeadline,
        subtitle = weatherReading?.let { "${it.temperature}°" }.orEmpty(),
        badge = weatherReading?.let { "${it.temperature}°" } ?: if (liveTop.isNotBlank()) "LIVE" else "",
        heroValue = weatherReading?.let { "${it.temperature}°" }.orEmpty(),
        metrics = buildList {
            weatherReading?.let { add(WidgetMetric(if (german) "Wetter" else "Weather", "${it.temperature}°")) }
            if (activeLights > 0) add(WidgetMetric(if (german) "Lichter" else "Lights on", "$activeLights"))
            else if (activeTotal > 0) add(WidgetMetric(if (german) "Aktiv" else "On", "$activeTotal"))
        },
        health = WidgetHealth.OK,
        updatedAtEpochMs = nowMs,
        isConfigured = true,
        category = SmartWidgetId.AT_A_GLANCE.category(),
        defaultSpan = SmartWidgetId.AT_A_GLANCE.defaultSpanHint(),
    )

    return result
}
