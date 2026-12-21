package com.unxmaster.homepulse

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.time.DateTimeException
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

data class City(val label: String, val latitude: Double, val longitude: Double) {
    val name get() = label.substringBefore(',')
}

data class Coordinates(val latitude: Double, val longitude: Double)
data class Condition(val type: String, val description: String)
data class WeatherDetails(val feelsLike: Double? = null, val humidity: Int? = null, val windKph: Double? = null)

enum class ForecastPeriod(val unit: String, val count: Int, val field: String) {
    Daily("days", 7, "forecastDays"),
    Hourly("hours", 24, "forecastHours"),
}

sealed interface ForecastEntry {
    val condition: Condition
}

data class ForecastDay(
    val date: LocalDate, override val condition: Condition, val low: Double, val high: Double,
) : ForecastEntry

data class ForecastHour(
    val time: LocalDateTime, override val condition: Condition, val celsius: Double, val daytime: Boolean,
) : ForecastEntry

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

    suspend fun forecast(coordinates: Coordinates, period: ForecastPeriod): List<ForecastEntry> {
        try {
            val options = "&${period.unit}=${period.count}&pageSize=${period.count}"
            val entries = lookup("forecast/${period.unit}", coordinates, options).getJSONArray(period.field)
            if (entries.length() == 0) throw IOException("No forecast available")
            return List(entries.length()) { index ->
                val entry = entries.getJSONObject(index)
                when (period) {
                    ForecastPeriod.Daily -> entry.forecastDay()
                    ForecastPeriod.Hourly -> entry.forecastHour()
                }
            }
        } catch (error: JSONException) {
            throw IOException("Invalid Google Weather forecast", error)
        } catch (error: DateTimeException) {
            throw IOException("Invalid forecast date", error)
        }
    }

    private fun JSONObject.date() = LocalDate.of(getInt("year"), getInt("month"), getInt("day"))

    private fun JSONObject.forecastDay(): ForecastDay {
        val period = optJSONObject("fullDayForecast") ?: optJSONObject("daytimeForecast")
            ?: getJSONObject("nighttimeForecast")
        return ForecastDay(
            getJSONObject("displayDate").date(), period.condition(),
            getJSONObject("minTemperature").celsius(), getJSONObject("maxTemperature").celsius(),
        )
    }

    private fun JSONObject.forecastHour(): ForecastHour {
        // Google supplies local civil time and can omit zero-valued fields at midnight.
        val time = getJSONObject("displayDateTime").run {
            date().atTime(if (has("hours")) getInt("hours") else 0, if (has("minutes")) getInt("minutes") else 0)
        }
        return ForecastHour(time, condition(), getJSONObject("temperature").celsius(), getBoolean("isDaytime"))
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
