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
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

data class City(val label: String, val latitude: Double, val longitude: Double) {
    val name get() = label.substringBefore(',')
}

data class Coordinates(val latitude: Double, val longitude: Double)

sealed interface Weather {
    data object Loading : Weather
    data object Unavailable : Weather
    data object PermissionRequired : Weather
    data object LocationUnavailable : Weather
    data class Current(val city: City?, val celsius: Double, val code: Int, val daytime: Boolean) : Weather {
        fun degrees(fahrenheit: Boolean) = (if (fahrenheit) celsius * 1.8 + 32 else celsius).roundToInt()
    }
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
                "&current=temperature_2m,weather_code,is_day&temperature_unit=celsius"
            val weather = try {
                request(url) { json ->
                    val current = json.getJSONObject("current")
                    val temperature = current.getDouble("temperature_2m")
                    if (!temperature.isFinite()) throw IOException("Invalid temperature")
                    Weather.Current(city, temperature, current.getInt("weather_code"), current.getInt("is_day") == 1)
                }
            } catch (error: IOException) {
                Weather.Unavailable
            }
            emit(weather)
            delay(if (weather == Weather.Unavailable) 1.minutes else 15.minutes)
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
