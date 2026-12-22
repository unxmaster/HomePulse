package com.unxmaster.homepulse

import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.BatteryManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.SensorBuilder
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
import java.time.LocalTime

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w960dp-h600dp-land-mdpi")
@OptIn(ExperimentalTestApi::class)
class BoardBrightnessTest {
    @get:Rule val ui = createEmptyComposeRule()
    private val app = RuntimeEnvironment.getApplication()
    private val sensors = shadowOf(app.getSystemService(SensorManager::class.java))
    private val light = SensorBuilder.newBuilder().setType(Sensor.TYPE_LIGHT).build()
    private val repository = BoardRepository(app.boardStore, PickerAccess(app.contentResolver))
    private val adaptive = BoardSettings(
        brightnessMode = BrightnessMode.Adaptive, minBrightness = 8, maxBrightness = 45,
        sleepEnabled = false, showWeather = false, showCalendar = false,
    )
    private val overnight = adaptive.copy(
        sleepEnabled = true, sleepAction = SleepAction.DimOnly,
        sleepStart = LocalTime.MIDNIGHT, sleepEnd = LocalTime.MIDNIGHT,
    )

    private fun illuminate(lux: Float) {
        sensors.sendSensorEventToListeners(SensorEventBuilder.newBuilder(light, floatArrayOf(lux)).build(), light)
    }

    private fun advance(millis: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(millis))

    @After
    fun resetBoard() = runTest {
        repository.update { BoardSettings() }
    }

    @Test
    @Config(qualifiers = "en-rUS-w328dp-h740dp-port-mdpi")
    fun `Customize adjusts both limits and retains the schedule when switching to system brightness`() {
        sensors.addSensor(light)
        val settings = mutableStateOf(BoardSettings())
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { host ->
            host.get().setContent {
                HomePulseTheme {
                    CustomizeDialog(
                        settings.value, null, { settings.value = it(settings.value) },
                        false, {}, {}, {}, {}, {}, null, {}, {},
                    )
                }
            }
            ui.onNodeWithText("Follow system").performScrollTo().assertIsSelected()
            ui.onNodeWithText("HomePulse Adaptive").performClick()
            ui.onNodeWithText("Dark room: 5%").performScrollTo().assertIsDisplayed()
            ui.onNodeWithText("Bright room: 40%").assertIsDisplayed()
            val handles = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.SetProgress))
            handles[0].performSemanticsAction(SemanticsActions.SetProgress) { it(8f) }
            handles[1].performSemanticsAction(SemanticsActions.SetProgress) { it(45f) }
            assertEquals(8, settings.value.minBrightness)
            assertEquals(45, settings.value.maxBrightness)
            ui.onNodeWithText("Allow screen timeout").performScrollTo().assertIsSelected()
            ui.onNodeWithText("Dim only").performClick().assertIsSelected()
            ui.onNodeWithText("Follow system").performScrollTo().performClick()
            ui.onNodeWithText("Dim only").assertDoesNotExist()
            assertFalse(settings.value.dimDuringSleep)
            ui.onNodeWithText("HomePulse Adaptive").performScrollTo().performClick()
            ui.onNodeWithText("Dim only").performScrollTo().assertIsSelected()
        }
    }

    @Test
    fun `board with system timeout filters shadows and cancels a pending fade on pause`() = runTest {
        sensors.addSensor(light)
        repository.update { adaptive.copy(screenOnMode = ScreenOnMode.System) }
        Robolectric.buildActivity(MainActivity::class.java).setup().use { board ->
            ui.waitUntilExactlyOneExists(hasContentDescription("Customize"), 5_000)
            fun brightness() = board.get().window.attributes.screenBrightness
            illuminate(10_000f)
            assertEquals(0.45f, brightness(), 0.001f)
            illuminate(0f)
            advance(1_000)
            illuminate(10_000f)
            advance(3_000)
            assertEquals(0.45f, brightness(), 0.001f)
            illuminate(0f)
            advance(2_500)
            assertTrue(brightness() in 0.09f..0.44f)
            advance(2_000)
            assertEquals(0.08f, brightness(), 0.001f)
            illuminate(500f)
            board.pause()
            advance(5_000)
            assertTrue(sensors.listeners.isEmpty())
            assertEquals(-1f, brightness(), 0f)
            board.resume()
            ui.waitForIdle()
            illuminate(125f)
            assertTrue(brightness() in 0.09f..0.44f)
        }
    }

    @Test
    fun `time ticks dim and restore the latest light reading without changing the charging policy`() {
        sensors.addSensor(light)
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { host ->
            val board = host.get()
            shadowOf(board.getSystemService(BatteryManager::class.java)).setIsCharging(true)
            val settings = adaptive.copy(sleepEnabled = true, sleepAction = SleepAction.DimOnly)
            var time = LocalTime.of(22, 59)
            val changes = mutableListOf<Boolean>()
            val stop = board.observeBoardPower(board.window, settings, false, { time }, changes::add)
            fun tick(at: LocalTime) {
                time = at
                board.sendBroadcast(Intent(Intent.ACTION_TIME_TICK))
                advance(5_000)
            }
            try {
                illuminate(125f)
                tick(LocalTime.of(23, 0))
                assertEquals(0.08f, board.window.attributes.screenBrightness, 0.001f)
                illuminate(800f)
                tick(LocalTime.of(5, 59))
                assertEquals(0.08f, board.window.attributes.screenBrightness, 0.001f)
                tick(LocalTime.of(6, 0))
                assertEquals(0.45f, board.window.attributes.screenBrightness, 0.001f)
                assertEquals(listOf(true), changes)
            } finally {
                stop()
            }
        }
    }

    @Test
    fun `dim only keeps a charging dream at minimum and releases its window on stop`() = runTest {
        sensors.addSensor(light)
        val dream = Robolectric.setupService(BoardDreamService::class.java)
        shadowOf(dream.getSystemService(BatteryManager::class.java)).setIsCharging(true)
        repository.update { overnight }
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { host ->
            val window = host.get().window
            window.attributes = window.attributes.apply { screenBrightness = 0.6f }
            ReflectionHelpers.setField(dream, "mWindow", window)
            dream.onAttachedToWindow()
            dream.onDreamingStarted()
            try {
                ui.waitUntilExactlyOneExists(hasText("Exit screen saver"), 5_000)
                illuminate(5_000f)
                advance(5_000)
                assertTrue(dream.isScreenBright)
                assertEquals(0.08f, window.attributes.screenBrightness, 0.001f)
            } finally {
                dream.onDreamingStopped()
                dream.onDestroy()
            }
            assertTrue(sensors.listeners.isEmpty())
            assertEquals(0.6f, window.attributes.screenBrightness, 0.001f)
        }
    }

    @Test
    fun `missing or refused sensor falls back to normal sleep timeout without overriding the window`() {
        Robolectric.buildActivity(ComponentActivity::class.java).setup().use { host ->
            val board = host.get()
            shadowOf(board.getSystemService(BatteryManager::class.java)).setIsCharging(true)
            fun checkFallback() {
                var awake = true
                val stop = board.observeBoardPower(board.window, overnight, screenSaver = false) { awake = it }
                assertFalse(awake)
                assertEquals(-1f, board.window.attributes.screenBrightness, 0f)
                stop()
            }
            checkFallback()
            sensors.addSensor(light)
            sensors.setForceListenersToFail(true)
            checkFallback()
        }
    }
}
