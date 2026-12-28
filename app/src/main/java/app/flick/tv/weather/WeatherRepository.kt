package app.flick.tv.weather

import app.flick.tv.platform.closeAsync
import de.faserf.weather.OpenMeteoClient
import de.faserf.weather.OpenMeteoParsers
import de.faserf.weather.WeatherLocation as CoreWeatherLocation
import de.faserf.weather.WeatherReading as CoreWeatherReading
import java.util.concurrent.atomic.AtomicBoolean
import org.json.JSONObject

class WeatherRepository {
    private val httpClient = de.faserf.ecosystem.http.FaserfHttpPool.client(callTimeoutMs = 8_000, followRedirects = false)
    private val delegate = OpenMeteoClient(client = httpClient)
    private val closed = AtomicBoolean()

    suspend fun search(query: String): List<PlaceResult> {
        check(!closed.get()) { "Weather is closed" }
        return delegate.search(query).map {
            PlaceResult(name = it.name, region = it.region, latitude = it.latitude, longitude = it.longitude)
        }
    }

    suspend fun conditions(location: WeatherLocation): WeatherReading {
        check(!closed.get()) { "Weather is closed" }
        val reading = delegate.conditions(
            CoreWeatherLocation(location.latitude, location.longitude, location.name, location.fahrenheit),
        )
        return reading.toAppModel()
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            delegate.close()
            httpClient.closeAsync()
        }
    }
}

private fun CoreWeatherReading.toAppModel(): WeatherReading = WeatherReading(
    temperature = temperature,
    code = code,
    isDay = isDay,
    apparentTemp = apparentTemp,
    highTemp = highTemp,
    lowTemp = lowTemp,
    humidityPct = humidityPct,
    windKmh = windKmh,
    uvIndex = uvIndex,
    aqiEuropean = aqiEuropean,
    precipProbNextHour = precipProbNextHour,
    sunriseIso = sunriseIso,
    sunsetIso = sunsetIso,
    hourlySlots = hourlySlots.map { HourlyWeatherSlot(it.hourLabel, it.temperature, it.code, it.precipProbPct) },
    derivedWarning = derivedWarning,
)

/** Reject incomplete readings so refresh can retain the last known conditions. */
internal fun parseConditions(current: JSONObject): WeatherReading =
    OpenMeteoParsers.parseConditions(current).toAppModel()

internal fun parseExtendedConditions(
    root: JSONObject,
    aqiEuropean: Int? = null,
    fahrenheit: Boolean = false,
): WeatherReading = OpenMeteoParsers.parseExtendedConditions(root, aqiEuropean, fahrenheit).toAppModel()

internal fun deriveWeatherWarning(
    temp: Int,
    code: Int,
    uv: Float?,
    aqi: Int?,
    precipNextHour: Int?,
    fahrenheit: Boolean,
): String = OpenMeteoParsers.deriveWeatherWarning(temp, code, uv, aqi, precipNextHour, fahrenheit)
