package com.unxmaster.homepulse

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDate
import java.time.format.DateTimeParseException
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

data class City(val label: String, val latitude: Double, val longitude: Double) {
    val name get() = label.substringBefore(',')
}

data class Coordinates(val latitude: Double, val longitude: Double)

data class ForecastDay(val date: LocalDate, val code: Int, val low: Double, val high: Double)

data class WeatherDetails(
    val feelsLike: Double,
    val humidity: Int,
    val windKph: Double,
    val days: List<ForecastDay>,
)

fun Double.degrees(fahrenheit: Boolean) = (if (fahrenheit) this * 1.8 + 32 else this).roundToInt()

sealed interface Weather {
    data object Loading : Weather
    data object Unavailable : Weather
    data object PermissionRequired : Weather
    data object LocationUnavailable : Weather
    data class Current(
        val city: City?,
        val celsius: Double,
        val code: Int,
        val daytime: Boolean,
        val details: WeatherDetails? = null,
    ) : Weather
}

class WeatherRepository(private val fetch: suspend (String) -> String = ::download) {
    suspend fun search(query: String): List<City> {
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
            val coordinates = city?.let { Coordinates(it.latitude, it.longitude) } ?: locate?.invoke()
            if (coordinates == null) {
                emit(Weather.LocationUnavailable)
                delay(1.minutes)
                continue
            }
            val url = "https://api.open-meteo.com/v1/forecast?latitude=${coordinates.latitude}&longitude=${coordinates.longitude}" +
                "&current=temperature_2m,weather_code,is_day,apparent_temperature,relative_humidity_2m,wind_speed_10m" +
                "&daily=weather_code,temperature_2m_min,temperature_2m_max&forecast_days=7&timezone=auto" +
                "&temperature_unit=celsius&wind_speed_unit=kmh"
            val weather = try {
                request(url) { json ->
                    val current = json.getJSONObject("current")
                    val temperature = current.getDouble("temperature_2m")
                    if (!temperature.isFinite()) throw IOException("Invalid temperature")
                    Weather.Current(
                        city, temperature, current.getInt("weather_code"), current.getInt("is_day") == 1,
                        details = details(current, json.optJSONObject("daily")),
                    )
                }
            } catch (error: IOException) {
                Weather.Unavailable
            }
            emit(weather)
            delay(if (weather == Weather.Unavailable) 1.minutes else 15.minutes)
        }
    }

    // A partial forecast shouldn't prevent the clock from showing valid current conditions.
    private fun details(current: JSONObject, daily: JSONObject?): WeatherDetails? {
        if (daily == null) return null
        return try {
            val dates = daily.getJSONArray("time")
            val codes = daily.getJSONArray("weather_code")
            val lows = daily.getJSONArray("temperature_2m_min")
            val highs = daily.getJSONArray("temperature_2m_max")
            val feelsLike = current.getDouble("apparent_temperature")
            val wind = current.getDouble("wind_speed_10m")
            if (!feelsLike.isFinite() || !wind.isFinite() || dates.length() == 0) return null
            val days = List(dates.length()) { index ->
                val low = lows.getDouble(index)
                val high = highs.getDouble(index)
                if (!low.isFinite() || !high.isFinite()) return null
                ForecastDay(LocalDate.parse(dates.getString(index)), codes.getInt(index), low, high)
            }
            WeatherDetails(feelsLike, current.getInt("relative_humidity_2m"), wind, days)
        } catch (_: JSONException) {
            null
        } catch (_: DateTimeParseException) {
            null
        }
    }

    private suspend fun <T> request(url: String, parse: (JSONObject) -> T): T {
        try {
            return parse(JSONObject(fetch(url)))
        } catch (error: JSONException) {
            throw IOException("Invalid Open-Meteo response", error)
        }
    }
}

private suspend fun download(url: String) = withContext(Dispatchers.IO) {
    val connection = URL(url).openConnection() as HttpURLConnection
    try {
        connection.connectTimeout = 8_000
        connection.readTimeout = 8_000
        connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}
