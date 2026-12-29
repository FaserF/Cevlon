// SPDX-License-Identifier: MIT
package app.flick.tv.home

import android.content.Context
import app.flick.tv.weather.HourlyWeatherSlot
import app.flick.tv.weather.WeatherReading
import de.faserf.common.widgets.WidgetStructuredCache
import de.faserf.integration.transit.TransitDeparture
import de.faserf.integration.transit.TransitReachability
import de.faserf.integration.transit.TransitSeverity
import org.json.JSONArray
import org.json.JSONObject

/**
 * Structured last-known-good disk serialization for Weather readings and DB Transit boards
 * backed by `repo-template`'s atomic [WidgetStructuredCache].
 */
internal object WidgetStructuredPersistence {
    fun saveWeather(context: Context, locationKey: String, reading: WeatherReading, nowMs: Long = System.currentTimeMillis()) {
        val slots = JSONArray().apply {
            reading.hourlySlots.take(8).forEach { s ->
                put(JSONObject().put("h", s.hourLabel).put("t", s.temperature).put("c", s.code).put("p", s.precipProbPct))
            }
        }
        val json = JSONObject()
            .put("temp", reading.temperature)
            .put("code", reading.code)
            .put("day", reading.isDay)
            .apply {
                reading.apparentTemp?.let { put("app", it) }
                reading.highTemp?.let { put("hi", it) }
                reading.lowTemp?.let { put("lo", it) }
                reading.humidityPct?.let { put("hum", it) }
                reading.windKmh?.let { put("wind", it) }
                reading.uvIndex?.let { put("uv", it.toDouble()) }
                reading.aqiEuropean?.let { put("aqi", it) }
                reading.precipProbNextHour?.let { put("prec", it) }
                if (reading.sunriseIso.isNotBlank()) put("sr", reading.sunriseIso)
                if (reading.sunsetIso.isNotBlank()) put("ss", reading.sunsetIso)
                if (reading.derivedWarning.isNotBlank()) put("warn", reading.derivedWarning)
                put("slots", slots)
            }
            .toString()
        WidgetStructuredCache.saveWeather(context, locationKey, json, nowMs)
    }

    fun loadWeather(context: Context, locationKey: String): Pair<WeatherReading, Long>? {
        val cached = WidgetStructuredCache.loadWeather(context, locationKey) ?: return null
        return runCatching {
            val o = JSONObject(cached.payloadJson)
            val slotsArr = o.optJSONArray("slots") ?: JSONArray()
            val slots = buildList {
                for (i in 0 until slotsArr.length()) {
                    val s = slotsArr.optJSONObject(i) ?: continue
                    add(HourlyWeatherSlot(s.optString("h"), s.optInt("t"), s.optInt("c"), s.optInt("p")))
                }
            }
            val reading = WeatherReading(
                temperature = o.optInt("temp"),
                code = o.optInt("code"),
                isDay = o.optBoolean("day", true),
                apparentTemp = if (o.has("app")) o.optInt("app") else null,
                highTemp = if (o.has("hi")) o.optInt("hi") else null,
                lowTemp = if (o.has("lo")) o.optInt("lo") else null,
                humidityPct = if (o.has("hum")) o.optInt("hum") else null,
                windKmh = if (o.has("wind")) o.optInt("wind") else null,
                uvIndex = if (o.has("uv")) o.optDouble("uv").toFloat() else null,
                aqiEuropean = if (o.has("aqi")) o.optInt("aqi") else null,
                precipProbNextHour = if (o.has("prec")) o.optInt("prec") else null,
                sunriseIso = o.optString("sr"),
                sunsetIso = o.optString("ss"),
                hourlySlots = slots,
                derivedWarning = o.optString("warn"),
            )
            reading to cached.updatedAtEpochMs
        }.getOrNull()
    }

    fun saveTransit(context: Context, station: String, departures: List<TransitDeparture>, nowMs: Long = System.currentTimeMillis()) {
        if (departures.isEmpty()) return
        val arr = JSONArray().apply {
            departures.take(8).forEach { d ->
                put(
                    JSONObject()
                        .put("train", d.train)
                        .put("dest", d.destination)
                        .put("plat", d.platform)
                        .put("schedPlat", d.scheduledPlatform)
                        .put("sched", d.scheduledDeparture)
                        .put("delay", d.delayDepartureMinutes)
                        .put("delayArr", d.delayArrivalMinutes)
                        .apply { d.minutesUntilDeparture?.let { put("min", it) } }
                        .put("canc", d.isCancelled),
                )
            }
        }
        val json = JSONObject().put("station", station).put("deps", arr).toString()
        WidgetStructuredCache.saveTransit(context, station, json, nowMs)
    }

    fun loadTransit(context: Context, station: String): Pair<List<TransitDeparture>, Long>? {
        val cached = WidgetStructuredCache.loadTransit(context, station) ?: return null
        return runCatching {
            val o = JSONObject(cached.payloadJson)
            val arr = o.optJSONArray("deps") ?: JSONArray()
            val list = buildList {
                for (i in 0 until arr.length()) {
                    val d = arr.optJSONObject(i) ?: continue
                    add(
                        TransitDeparture(
                            train = d.optString("train"),
                            destination = d.optString("dest"),
                            platform = d.optString("plat"),
                            scheduledPlatform = d.optString("schedPlat"),
                            scheduledDeparture = d.optString("sched"),
                            delayDepartureMinutes = d.optInt("delay", 0),
                            delayArrivalMinutes = d.optInt("delayArr", 0),
                            minutesUntilDeparture = if (d.has("min")) d.optInt("min") else null,
                            isCancelled = d.optBoolean("canc", false),
                        ),
                    )
                }
            }
            if (list.isEmpty()) null else list to cached.updatedAtEpochMs
        }.getOrNull()
    }
}
