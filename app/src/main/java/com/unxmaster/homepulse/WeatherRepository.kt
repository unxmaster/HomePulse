package com.unxmaster.homepulse

import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

data class City(val label: String, val latitude: Double, val longitude: Double) {
    val name get() = label.substringBefore(',')
}

data class Coordinates(val latitude: Double, val longitude: Double)
data class WeatherDetails(val feelsLike: Double? = null, val humidity: Int? = null, val windKph: Double? = null)

enum class ForecastPeriod(
    val field: String, variables: String, val probabilityField: String, val cloudField: String, horizon: String,
) {
    Hourly("hourly", "temperature_2m,weather_code,is_day", "precipitation_probability", "cloud_cover", "forecast_hours=24"),
    Daily(
        "daily", "weather_code,temperature_2m_min,temperature_2m_max", "precipitation_probability_max",
        "cloud_cover_mean", "forecast_days=7",
    );

    val query = "$field=$variables,$probabilityField,$cloudField&$horizon"
}

sealed interface ForecastEntry {
    val code: Int
    val precipitationProbability: Int?
    val cloudCover: Int?
}

data class ForecastDay(
    val date: LocalDate, override val code: Int, val low: Double, val high: Double,
    override val precipitationProbability: Int? = null,
    override val cloudCover: Int? = null,
) : ForecastEntry

data class ForecastHour(
    val time: LocalDateTime, override val code: Int, val celsius: Double, val daytime: Boolean,
    override val precipitationProbability: Int? = null,
    override val cloudCover: Int? = null,
) : ForecastEntry

fun Double.degrees(fahrenheit: Boolean) = (if (fahrenheit) this * 1.8 + 32 else this).roundToInt()

sealed interface Weather {
    enum class Refresh { Idle, Updating, Stale }

    data object Loading : Weather
    data object Unavailable : Weather
    data object QuotaExceeded : Weather
    data object PermissionRequired : Weather
    data object LocationUnavailable : Weather
    data class Current(
        val city: City?,
        val coordinates: Coordinates,
        val celsius: Double,
        val code: Int,
        val daytime: Boolean,
        val details: WeatherDetails = WeatherDetails(),
        val zone: ZoneId? = null,
        val locationName: String? = null,
        val refresh: Refresh = Refresh.Idle,
    ) : Weather
}

internal fun forecastWindows(zone: ZoneId?, now: () -> Instant = Instant::now) =
    minuteTicks { LocalDateTime.ofInstant(now(), zone ?: ZoneOffset.UTC) }
        .map { it.toLocalDate().atTime(it.hour, it.minute / 15 * 15) }
        .distinctUntilChanged()

class WeatherApiException(val status: Int) : IOException("Open-Meteo request failed ($status)")

class WeatherRepository(
    private val elapsedMillis: () -> Long = SystemClock::elapsedRealtime,
    private val fetch: suspend (String) -> String = ::download,
) {
    private data class Reading(val weather: Weather.Current, val receivedAt: Long)

    private val latest = AtomicReference<Reading?>()
    @Volatile private var retryAtMillis: Long? = null
    private fun cooldownMillis() = retryAtMillis?.let { (it - elapsedMillis()).coerceAtLeast(0) } ?: 0L

    suspend fun searchCities(query: String): List<City> {
        val name = URLEncoder.encode(query.trim(), "UTF-8")
        return request("https://geocoding-api.open-meteo.com/v1/search?name=$name&count=5") { json ->
            if (!json.has("results")) return@request emptyList()
            val results = json.getJSONArray("results")
            List(results.length()) { index ->
                val result = results.getJSONObject(index)
                val label = listOf(result.getString("name"), result.optString("admin1"), result.optString("country_code"))
                    .filter(String::isNotBlank).distinct().joinToString(", ")
                City(label, result.getDouble("latitude"), result.getDouble("longitude"))
            }
        }
    }

    fun current(
        city: City?,
        placeName: (suspend (Coordinates) -> String?)? = null,
        locate: (suspend () -> Coordinates?)? = null,
    ) = flow {
        if (city == null && locate == null) {
            emit(Weather.PermissionRequired)
            return@flow
        }
        var cached = latest.get()?.takeIf {
            it.weather.city == city && elapsedMillis() - it.receivedAt in 0..30.minutes.inWholeMilliseconds
        }?.weather
        if (cached == null) emit(Weather.Loading)
        var previous: Weather.Current? = null
        while (true) {
            val limited = cooldownMillis() > 0
            if (!limited) previous?.let { emit(it.copy(refresh = Weather.Refresh.Updating)) }
            val coordinates = when {
                city != null -> Coordinates(city.latitude, city.longitude)
                limited && previous == null && cached == null -> null
                else -> locate?.invoke()
            }
            // On restart, validate the location fix before showing any cached automatic reading.
            val matching = (previous ?: cached)?.takeIf { it.coordinates == coordinates }
            if (cached != null && !limited) {
                emit(matching?.copy(refresh = Weather.Refresh.Updating) ?: Weather.Loading)
            }
            cached = null
            val weather = when {
                limited -> Weather.QuotaExceeded
                coordinates == null -> Weather.LocationUnavailable
                else -> conditions(city, coordinates)
            }
            if (weather is Weather.Current) {
                previous = weather.copy(locationName = matching?.locationName)
                val reading = Reading(previous, elapsedMillis())
                latest.set(reading)
                emit(previous)
                // A slow or unavailable geocoder must not hold up the temperature.
                if (city == null && previous.locationName == null) {
                    val resolved = placeName?.invoke(weather.coordinates)
                    if (resolved != null) {
                        previous = weather.copy(locationName = resolved)
                        latest.compareAndSet(reading, reading.copy(weather = previous))
                        emit(previous)
                    }
                }
            } else {
                previous = matching
                emit(matching?.copy(refresh = Weather.Refresh.Stale) ?: weather)
            }
            when (weather) {
                Weather.Unavailable, Weather.LocationUnavailable -> delay(1.minutes)
                Weather.QuotaExceeded -> delay(cooldownMillis())
                else -> delay(15.minutes)
            }
        }
    }

    private suspend fun conditions(city: City?, coordinates: Coordinates): Weather = try {
        lookup(
            coordinates,
            "current=temperature_2m,weather_code,is_day,apparent_temperature,relative_humidity_2m,wind_speed_10m",
        ) { response ->
            val data = response.getJSONObject("current")
            Weather.Current(
                city, coordinates, data.getDouble("temperature_2m").temperature(),
                data.getInt("weather_code"), data.getInt("is_day").daytime(),
                WeatherDetails(
                    data.optDouble("apparent_temperature").takeIf(Double::isFinite),
                    data.optInt("relative_humidity_2m", -1).takeIf { it in 0..100 },
                    data.optDouble("wind_speed_10m").takeIf { it.isFinite() && it >= 0 },
                ),
                zone = response.optString("timezone").takeIf(String::isNotBlank)?.let(ZoneId::of),
            )
        }
    } catch (error: WeatherApiException) {
        if (error.status == 429) Weather.QuotaExceeded else Weather.Unavailable
    } catch (_: IOException) {
        Weather.Unavailable
    }

    suspend fun forecast(coordinates: Coordinates, period: ForecastPeriod): List<ForecastEntry> =
        lookup(coordinates, period.query) { response ->
            val data = response.getJSONObject(period.field)
            val times = data.getJSONArray("time")
            val codes = data.getJSONArray("weather_code")
            val probabilities = data.optJSONArray(period.probabilityField)
            val clouds = data.optJSONArray(period.cloudField)
            if (times.length() == 0) throw IOException("No forecast available")
            List(times.length()) { index ->
                val time = times.getString(index)
                val code = codes.getInt(index)
                val probability = probabilities?.optInt(index, -1)?.takeIf { it in 0..100 }
                val cloudCover = clouds?.optInt(index, -1)?.takeIf { it in 0..100 }
                when (period) {
                    ForecastPeriod.Daily -> ForecastDay(
                        LocalDate.parse(time), code,
                        data.getJSONArray("temperature_2m_min").getDouble(index).temperature(),
                        data.getJSONArray("temperature_2m_max").getDouble(index).temperature(),
                        probability, cloudCover,
                    )
                    ForecastPeriod.Hourly -> ForecastHour(
                        LocalDateTime.parse(time), code,
                        data.getJSONArray("temperature_2m").getDouble(index).temperature(),
                        data.getJSONArray("is_day").getInt(index).daytime(),
                        probability, cloudCover,
                    )
                }
            }
        }

    private suspend fun <T> lookup(point: Coordinates, query: String, parse: (JSONObject) -> T): T {
        if (cooldownMillis() > 0) throw WeatherApiException(429)
        val url = "https://api.open-meteo.com/v1/forecast?latitude=${point.latitude}&longitude=${point.longitude}" +
            "&models=best_match&timezone=auto&temperature_unit=celsius&wind_speed_unit=kmh&$query"
        return try {
            request(url, parse)
        } catch (error: WeatherApiException) {
            if (error.status == 429) retryAtMillis = elapsedMillis() + 60.minutes.inWholeMilliseconds
            throw error
        }
    }

    private suspend fun <T> request(url: String, parse: (JSONObject) -> T): T = withContext(Dispatchers.IO) {
        try {
            parse(JSONObject(fetch(url)))
        } catch (error: JSONException) {
            throw IOException("Invalid Open-Meteo response", error)
        } catch (error: DateTimeException) {
            throw IOException("Invalid forecast date", error)
        }
    }

    private fun Double.temperature() = takeIf(Double::isFinite) ?: throw IOException("Invalid temperature")

    private fun Int.daytime() = when (this) {
        0 -> false
        1 -> true
        else -> throw IOException("Invalid day/night flag")
    }
}

private fun download(url: String): String {
    val connection = URL(url).openConnection() as HttpURLConnection
    return try {
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.instanceFollowRedirects = false
        connection.useCaches = false
        val status = connection.responseCode
        if (status !in 200..299) throw WeatherApiException(status)
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}
