package com.unxmaster.homepulse

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.DateTimeException
import java.time.LocalDate
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

data class City(val label: String, val latitude: Double, val longitude: Double) {
    val name get() = label.substringBefore(',')
}

data class Coordinates(val latitude: Double, val longitude: Double)
data class Condition(val type: String, val description: String)
data class ForecastDay(val date: LocalDate, val condition: Condition, val low: Double, val high: Double)
data class WeatherDetails(val feelsLike: Double? = null, val humidity: Int? = null, val windKph: Double? = null)

fun Double.degrees(fahrenheit: Boolean) = (if (fahrenheit) this * 1.8 + 32 else this).roundToInt()

sealed interface Weather {
    data object Loading : Weather
    data object Unavailable : Weather
    data object KeyRequired : Weather
    data object KeyRejected : Weather
    data object QuotaExceeded : Weather
    data object PermissionRequired : Weather
    data object LocationUnavailable : Weather
    data class Current(
        val city: City?,
        val coordinates: Coordinates,
        val celsius: Double,
        val condition: Condition,
        val daytime: Boolean,
        val timeZone: String,
        val details: WeatherDetails = WeatherDetails(),
    ) : Weather
}

class WeatherApiException(val status: Int) : IOException("Google Weather request failed ($status)")
class WeatherKeyException(cause: Exception) : IOException("Cannot access the saved weather key", cause)

class WeatherRepository(private val fetch: suspend (String) -> String) {
    fun current(city: City?, locate: (suspend () -> Coordinates?)? = null) = flow {
        if (city == null && locate == null) {
            emit(Weather.PermissionRequired)
            return@flow
        }
        emit(Weather.Loading)
        while (true) {
            val coordinates = city?.let { Coordinates(it.latitude, it.longitude) } ?: locate?.invoke()
            val weather = if (coordinates == null) Weather.LocationUnavailable else conditions(city, coordinates)
            emit(weather)
            when (weather) {
                Weather.KeyRejected -> return@flow
                Weather.Unavailable, Weather.LocationUnavailable -> delay(1.minutes)
                Weather.QuotaExceeded -> delay(60.minutes)
                else -> delay(15.minutes)
            }
        }
    }

    private suspend fun conditions(city: City?, coordinates: Coordinates): Weather = try {
        val json = lookup("currentConditions", coordinates)
        val wind = json.optJSONObject("wind")?.optJSONObject("speed")
        val details = WeatherDetails(
            json.optJSONObject("feelsLikeTemperature")?.celsiusOrNull(),
            json.optInt("relativeHumidity", -1).takeIf { it in 0..100 },
            wind?.takeIf { it.optString("unit") == "KILOMETERS_PER_HOUR" }
                ?.optDouble("value")?.takeIf { it.isFinite() && it >= 0 },
        )
        Weather.Current(
            city, coordinates, json.getJSONObject("temperature").celsius(), json.condition(),
            json.getBoolean("isDaytime"), json.getJSONObject("timeZone").getString("id"), details,
        )
    } catch (error: WeatherApiException) {
        when (error.status) {
            400, 401, 403 -> Weather.KeyRejected
            429 -> Weather.QuotaExceeded
            else -> Weather.Unavailable
        }
    } catch (_: WeatherKeyException) {
        Weather.KeyRejected
    } catch (_: IOException) {
        Weather.Unavailable
    } catch (_: JSONException) {
        Weather.Unavailable
    }

    suspend fun forecast(coordinates: Coordinates): List<ForecastDay> {
        try {
            val days = lookup("forecast/days", coordinates, "&days=7&pageSize=7").getJSONArray("forecastDays")
            if (days.length() == 0) throw IOException("No forecast available")
            return List(days.length()) { index ->
                val day = days.getJSONObject(index)
                val date = day.getJSONObject("displayDate")
                val period = day.optJSONObject("fullDayForecast") ?: day.optJSONObject("daytimeForecast")
                    ?: day.getJSONObject("nighttimeForecast")
                ForecastDay(
                    LocalDate.of(date.getInt("year"), date.getInt("month"), date.getInt("day")),
                    period.condition(), day.getJSONObject("minTemperature").celsius(),
                    day.getJSONObject("maxTemperature").celsius(),
                )
            }
        } catch (error: JSONException) {
            throw IOException("Invalid Google Weather forecast", error)
        } catch (error: DateTimeException) {
            throw IOException("Invalid forecast date", error)
        }
    }

    private suspend fun lookup(endpoint: String, point: Coordinates, options: String = ""): JSONObject {
        val url = "https://weather.googleapis.com/v1/$endpoint:lookup" +
            "?location.latitude=${point.latitude}&location.longitude=${point.longitude}" +
            "&unitsSystem=METRIC&languageCode=${Locale.getDefault().toLanguageTag()}$options"
        return JSONObject(fetch(url))
    }

    private fun JSONObject.celsiusOrNull() =
        optDouble("degrees").takeIf { it.isFinite() && optString("unit") == "CELSIUS" }

    private fun JSONObject.celsius() = celsiusOrNull() ?: throw IOException("Invalid temperature")

    private fun JSONObject.condition(): Condition {
        val value = getJSONObject("weatherCondition")
        val text = value.getJSONObject("description").getString("text")
        if (text.isBlank() || text == "null") throw IOException("Missing weather description")
        return Condition(value.optString("type"), text)
    }
}
