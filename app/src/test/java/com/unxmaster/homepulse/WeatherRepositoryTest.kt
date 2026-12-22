package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.URI
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime

@OptIn(ExperimentalCoroutinesApi::class)
class WeatherRepositoryTest {
    private val city = City("Paris, FR", 48.85, 2.35)
    private val paris = Coordinates(48.85, 2.35)
    private val current = Weather.Current(
        city, paris, 7.4, 61, false, WeatherDetails(3.6, 78, 18.5),
    )
    private val rain = """{"current":{
        "temperature_2m":7.4,"weather_code":61,"is_day":0,
        "apparent_temperature":3.6,"relative_humidity_2m":78,"wind_speed_10m":18.5
    }}"""
    private val forecast = """{"daily":{
        "time":["2026-12-31","2027-01-01"],"weather_code":[61,0],
        "temperature_2m_min":[2,-1],"temperature_2m_max":[8,6]
    }}"""
    private val hourly = """{"hourly":{
        "time":["2026-12-31T23:00","2027-01-01T00:00"],
        "weather_code":[61,0],"temperature_2m":[7.4,0],"is_day":[0,0]
    }}"""

    private fun assertForecastRequest(url: String, vararg options: String) {
        val uri = URI(url)
        assertEquals("https://api.open-meteo.com/v1/forecast", url.substringBefore('?'))
        assertEquals(
            setOf(
                "latitude=48.85", "longitude=2.35", "models=best_match", "timezone=auto",
                "temperature_unit=celsius", "wind_speed_unit=kmh", *options,
            ),
            uri.query.split('&').toSet(),
        )
    }

    @Test
    fun `city search encodes names and distinguishes matching cities without device location`() = runTest {
        val repository = WeatherRepository { url ->
            assertEquals("https://geocoding-api.open-meteo.com/v1/search?name=Paris%2C+France&count=5", url)
            """{"results":[
                {"name":"Paris","country_code":"FR","latitude":48.85,"longitude":2.35},
                {"name":"Paris","admin1":"Texas","country_code":"US","latitude":33.66,"longitude":-95.56}
            ]}"""
        }
        assertEquals(
            listOf(city, City("Paris, Texas, US", 33.66, -95.56)),
            repository.searchCities(" Paris, France "),
        )
        assertTrue(WeatherRepository { "{}" }.searchCities("no match").isEmpty())
    }

    @Test
    fun `missing optional details do not hide current conditions or invent zero measurements`() = runTest {
        val repository = WeatherRepository {
            rain.replace("3.6", "null").replace("78", "null").replace("18.5", "null")
        }
        assertEquals(current.copy(details = WeatherDetails()), repository.current(city).first { it != Weather.Loading })
    }

    @Test
    fun `weather follows selected coordinates and refreshes every fifteen minutes`() = runTest {
        val repository = WeatherRepository { url ->
            assertForecastRequest(
                url, "current=temperature_2m,weather_code,is_day,apparent_temperature,relative_humidity_2m,wind_speed_10m",
            )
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
            assertForecastRequest(url, "daily=weather_code,temperature_2m_min,temperature_2m_max", "forecast_days=7")
            forecast
        }
        val days = listOf(
            ForecastDay(LocalDate.of(2026, 12, 31), 61, 2.0, 8.0),
            ForecastDay(LocalDate.of(2027, 1, 1), 0, -1.0, 6.0),
        )
        assertEquals(days, repository.forecast(current.coordinates, ForecastPeriod.Daily))
    }

    @Test
    fun `hourly requests one day for the displayed location and keeps local midnight in order`() = runTest {
        val repository = WeatherRepository { url ->
            assertForecastRequest(url, "hourly=temperature_2m,weather_code,is_day", "forecast_hours=24")
            hourly
        }
        val date = LocalDate.of(2026, 12, 31)
        assertEquals(
            listOf(
                ForecastHour(date.atTime(23, 0), 61, 7.4, false),
                ForecastHour(date.plusDays(1).atStartOfDay(), 0, 0.0, false),
            ),
            repository.forecast(current.coordinates, ForecastPeriod.Hourly),
        )
    }

    @Test
    fun `empty or invalid hours do not prevent loading the daily tab`() = runTest {
        val invalid = listOf(
            """{"hourly":{"time":[],"weather_code":[]}}""", hourly.replace("T23:", "T25:"),
            hourly.replace("7.4", "null"), hourly.replace("[0,0]", "[0]"),
        )
        for (broken in invalid) {
            val repository = WeatherRepository { url -> if ("hourly=" in url) broken else forecast }
            val error = runCatching { repository.forecast(paris, ForecastPeriod.Hourly) }.exceptionOrNull()
            assertTrue(error is IOException)
            assertEquals(2, repository.forecast(paris, ForecastPeriod.Daily).size)
        }
    }

    @Test
    fun `invalid daily readings and dates fail independently from current weather`() = runTest {
        for (broken in listOf(forecast.replace("-1]", "null]"), forecast.replace("12-31", "12-32"))) {
            val repository = WeatherRepository { url -> if ("daily=" in url) broken else rain }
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
            requests += url.substringAfter('?').substringBefore("&models")
            rain
        }
        val weather = repository.current(BoardSettings().city) { fixes.next() }
        val local = current.copy(city = null)
        assertEquals(listOf(Weather.Loading, local, local.copy(coordinates = london)), weather.take(3).toList())
        assertEquals(
            listOf("latitude=48.85&longitude=2.35", "latitude=51.5&longitude=-0.12"),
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
            assertTrue(url.contains("latitude=48.85&longitude=2.35&"))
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
                3 -> rain.replace("\"is_day\":0", "\"is_day\":2")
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
    fun `rate limits back off before recovery`() = runTest {
        var attempt = 0
        val limited = WeatherRepository(elapsedMillis = { currentTime }) {
            if (++attempt == 1) throw WeatherApiException(429)
            rain
        }
        assertEquals(listOf(Weather.Loading, Weather.QuotaExceeded, current), limited.current(city).take(3).toList())
        assertEquals(3_600_000L, currentTime)
    }

    @Test
    fun `resubscribing and opening another tab cannot reset or extend the rate limit`() = runTest {
        val requests = mutableListOf<Long>()
        val repository = WeatherRepository(elapsedMillis = { currentTime }) {
            requests += currentTime
            if (requests.size == 1) throw WeatherApiException(429)
            rain
        }
        assertEquals(Weather.QuotaExceeded, repository.current(city).first { it != Weather.Loading })
        advanceTimeBy(248)
        assertEquals(Weather.QuotaExceeded, repository.current(city).first { it != Weather.Loading })
        val error = runCatching { repository.forecast(paris, ForecastPeriod.Hourly) }.exceptionOrNull()
        assertTrue(error is WeatherApiException && error.status == 429)
        advanceTimeBy(1_800_000)
        assertEquals(current, repository.current(city).first { it is Weather.Current })
        assertEquals(listOf(0L, 3_600_000L), requests)
    }

    @Test
    fun `forecasts expire at local midnight and every quarter hour in the returned zone`() = runTest {
        val repository = WeatherRepository { rain.replaceFirst("{", """{"timezone":"Europe/Paris",""") }
        val weather = repository.current(city).first { it is Weather.Current } as Weather.Current
        val start = Instant.parse("2026-12-31T22:59:30Z")
        val windows = forecastWindows(weather.zone) { start.plusMillis(currentTime) }.take(3).toList()
        val midnight = LocalDateTime.parse("2027-01-01T00:00")
        assertEquals(listOf(midnight.minusMinutes(15), midnight, midnight.plusMinutes(15)), windows)
        assertEquals(930_000L, currentTime)
    }
}
