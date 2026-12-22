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
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

data class City(val label: String, val latitude: Double, val longitude: Double) {
    val name get() = label.substringBefore(',')
}

data class Coordinates(val latitude: Double, val longitude: Double)
data class WeatherDetails(val feelsLike: Double? = null, val humidity: Int? = null, val windKph: Double? = null)

enum class ForecastPeriod(val field: String, val query: String) {
    Daily("daily", "daily=weather_code,temperature_2m_min,temperature_2m_max&forecast_days=7"),
    Hourly("hourly", "hourly=temperature_2m,weather_code,is_day&forecast_hours=24"),
}

sealed interface ForecastEntry {
    val code: Int
}

data class ForecastDay(
    val date: LocalDate, override val code: Int, val low: Double, val high: Double,
) : ForecastEntry

data class ForecastHour(
    val time: LocalDateTime, override val code: Int, val celsius: Double, val daytime: Boolean,
) : ForecastEntry

fun Double.degrees(fahrenheit: Boolean) = (if (fahrenheit) this * 1.8 + 32 else this).roundToInt()

sealed interface Weather {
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

    fun current(city: City?, locate: (suspend () -> Coordinates?)? = null) = flow {
        if (city == null && locate == null) {
            emit(Weather.PermissionRequired)
            return@flow
        }
        emit(Weather.Loading)
        while (true) {
            val weather = if (cooldownMillis() > 0) {
                Weather.QuotaExceeded
            } else {
                val coordinates = city?.let { Coordinates(it.latitude, it.longitude) } ?: locate?.invoke()
                if (coordinates == null) Weather.LocationUnavailable else conditions(city, coordinates)
            }
            emit(weather)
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
            if (times.length() == 0) throw IOException("No forecast available")
            List(times.length()) { index ->
                val time = times.getString(index)
                val code = codes.getInt(index)
                when (period) {
                    ForecastPeriod.Daily -> ForecastDay(
                        LocalDate.parse(time), code,
                        data.getJSONArray("temperature_2m_min").getDouble(index).temperature(),
                        data.getJSONArray("temperature_2m_max").getDouble(index).temperature(),
                    )
                    ForecastPeriod.Hourly -> ForecastHour(
                        LocalDateTime.parse(time), code,
                        data.getJSONArray("temperature_2m").getDouble(index).temperature(),
                        data.getJSONArray("is_day").getInt(index).daytime(),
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
