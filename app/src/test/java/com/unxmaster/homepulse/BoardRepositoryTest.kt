package com.unxmaster.homepulse

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.preferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BoardRepositoryTest {
    @get:Rule val directory = TemporaryFolder()
    private val retained = mutableSetOf<String>()
    private val access = object : PhotoAccess {
        override fun retain(photo: String) {
            if (photo == "denied") throw SecurityException("Grant denied")
            retained.add(photo)
        }

        override fun release(photo: String) {
            retained.remove(photo)
        }
    }

    private suspend fun openBoard(block: suspend BoardRepository.() -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(scope = scope) {
            directory.root.resolve("board.preferences_pb")
        }
        try {
            BoardRepository(store, access).block()
        } finally {
            scope.coroutineContext.job.cancelAndJoin()
        }
    }

    @Test
    fun `weather upgrade removes only the obsolete credential and runs once`() = runTest {
        val memo = stringPreferencesKey("memo")
        val city = stringPreferencesKey("city")
        val old = preferencesOf(
            memo to "Water plants", city to "Paris", stringPreferencesKey("google_weather_credential") to "obsolete",
        )
        assertTrue(RemoveWeatherCredential.shouldMigrate(old))
        val migrated = RemoveWeatherCredential.migrate(old)
        assertEquals(preferencesOf(memo to "Water plants", city to "Paris"), migrated)
        assertFalse(RemoveWeatherCredential.shouldMigrate(migrated))
    }

    @Test
    fun `reopening restores settings hidden memo and ordered photo choices`() = runTest {
        val expected = BoardSettings(
            Palette.Ember, Position.Right, ClockMode.TwentyFour, showDate = false, showMemo = false,
            memo = "Water plants\nbefore dinner", interval = Interval.FiveMinutes,
            photos = listOf("content://photos/z", "content://photos/a"),
            city = City("Portland, Oregon, US", 45.52, -122.67),
            fahrenheit = !BoardSettings().fahrenheit,
            showWeather = false, locationExplained = true, showCalendar = false, calendarRequested = true,
            screenOnMode = ScreenOnMode.Charging,
        )
        openBoard {
            replacePhotos(expected.photos)
            update { expected.copy(photos = it.photos, showMemo = true) }
            update { it.copy(showMemo = false) }
        }
        openBoard {
            assertEquals(expected, settings.first())
            update { it.copy(city = null) }
        }
        openBoard { assertNull(settings.first().city) }
    }

    @Test
    fun `reopening distinguishes all calendars from an explicit selection and none`() = runTest {
        openBoard {
            assertNull(settings.first().calendarIds)
            update { it.copy(position = Position.Center, calendarIds = setOf("3", "7")) }
            update { it.copy(showCalendar = false) }
        }
        openBoard {
            assertEquals(setOf("3", "7"), settings.first().calendarIds)
            assertEquals(Position.Center, settings.first().position)
            update { it.copy(showCalendar = true, calendarIds = emptySet()) }
        }
        openBoard {
            assertEquals(emptySet<String>(), settings.first().calendarIds)
            update { it.copy(calendarIds = null) }
        }
        openBoard { assertNull(settings.first().calendarIds) }
    }

    @Test
    fun `replacement retains overlapping photos and clearing releases remaining grants`() = runTest {
        openBoard {
            replacePhotos(listOf("one", "two"))
            replacePhotos(listOf("two", "three", "two"))
            assertEquals(setOf("two", "three"), retained)
            assertEquals(listOf("two", "three"), settings.first().photos)
            replacePhotos(emptyList())
            assertTrue(retained.isEmpty())
            assertTrue(settings.first().photos.isEmpty())
        }
    }

    @Test
    fun `denied photo releases new grants and preserves the prior slideshow`() = runTest {
        openBoard {
            replacePhotos(listOf("old"))
            val error = runCatching { replacePhotos(listOf("new", "old", "denied")) }.exceptionOrNull()
            assertTrue(error is SecurityException)
            assertEquals(setOf("old"), retained)
            assertEquals(listOf("old"), settings.first().photos)
        }
    }
}
