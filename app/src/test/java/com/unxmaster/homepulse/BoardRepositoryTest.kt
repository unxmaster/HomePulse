package com.unxmaster.homepulse

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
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
import java.time.LocalTime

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

    private suspend fun openBoard(legacyMode: String? = null, block: suspend BoardRepository.() -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val store = PreferenceDataStoreFactory.create(scope = scope) {
            directory.root.resolve("board.preferences_pb")
        }
        try {
            if (legacyMode != null) store.edit { it[stringPreferencesKey("screen_on_mode")] = legacyMode }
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
            memo = "Water plants\nbefore dinner", interval = Interval.FiveMinutes, slideOrder = SlideOrder.Random,
            photos = listOf("content://photos/z", "content://photos/a"),
            city = City("Portland, Oregon, US", 45.52, -122.67),
            fahrenheit = !BoardSettings().fahrenheit,
            showWeather = false, locationExplained = true, showCalendar = false, calendarRequested = true,
            screenOnMode = ScreenOnMode.System, showMusic = true,
            brightnessMode = BrightnessMode.Adaptive, minBrightness = 8, maxBrightness = 55,
            sleepAction = SleepAction.DimOnly,
        )
        openBoard {
            addPhotos(expected.photos)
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
    fun `legacy always mode becomes charging only and custom sleep times survive disabling and reopening`() = runTest {
        val start = LocalTime.of(22, 35)
        val end = LocalTime.of(7, 10)
        openBoard(legacyMode = "Always") {
            assertEquals(BoardSettings(), settings.first())
            update { it.copy(sleepStart = start, sleepEnd = end) }
            update { it.copy(sleepEnabled = false) }
        }
        openBoard {
            val saved = settings.first()
            assertFalse(saved.sleepEnabled)
            assertEquals(start, saved.sleepStart)
            assertEquals(end, saved.sleepEnd)
            update { it.copy(sleepEnabled = true) }
        }
        openBoard { assertFalse(settings.first().allowsAlwaysOn(true, start, screenSaver = true)) }
    }

    @Test
    fun `reopening distinguishes all calendars from an explicit selection and none`() = runTest {
        openBoard {
            assertNull(settings.first().calendarIds)
            assertFalse(settings.first().showScreenSaverCalendar)
            update { it.copy(position = Position.Center, calendarIds = setOf("3", "7"), showScreenSaverCalendar = true) }
            update { it.copy(showCalendar = false) }
        }
        openBoard {
            assertEquals(setOf("3", "7"), settings.first().calendarIds)
            assertTrue(settings.first().showScreenSaverCalendar)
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
    fun `adding preserves order and skips duplicates while removal only releases its own grant`() = runTest {
        openBoard {
            addPhotos(listOf("one", "two"))
            addPhotos(listOf("two", "three", "two"))
            assertEquals(listOf("one", "two", "three"), settings.first().photos)
            removePhoto("two")
            assertEquals(setOf("one", "three"), retained)
        }
        openBoard {
            assertEquals(listOf("one", "three"), settings.first().photos)
            clearPhotos()
            assertTrue(retained.isEmpty())
            assertTrue(settings.first().photos.isEmpty())
        }
    }

    @Test
    fun `limit applies to the combined distinct photos and leaves the previous selection intact`() = runTest {
        val original = List(MaxPhotos - 1) { "photo$it" }
        openBoard {
            addPhotos(original)
            val error = runCatching { addPhotos(listOf("new", "extra")) }.exceptionOrNull()
            assertTrue(error is PhotoLimitExceeded)
            assertEquals(original, settings.first().photos)
            assertEquals(original.toSet(), retained)
            addPhotos(listOf(original.first(), "new"))
            assertEquals(original + "new", settings.first().photos)
        }
    }

    @Test
    fun `denied photo releases new grants and preserves the prior slideshow`() = runTest {
        openBoard {
            addPhotos(listOf("old"))
            val error = runCatching { addPhotos(listOf("new", "old", "denied")) }.exceptionOrNull()
            assertTrue(error is SecurityException)
            assertEquals(setOf("old"), retained)
            assertEquals(listOf("old"), settings.first().photos)
        }
    }
}
