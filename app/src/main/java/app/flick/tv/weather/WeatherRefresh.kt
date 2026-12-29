// SPDX-License-Identifier: MIT
package app.flick.tv.weather

import android.content.Context
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import org.json.JSONObject

private const val RefreshIntervalMillis = 600_000L
private const val FirstRetryMillis = 30_000L
private const val WEATHER_CACHE_PREFS = "faserf_weather_cache_v1"
private const val KEY_JSON = "last_reading_json"
private const val KEY_AT_MS = "last_reading_at_ms"

internal fun computeInitialWeatherDelayMs(
    lastUpdatedAtMs: Long,
    nowMs: Long = System.currentTimeMillis(),
    intervalMs: Long = RefreshIntervalMillis,
): Long {
    if (lastUpdatedAtMs <= 0L) return 0L
    val ageMs = nowMs - lastUpdatedAtMs
    return if (ageMs in 0L until intervalMs) (intervalMs - ageMs) else 0L
}

/** Retries temporary failures with backoff while retaining the last successful reading and reporting errors. */
internal suspend fun refreshWeather(
    load: suspend () -> WeatherReading,
    onReading: (WeatherReading) -> Unit,
    onError: (String?) -> Unit = {},
    initialLastUpdatedAtMs: Long = 0L,
) {
    val initialWaitMs = computeInitialWeatherDelayMs(initialLastUpdatedAtMs)
    if (initialWaitMs > 0L) delay(initialWaitMs)
    var retryMillis = FirstRetryMillis
    while (true) {
        app.flick.tv.platform.TvIdlePowerController.awaitActive()
        val reading = try {
            load()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (err: Exception) {
            onError(err.message?.takeIf(String::isNotBlank) ?: err.javaClass.simpleName)
            delay(retryMillis)
            retryMillis = (retryMillis * 2).coerceAtMost(RefreshIntervalMillis)
            continue
        }
        currentCoroutineContext().ensureActive()
        onError(null)
        onReading(reading)
        retryMillis = FirstRetryMillis
        delay(RefreshIntervalMillis)
    }
}

/** Disk cache preserving last-known weather across cold starts and offline periods. */
internal object WeatherReadingCache {
    fun save(context: Context, reading: WeatherReading, savedAtMs: Long = System.currentTimeMillis()) {
        val obj = JSONObject()
            .put("temperature", reading.temperature)
            .put("code", reading.code)
            .put("isDay", reading.isDay)
        reading.apparentTemp?.let { obj.put("apparentTemp", it) }
        reading.highTemp?.let { obj.put("highTemp", it) }
        reading.lowTemp?.let { obj.put("lowTemp", it) }
        reading.humidityPct?.let { obj.put("humidityPct", it) }
        reading.windKmh?.let { obj.put("windKmh", it) }
        context.applicationContext.getSharedPreferences(WEATHER_CACHE_PREFS, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_JSON, obj.toString())
            .putLong(KEY_AT_MS, savedAtMs)
            .apply()
        app.flick.tv.home.WidgetStructuredPersistence.saveWeather(context, "default", reading, savedAtMs)
        app.flick.tv.widgets.glance.requestGlanceWeatherUpdate(context)
    }

    fun load(context: Context): Pair<WeatherReading, Long>? = runCatching {
        val sp = context.applicationContext.getSharedPreferences(WEATHER_CACHE_PREFS, Context.MODE_PRIVATE)
        val raw = sp.getString(KEY_JSON, null) ?: return@runCatching null
        val atMs = sp.getLong(KEY_AT_MS, 0L)
        val obj = JSONObject(raw)
        val reading = WeatherReading(
            temperature = obj.getInt("temperature"),
            code = obj.getInt("code"),
            isDay = obj.optBoolean("isDay", true),
            apparentTemp = if (obj.has("apparentTemp")) obj.optInt("apparentTemp") else null,
            highTemp = if (obj.has("highTemp")) obj.optInt("highTemp") else null,
            lowTemp = if (obj.has("lowTemp")) obj.optInt("lowTemp") else null,
            humidityPct = if (obj.has("humidityPct")) obj.optInt("humidityPct") else null,
            windKmh = if (obj.has("windKmh")) obj.optInt("windKmh") else null,
        )
        reading to atMs
    }.getOrNull()
}
