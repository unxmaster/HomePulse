package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class WeatherRepositoryTest {
    private val city = City("Paris, FR", 48.85, 2.35)
    private val rain = """{"current":{"temperature_2m":7.4,"weather_code":61,"is_day":0}}"""
    private val forecast = """{
        "current":{"temperature_2m":7.4,"weather_code":61,"is_day":0,
            "apparent_temperature":3.6,"relative_humidity_2m":78,"wind_speed_10m":18.5},
        "daily":{"time":["2026-12-31","2027-01-01"],"weather_code":[61,0],
            "temperature_2m_min":[2,-1],"temperature_2m_max":[8,6]}
    }"""

    @Test
    fun `search encodes the query and distinguishes cities with the same name`() = runTest {
        val repository = WeatherRepository { url ->
            assertTrue(url.contains("name=Paris%2C+France&"))
            """{"results":[
                {"name":"Paris","country_code":"FR","latitude":48.85,"longitude":2.35},
                {"name":"Paris","admin1":"Texas","country_code":"US","latitude":33.66,"longitude":-95.56}
            ]}"""
        }
        assertEquals(
            listOf(city, City("Paris, Texas, US", 33.66, -95.56)),
            repository.search(" Paris, France "),
        )
        assertTrue(WeatherRepository { "{}" }.search("no match").isEmpty())
    }

    @Test
    fun `weather follows selected coordinates and refreshes every fifteen minutes`() = runTest {
        val repository = WeatherRepository { url ->
            assertTrue(url.contains("latitude=48.85&longitude=2.35&"))
            rain
        }
        val current = Weather.Current(city, 7.4, 61, daytime = false)
        val weather = repository.current(city) { error("A saved city must bypass device location") }
        assertEquals(listOf(Weather.Loading, current, current), weather.take(3).toList())
        assertEquals(900_000L, currentTime)
        assertEquals(7, current.celsius.degrees(false))
        assertEquals(45, current.celsius.degrees(true))
    }

    @Test
    fun `forecast details follow the weather location and local dates`() = runTest {
        val repository = WeatherRepository { url ->
            assertTrue(url.contains("latitude=48.85&longitude=2.35&"))
            assertTrue(url.contains("timezone=auto"))
            assertTrue(url.contains("forecast_days=7"))
            forecast
        }
        val days = listOf(
            ForecastDay(LocalDate.of(2026, 12, 31), 61, 2.0, 8.0),
            ForecastDay(LocalDate.of(2027, 1, 1), 0, -1.0, 6.0),
        )
        assertEquals(
            Weather.Current(city, 7.4, 61, false, WeatherDetails(3.6, 78, 18.5, days)),
            repository.current(city).first { it != Weather.Loading },
        )
    }

    @Test
    fun `incomplete daily data still shows current conditions without invented lows`() = runTest {
        val repository = WeatherRepository { forecast.replace("[2,-1]", "[2,null]") }
        assertEquals(
            Weather.Current(city, 7.4, 61, false),
            repository.current(city).first { it != Weather.Loading },
        )
    }

    @Test
    fun `automatic weather uses a new fix on each refresh without saving a city`() = runTest {
        val fixes = listOf(Coordinates(48.85, 2.35), Coordinates(51.5, -0.12)).iterator()
        val requests = mutableListOf<String>()
        val repository = WeatherRepository { url ->
            requests += url.substringAfter('?').substringBefore("&current")
            rain
        }
        val weather = repository.current(BoardSettings().city) { fixes.next() }
        val current = Weather.Current(null, 7.4, 61, daytime = false)
        assertEquals(listOf(Weather.Loading, current, current), weather.take(3).toList())
        assertEquals(listOf("latitude=48.85&longitude=2.35", "latitude=51.5&longitude=-0.12"), requests)
        assertEquals(900_000L, currentTime)
    }

    @Test
    fun `missing permission does not fetch and still allows manual weather`() = runTest {
        val requests = mutableListOf<String>()
        val repository = WeatherRepository { url -> requests += url; rain }
        assertEquals(listOf(Weather.PermissionRequired), repository.current(null).toList())
        assertTrue(requests.isEmpty())
        assertEquals(Weather.Current(city, 7.4, 61, false), repository.current(city).take(2).toList().last())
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
        val weather = repository.current(null) { if (++attempt == 1) null else Coordinates(48.85, 2.35) }
        assertEquals(
            listOf(Weather.Loading, Weather.LocationUnavailable, Weather.Current(null, 7.4, 61, false)),
            weather.take(3).toList(),
        )
    }

    @Test
    fun `offline and malformed responses are unavailable until a successful retry`() = runTest {
        var attempt = 0
        val repository = WeatherRepository {
            when (++attempt) {
                1 -> throw IOException("offline")
                2 -> """{"current":{"temperature_2m":null}}"""
                else -> rain
            }
        }
        assertEquals(
            listOf(Weather.Loading, Weather.Unavailable, Weather.Unavailable, Weather.Current(city, 7.4, 61, false)),
            repository.current(city).take(4).toList(),
        )
        assertEquals(120_000L, currentTime)
    }
}
