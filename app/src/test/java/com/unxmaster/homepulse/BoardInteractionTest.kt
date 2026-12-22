package com.unxmaster.homepulse

import android.Manifest.permission.READ_CALENDAR
import android.app.KeyguardManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.database.MatrixCursor
import android.net.Uri
import android.os.BatteryManager
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import org.robolectric.util.ReflectionHelpers
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w960dp-h600dp-land-mdpi")
@OptIn(ExperimentalTestApi::class)
class BoardInteractionTest {
    @get:Rule val ui = createEmptyComposeRule()
    private lateinit var host: ActivityController<ComponentActivity>

    @Before
    fun setUp() {
        host = Robolectric.buildActivity(ComponentActivity::class.java).setup()
    }

    @After
    fun tearDown() {
        host.close()
    }

    @Test
    fun `photo controls append a thumbnail and remove only the tapped image after reindexing`() {
        val initial = listOf("one", "two", "three")
        val photos = mutableStateOf(initial)
        host.get().setContent {
            HomePulseTheme {
                PhotoChoices(
                    photos.value, onPick = { photos.value += "four" },
                    onRemove = { photos.value -= it }, onClear = { photos.value = emptyList() },
                )
            }
        }
        ui.onNodeWithText("Add").performClick()
        ui.onNodeWithContentDescription("Photo 4").assertIsDisplayed()
        ui.onNodeWithContentDescription("Remove slideshow photo 2").performClick()
        assertEquals(listOf("one", "three", "four"), photos.value)
        ui.onNodeWithContentDescription("Remove slideshow photo 2").performClick()
        assertEquals(listOf("one", "four"), photos.value)
        ui.onNodeWithText("Clear").performClick()
        ui.onNodeWithText("Add photos").assertIsDisplayed()
        ui.onNodeWithContentDescription("Photo 1").assertDoesNotExist()
    }

    @Test
    fun `a failed slide falls back to the scene until the next photo loads`() {
        val available = "android.resource://${host.get().packageName}/${R.drawable.ic_sunset}"
        val settings = BoardSettings(
            photos = listOf("missing", available), interval = Interval.TenSeconds, showWeather = false,
        )
        host.get().setContent {
            HomePulseTheme { LiveBoard(settings, Weather.Loading, previewActions) }
        }
        val warning = hasText("Photo unavailable")
        ui.waitUntilExactlyOneExists(warning, 5_000)
        ui.mainClock.advanceTimeBy(10_000)
        ui.waitUntilDoesNotExist(warning, 5_000)
        ui.mainClock.advanceTimeBy(10_000)
        ui.waitUntilExactlyOneExists(warning, 5_000)
    }

    @Test
    fun `offscreen slideshow thumbnails load when scrolled into view`() {
        host.get().setContent {
            HomePulseTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Spacer(Modifier.height(BoardSize.panel * 2))
                    PhotoChoices(listOf("one"), {}, {}, {})
                }
            }
        }
        ui.onNodeWithContentDescription("Photo 1").assertDoesNotExist()
        ui.onNodeWithContentDescription("Remove slideshow photo 1").performScrollTo()
        ui.onNodeWithContentDescription("Photo 1").assertIsDisplayed()
    }

    @Test
    fun `a full slideshow shows all thumbnails and enables Add after a removal`() {
        val photos = mutableStateOf(List(MaxPhotos) { "image-$it" })
        host.get().setContent {
            HomePulseTheme {
                PhotoChoices(photos.value, {}, { photos.value -= it }, {})
            }
        }
        ui.onAllNodes(hasContentDescription("Remove slideshow photo ", substring = true)).assertCountEquals(MaxPhotos)
        ui.onNodeWithText("Add").assertIsNotEnabled()
        ui.onNodeWithContentDescription("Remove slideshow photo $MaxPhotos").performClick()
        ui.onNodeWithText("Add").assertIsEnabled()
    }

    @Test
    fun `an unsuccessful memo save leaves the editable draft for a retry`() {
        val result = CompletableDeferred<Boolean>()
        val writes = mutableListOf<String>()
        var closed = false
        host.get().setContent {
            HomePulseTheme {
                MemoDialog("Old", onSave = {
                    writes += it
                    if (writes.size == 1) result.await() else true
                }, onDismiss = { closed = true })
            }
        }
        ui.onNode(hasSetTextAction()).performTextReplacement("Water plants")
        ui.onNodeWithText("Save").performClick().assertIsNotEnabled()
        result.complete(false)
        ui.onNodeWithText("Water plants").assertIsDisplayed()
        assertFalse(closed)
        ui.onNodeWithText("Save").performClick()
        ui.waitForIdle()
        assertTrue(closed)
        assertEquals(listOf("Water plants", "Water plants"), writes)
    }

    @Test
    fun `cancelling Clock selection starts nothing and choosing an app targets only that app`() {
        val packages = shadowOf(host.get().packageManager)
        packages.setShouldShowActivityChooser(true)
        val clocks = listOf("First", "Second").map { name ->
            val component = ComponentName("clock.${name.lowercase()}", "SetTimer")
            packages.addActivityIfNotPresent(component).nonLocalizedLabel = name
            packages.addIntentFilterForActivity(component, IntentFilter(AlarmClock.ACTION_SET_TIMER).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            })
            component
        }
        var requested: Pair<Int, ComponentName?>? = null
        host.get().setContent {
            HomePulseTheme {
                TimerDialog(null, false, false, {}, { seconds, app -> requested = seconds to app }, {}, {})
            }
        }
        ui.onNodeWithContentDescription("Increase Minutes").performClick()
        ui.onNodeWithText("Start").performClick()
        ui.onNodeWithText("Choose a Clock app").assertIsDisplayed()
        ui.onNodeWithText("Back to timer").performClick()
        assertNull(requested)
        ui.onNodeWithText("Start").performClick()
        ui.onNodeWithText("Second").performClick()
        assertEquals(60 to clocks.last(), requested)
    }

    @Test
    fun `reopening a local countdown states that there is no alarm`() {
        host.get().setContent {
            HomePulseTheme {
                TimerDialog(BoardTimer(60, 0), false, false, {}, { _, _ -> }, {}, {})
            }
        }
        ui.onNodeWithText("This countdown is silent.", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Clear timer").assertIsDisplayed()
    }

    @Test
    fun `a stale first forecast day is not labeled Today`() {
        val zone = ZoneId.of("Pacific/Kiritimati")
        val yesterday = LocalDate.now(zone).minusDays(1)
        val current = Weather.Current(null, Coordinates(1.87, -157.4), 27.0, 0, true, zone = zone)
        host.get().setContent {
            HomePulseTheme {
                ForecastContent(BoardSettings(), current) { _, _ -> listOf(ForecastDay(yesterday, 0, 22.0, 30.0)) }
            }
        }
        ui.onNodeWithText(yesterday.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)).assertIsDisplayed()
        ui.onNodeWithText("Today").assertDoesNotExist()
    }

    @Test
    fun `dream taps and Back stay in place, locking hides details and unplugging ends a timer`() = runTest {
        val dream = Robolectric.setupService(BoardDreamService::class.java)
        val battery = shadowOf(dream.getSystemService(BatteryManager::class.java))
        battery.setIsCharging(true)
        shadowOf(dream.application).grantPermissions(READ_CALENDAR)
        ShadowContentResolver.registerProviderInternal(CalendarContract.AUTHORITY, TestCalendar())
        BoardRepository(dream.boardStore, PickerAccess(dream.contentResolver)).update {
            it.copy(showScreenSaverCalendar = true, sleepEnabled = false, showWeather = false)
        }
        // Robolectric doesn't have a system DreamManager to supply the dream window.
        ReflectionHelpers.setField(dream, "mWindow", host.get().window)
        dream.onAttachedToWindow()
        dream.onDreamingStarted()
        try {
            assertTrue(dream.isInteractive)
            ui.waitUntilExactlyOneExists(hasText("Walk"), 5_000)
            ui.onNodeWithText("Walk").performTouchInput { click() }
            ui.onNodeWithText("Footbridge").assertIsDisplayed()
            shadowOf(dream.getSystemService(KeyguardManager::class.java)).setIsDeviceLocked(true)
            ui.mainClock.advanceTimeBy(1_100)
            ui.onNodeWithText("Footbridge").assertDoesNotExist()
            ui.onNodeWithText("Walk").assertDoesNotExist()

            val clock = ui.onNode(SemanticsMatcher("Set timer") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Set timer"
            })
            clock.performTouchInput { click() }
            ui.onNodeWithText("Set timer").assertIsDisplayed()
            assertTrue(dream.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BACK)))
            assertTrue(dream.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_BACK)))
            ui.onNodeWithText("Set timer").assertDoesNotExist()
            assertFalse(shadowOf(dream).isStoppedBySelf)

            clock.performTouchInput { click() }
            ui.onNodeWithContentDescription("Increase Minutes").performClick()
            ui.onNodeWithText("Start").performClick()
            ui.onNodeWithText("01:00").assertIsDisplayed()
            battery.setIsCharging(false)
            dream.sendBroadcast(Intent(Intent.ACTION_BATTERY_CHANGED))
            ui.waitForIdle()
            assertTrue(shadowOf(dream).isStoppedBySelf)
            assertFalse(dream.isScreenBright)
            ui.onNodeWithText("01:00").assertDoesNotExist()
        } finally {
            dream.onDreamingStopped()
            dream.onDestroy()
        }
    }

    private class TestCalendar : ContentProvider() {
        override fun onCreate() = true
        override fun query(
            uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?,
        ) = MatrixCursor(requireNotNull(projection)).apply {
            if (uri == CalendarContract.Calendars.CONTENT_URI) {
                addRow(listOf(1, "Family", "Personal"))
            } else {
                val start = Instant.now().toEpochMilli()
                addRow(listOf(1, "Walk", start, start + 3_600_000, 0, 0, 0, "Footbridge", "", "Family"))
            }
        }
        override fun getType(uri: Uri) = null
        override fun insert(uri: Uri, values: ContentValues?) = error("Read only")
        override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = error("Read only")
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = error("Read only")
    }
}
