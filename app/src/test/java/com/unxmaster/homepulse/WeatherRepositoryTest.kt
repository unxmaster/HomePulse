package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class WeatherRepositoryTest {
    private val city = City("Paris, FR", 48.85, 2.35)
    private val paris = Coordinates(48.85, 2.35)
    private val current = Weather.Current(
        city, paris, 7.4, Condition("RAIN", "Pluie"), false, "Europe/Paris", WeatherDetails(3.6, 78, 18.5),
    )
    private val rain = """{
        "timeZone":{"id":"Europe/Paris"},"isDaytime":false,
        "weatherCondition":{"type":"RAIN","description":{"text":"Pluie","languageCode":"fr"}},
        "temperature":{"degrees":7.4,"unit":"CELSIUS"},
        "feelsLikeTemperature":{"degrees":3.6,"unit":"CELSIUS"},"relativeHumidity":78,
        "wind":{"speed":{"value":18.5,"unit":"KILOMETERS_PER_HOUR"}}
    }"""
    private val forecast = """{
        "forecastDays":[
            {"displayDate":{"year":2026,"month":12,"day":31},
             "daytimeForecast":{"weatherCondition":{"type":"RAIN","description":{"text":"Pluie"}}},
             "minTemperature":{"degrees":2,"unit":"CELSIUS"},"maxTemperature":{"degrees":8,"unit":"CELSIUS"}},
            {"displayDate":{"year":2027,"month":1,"day":1},
             "daytimeForecast":{"weatherCondition":{"type":"CLEAR","description":{"text":"Sunny"}}},
             "minTemperature":{"degrees":-1,"unit":"CELSIUS"},"maxTemperature":{"degrees":6,"unit":"CELSIUS"}}
        ]
    }"""
    private val hourly = """{
        "forecastHours":[
            {"displayDateTime":{"year":2026,"month":12,"day":31,"hours":23,"utcOffset":"3600s"},
             "weatherCondition":{"type":"RAIN","description":{"text":"Pluie"}},
             "isDaytime":false,"temperature":{"degrees":7.4,"unit":"CELSIUS"}},
            {"displayDateTime":{"year":2027,"month":1,"day":1,"utcOffset":"3600s"},
             "weatherCondition":{"type":"CLEAR","description":{"text":"Clear"}},
             "isDaytime":false,"temperature":{"degrees":0,"unit":"CELSIUS"}}
        ]
    }"""

    @Test
    fun `missing optional details do not hide current conditions or invent zero measurements`() = runTest {
        val repository = WeatherRepository {
            rain.replace("3.6", "null").replace("78", "null").replace("KILOMETERS_PER_HOUR", "MILES_PER_HOUR")
        }
        assertEquals(current.copy(details = WeatherDetails()), repository.current(city).first { it != Weather.Loading })
    }

    @Test
    fun `weather follows selected coordinates and refreshes every fifteen minutes`() = runTest {
        val repository = WeatherRepository { url ->
            assertTrue(url.startsWith("https://weather.googleapis.com/v1/currentConditions:lookup?"))
            assertTrue(url.contains("location.latitude=48.85&location.longitude=2.35&unitsSystem=METRIC"))
            assertFalse(url.contains("key="))
            rain
        }
        val weather = repository.current(city) { error("A saved city must bypass device location") }
        assertEquals(listOf(Weather.Loading, current, current), weather.take(3).toList())
        assertEquals(900_000L, currentTime)
        assertEquals(7, current.celsius.degrees(false))
        assertEquals(45, current.celsius.degrees(true))
    }

    @Test
    fun `forecast is fetched on demand for the displayed coordinates and local dates`() = runTest {
        val repository = WeatherRepository { url ->
            assertTrue(url.startsWith("https://weather.googleapis.com/v1/forecast/days:lookup?"))
            assertTrue(url.contains("location.latitude=48.85&location.longitude=2.35&unitsSystem=METRIC"))
            assertTrue(url.contains("days=7&pageSize=7"))
            assertFalse(url.contains("key="))
            forecast
        }
        val days = listOf(
            ForecastDay(LocalDate.of(2026, 12, 31), current.condition, 2.0, 8.0),
            ForecastDay(LocalDate.of(2027, 1, 1), Condition("CLEAR", "Sunny"), -1.0, 6.0),
        )
        assertEquals(days, repository.forecast(current.coordinates, ForecastPeriod.Daily))
        val fullDay = WeatherRepository { forecast.replace("daytimeForecast", "fullDayForecast") }
        assertEquals(days, fullDay.forecast(current.coordinates, ForecastPeriod.Daily))
    }

    @Test
    fun `hourly requests one day for the displayed location and keeps local midnight in order`() = runTest {
        val repository = WeatherRepository { url ->
            assertTrue(url.startsWith("https://weather.googleapis.com/v1/forecast/hours:lookup?"))
            assertTrue(url.contains("location.latitude=48.85&location.longitude=2.35&unitsSystem=METRIC"))
            assertTrue(url.contains("hours=24&pageSize=24"))
            assertFalse(url.contains("key="))
            hourly
        }
        val date = LocalDate.of(2026, 12, 31)
        assertEquals(
            listOf(
                ForecastHour(date.atTime(23, 0), current.condition, 7.4, false),
                ForecastHour(date.plusDays(1).atStartOfDay(), Condition("CLEAR", "Clear"), 0.0, false),
            ),
            repository.forecast(current.coordinates, ForecastPeriod.Hourly),
        )
    }

    @Test
    fun `empty or invalid hours do not prevent loading the daily tab`() = runTest {
        for (broken in listOf("""{"forecastHours":[]}""", hourly.replace(":23,", ":25,"), hourly.replace("7.4", "null"))) {
            val repository = WeatherRepository { url -> if ("forecast/hours" in url) broken else forecast }
            val error = runCatching { repository.forecast(paris, ForecastPeriod.Hourly) }.exceptionOrNull()
            assertTrue(error is IOException)
            assertEquals(2, repository.forecast(paris, ForecastPeriod.Daily).size)
        }
    }

    @Test
    fun `invalid daily readings and dates fail independently from current weather`() = runTest {
        for (broken in listOf(forecast.replace("-1,", "null,"), forecast.replace(":31}", ":32}"))) {
            val repository = WeatherRepository { url -> if ("forecast/days" in url) broken else rain }
            assertEquals(current, repository.current(city).first { it != Weather.Loading })
            val error = runCatching { repository.forecast(current.coordinates, ForecastPeriod.Daily) }.exceptionOrNull()
            assertTrue(error is IOException)
        }
    }

    @Test
    fun `automatic weather uses a new fix on each refresh without saving a city`() = runTest {
        val london = Coordinates(51.5, -0.12)
        val fixes = listOf(paris, london).iterator()
        val requests = mutableListOf<String>()
        val repository = WeatherRepository { url ->
            requests += url.substringAfter('?').substringBefore("&unitsSystem")
            rain
        }
        val weather = repository.current(BoardSettings().city) { fixes.next() }
        val local = current.copy(city = null)
        assertEquals(listOf(Weather.Loading, local, local.copy(coordinates = london)), weather.take(3).toList())
        assertEquals(
            listOf("location.latitude=48.85&location.longitude=2.35", "location.latitude=51.5&location.longitude=-0.12"),
            requests,
        )
        assertEquals(900_000L, currentTime)
    }

    @Test
    fun `missing permission does not fetch and still allows manual weather`() = runTest {
        val requests = mutableListOf<String>()
        val repository = WeatherRepository { url -> requests += url; rain }
        assertEquals(listOf(Weather.PermissionRequired), repository.current(null).toList())
        assertTrue(requests.isEmpty())
        assertEquals(current, repository.current(city).first { it != Weather.Loading })
        assertEquals(1, requests.size)
    }

    @Test
    fun `unavailable location retries without sending a fallback coordinate`() = runTest {
        var attempt = 0
        val repository = WeatherRepository { url ->
            assertEquals(60_000L, currentTime)
            assertTrue(url.contains("location.latitude=48.85&location.longitude=2.35&"))
            rain
        }
        val weather = repository.current(null) { if (++attempt == 1) null else paris }
        assertEquals(
            listOf(Weather.Loading, Weather.LocationUnavailable, current.copy(city = null)),
            weather.take(3).toList(),
        )
    }

    @Test
    fun `offline and malformed responses are unavailable until a successful retry`() = runTest {
        var attempt = 0
        val repository = WeatherRepository {
            when (++attempt) {
                1 -> throw IOException("offline")
                2 -> rain.replace("7.4", "null")
                3 -> rain.replace("CELSIUS", "FAHRENHEIT")
                4 -> "{}"
                else -> rain
            }
        }
        assertEquals(
            listOf(Weather.Loading) + List(4) { Weather.Unavailable } + current,
            repository.current(city).take(6).toList(),
        )
        assertEquals(240_000L, currentTime)
    }

    @Test
    fun `rejected key stops polling and rate limits back off before recovery`() = runTest {
        val unreadable = WeatherRepository { throw WeatherKeyException(IllegalArgumentException("Invalid encoding")) }
        assertEquals(listOf(Weather.Loading, Weather.KeyRejected), unreadable.current(city).take(3).toList())
        for (status in listOf(400, 401, 403)) {
            val denied = WeatherRepository { throw WeatherApiException(status) }
            assertEquals(listOf(Weather.Loading, Weather.KeyRejected), denied.current(city).take(3).toList())
        }
        var attempt = 0
        val limited = WeatherRepository {
            if (++attempt == 1) throw WeatherApiException(429)
            rain
        }
        assertEquals(listOf(Weather.Loading, Weather.QuotaExceeded, current), limited.current(city).take(3).toList())
        assertEquals(3_600_000L, currentTime)
    }
}
