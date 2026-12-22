package com.unxmaster.homepulse

import android.Manifest.permission.ACCESS_COARSE_LOCATION
import android.Manifest.permission.READ_CALENDAR
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.IntentFilter
import android.database.MatrixCursor
import android.location.Address
import android.location.Geocoder
import android.net.Uri
import android.os.BatteryManager
import android.os.Process
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.service.notification.StatusBarNotification
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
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
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTouchHeightIsEqualTo
import androidx.compose.ui.test.assertTouchWidthIsEqualTo
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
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
import org.robolectric.shadows.ShadowGeocoder
import org.robolectric.shadows.ShadowSystemClock
import org.robolectric.util.ReflectionHelpers
import java.time.Duration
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
    fun `empty and single selections stay static and changing the selection resets the slide`() {
        val settings = mutableStateOf(BoardSettings(interval = Interval.TenSeconds))
        host.get().setContent { Text(currentPhoto(settings.value) ?: "No photo") }
        ui.onNodeWithText("No photo").assertIsDisplayed()
        settings.value = settings.value.copy(photos = listOf("Only"))
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(20_000)
        ui.onNodeWithText("Only").assertIsDisplayed()
        settings.value = settings.value.copy(photos = listOf("First", "Second"))
        ui.onNodeWithText("First").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(10_000)
        ui.onNodeWithText("Second").assertIsDisplayed()
        settings.value = settings.value.copy(photos = listOf("New", "Other"))
        ui.onNodeWithText("New").assertIsDisplayed()
    }

    @Test
    fun `activity recreation keeps the current slide and its original deadline`() {
        val settings = BoardSettings(photos = listOf("First", "Second", "Third"), interval = Interval.TenSeconds)
        fun showPhoto() = host.get().setContent { Text(requireNotNull(currentPhoto(settings))) }
        showPhoto()
        ui.onNodeWithText("First").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(10_000)
        ui.onNodeWithText("Second").assertIsDisplayed()
        // Compose's virtual delays and Android's elapsedRealtime are separate clocks in Robolectric.
        ShadowSystemClock.advanceBy(Duration.ofSeconds(4))
        host.recreate()
        showPhoto()
        ui.onNodeWithText("Second").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(5_500)
        ui.onNodeWithText("Second").assertIsDisplayed()
        ui.mainClock.advanceTimeBy(600)
        ui.onNodeWithText("Third").assertIsDisplayed()
    }

    @Test
    fun `choosing random in Customize preserves the original photo order for switching back`() {
        val photos = listOf("one", "two", "three")
        val settings = mutableStateOf(BoardSettings(photos = photos))
        host.get().setContent {
            HomePulseTheme {
                CustomizeDialog(
                    settings.value, null, { change -> settings.value = change(settings.value) },
                    false, {}, {}, {}, {}, {}, null, {}, {},
                )
            }
        }
        ui.onNodeWithText("Ordered").performScrollTo().assertIsSelected()
        ui.onNodeWithText("Random").performClick().assertIsSelected()
        assertEquals(SlideOrder.Random, settings.value.slideOrder)
        ui.onNodeWithText("Ordered").performClick().assertIsSelected()
        assertEquals(photos, settings.value.photos)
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
    fun `returning from Clock clears canceled board timers and discovers timers started in Clock`() = runTest {
        val listener = Robolectric.setupService(ClockTimerListener::class.java)
        val app = listener.application
        BoardRepository(app.boardStore, PickerAccess(app.contentResolver)).update {
            it.copy(showWeather = false, showCalendar = false)
        }
        val clock = ComponentName("test.clock", "SetTimer")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(clock)
            addIntentFilterForActivity(clock, IntentFilter(AlarmClock.ACTION_SET_TIMER).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            })
            addIntentFilterForActivity(clock, IntentFilter(AlarmClock.ACTION_SHOW_TIMERS).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            })
        }
        shadowOf(app.getSystemService(NotificationManager::class.java))
            .setNotificationListenerAccessGranted(ComponentName(app, ClockTimerListener::class.java), true)
        val now = System.currentTimeMillis()
        fun countdown(
            pkg: String, label: String = "Tea", seconds: Int = 180, id: Int = 42, posted: Long = now,
        ) = StatusBarNotification(
            pkg, pkg, id, null, 0, 0, 0,
            Notification.Builder(app, "timer").setContentTitle(label).setWhen(posted + seconds * 1_000L)
                .setUsesChronometer(true).setChronometerCountDown(true).build(),
            Process.myUserHandle(), posted,
        )
        shadowOf(listener).addActiveNotification(countdown("not.a.clock"))
        listener.onListenerConnected()
        val board = Robolectric.buildActivity(MainActivity::class.java).setup()
        val openTimers = SemanticsMatcher("Clock countdown") {
            it.config.getOrNull(SemanticsActions.OnClick)?.label == "Open timers in Clock"
        }
        try {
            ui.waitUntilExactlyOneExists(hasContentDescription("Customize"), 5_000)
            ui.onNode(openTimers).assertDoesNotExist()
            ui.onNode(SemanticsMatcher("Set timer") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Set timer"
            }).performClick()
            ui.onNodeWithContentDescription("Increase Minutes").performClick()
            ui.onNodeWithText("Start").performClick()
            ui.waitForIdle()
            val request = shadowOf(board.get()).nextStartedActivity
            assertEquals(AlarmClock.ACTION_SET_TIMER, request.action)
            val label = requireNotNull(request.getStringExtra(AlarmClock.EXTRA_MESSAGE))
            val started = countdown(clock.packageName, label, 60)
            val key = shadowOf(listener).addActiveNotification(started)
            listener.onNotificationPosted(started)
            ui.onNode(openTimers).performClick()
            assertEquals(AlarmClock.ACTION_SHOW_TIMERS, shadowOf(board.get()).nextStartedActivity.action)
            board.pause()
            listener.cancelNotification(key)
            board.resume()
            ui.mainClock.advanceTimeBy(2_000)
            ui.onNode(openTimers).assertDoesNotExist()

            board.pause()
            val external = shadowOf(listener).addActiveNotification(countdown(clock.packageName, seconds = 10))
            board.resume()
            ui.waitUntilExactlyOneExists(openTimers, 5_000)
            ui.onNode(openTimers).assertIsDisplayed()
            ShadowSystemClock.advanceBy(Duration.ofSeconds(11))
            ui.mainClock.advanceTimeBy(1_100)
            ui.onNodeWithText("Time’s up").assertIsDisplayed()
            board.pause()
            listener.cancelNotification(external)
            board.resume()
            ui.mainClock.advanceTimeBy(2_000)
            ui.onNodeWithText("Time’s up").assertDoesNotExist()
            ui.onNode(openTimers).assertDoesNotExist()

            // A snapshot can contain an expired countdown before a live one from the same app.
            listener.onNotificationPosted(countdown(clock.packageName, seconds = 10, posted = now - 60_000))
            ui.onNode(openTimers).assertDoesNotExist()
            listener.onNotificationPosted(countdown(clock.packageName, id = 43))
            ui.onNode(openTimers).assertIsDisplayed()
        } finally {
            board.close()
            listener.onListenerDisconnected()
            listener.onDestroy()
        }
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
    fun `a full agenda leaves space above the memo even when scrolled to the last event`() {
        val start = Instant.now()
        val events = List(20) { index ->
            CalendarEvent(index.toLong(), "Event $index", start, start.plusSeconds(3_600), false)
        }
        val agenda = Agenda.Upcoming(events, ZoneId.systemDefault())
        val position = mutableStateOf(Position.Left)
        host.get().setContent {
            HomePulseTheme {
                val settings = BoardSettings(position = position.value, memo = "Reminder", showWeather = false)
                LiveBoard(settings, Weather.Loading, previewActions, agenda = agenda)
            }
        }
        for (layout in Position.entries) {
            position.value = layout
            ui.onNode(hasScrollToIndexAction()).performScrollToIndex(events.lastIndex)
            val last = ui.onNodeWithText(events.last().title).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val memo = ui.onNodeWithText("Reminder").assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val gap = with(ui.density) { (memo.top - last.bottom).toDp() }
            assertTrue("$layout gap: $gap", gap >= 16.dp)
        }
    }

    @Test
    fun `music controls fit beside the clock and agenda in narrow and short board layouts`() {
        val size = mutableStateOf(DpSize(360.dp, 600.dp))
        val settings = BoardSettings(showMusic = true, position = Position.Center, memo = "Reminder", fahrenheit = false)
        val music = NowPlaying("Morning light", "The Waves", null, null, false, {}, {}, {}, "test.player")
        val weather = Weather.Current(null, Coordinates(48.85, 2.35), 18.0, 0, true)
        val agenda = Agenda.Upcoming(emptyList(), ZoneId.systemDefault())
        host.get().setContent {
            HomePulseTheme {
                Box(Modifier.fillMaxSize()) {
                    Box(Modifier.size(size.value)) {
                        LiveBoard(settings, weather, previewActions, agenda = agenda, music = music)
                    }
                }
            }
        }
        for (layout in listOf(size.value, DpSize(740.dp, 360.dp), DpSize(960.dp, 600.dp))) {
            size.value = layout
            ui.onNodeWithText("The Waves").assertIsDisplayed()
            ui.onNodeWithText("18°C").assertIsDisplayed()
            ui.onNodeWithText("Reminder").assertIsDisplayed()
            ui.onNodeWithText("No events in the next 7 days").assertIsDisplayed()
            ui.onNode(SemanticsMatcher("Set timer") {
                it.config.getOrNull(SemanticsActions.OnClick)?.label == "Set timer"
            }).assertIsDisplayed()
            for (control in listOf("Previous track", "Play", "Next track")) {
                ui.onNodeWithContentDescription(control).assertIsDisplayed()
                    .assertTouchHeightIsEqualTo(48.dp).assertTouchWidthIsEqualTo(48.dp)
            }
            if (layout.height >= 600.dp) {
                val weatherBottom = ui.onNodeWithText("18°C").fetchSemanticsNode().boundsInRoot.bottom
                val artTop = ui.onNodeWithContentDescription("Open music player").fetchSemanticsNode().boundsInRoot.top
                val gap = with(ui.density) { (artTop - weatherBottom).toDp() }
                assertTrue("$layout gap to album art: $gap", gap >= 28.dp)
            }
        }
    }

    @Test
    fun `current weather shows the Android locality and keeps the reading through refresh`() = runTest {
        val activity = host.get()
        val geocoder = Geocoder(activity)
        val location = DeviceLocation(activity, geocoder)
        val point = Coordinates(48.85, 2.35)
        val address = Address(Locale.FRANCE).apply { locality = "Paris"; adminArea = "Region" }
        ShadowGeocoder.setIsPresent(true)
        shadowOf(geocoder).setFromLocation(listOf(address))
        assertNull(location.placeName(point))
        shadowOf(activity.application).grantPermissions(ACCESS_COARSE_LOCATION)
        val reading = mutableStateOf(Weather.Current(null, point, 18.0, 0, true))
        activity.setContent {
            HomePulseTheme { WeatherReadout(null, false, reading.value, null, true, boardTextShadow()) }
        }
        ui.onNodeWithText("Current location").assertIsDisplayed()
        val named = reading.value.copy(locationName = location.placeName(point))
        reading.value = named.copy(refresh = Weather.Refresh.Updating)
        ui.onNodeWithText("Paris").assertIsDisplayed()
        ui.onNodeWithText("18°C").assertIsDisplayed()
        ui.onNodeWithText("Sunny").assertIsDisplayed()
        ui.onNodeWithText("Updating…").assertIsDisplayed()
        ui.onNodeWithText("Updating weather…").assertDoesNotExist()
        reading.value = named.copy(refresh = Weather.Refresh.Stale)
        ui.onNodeWithText("Last known").assertIsDisplayed()
        ui.onNodeWithText("Updating…").assertDoesNotExist()
        reading.value = named.copy(celsius = 19.0)
        ui.onNodeWithText("19°C").assertIsDisplayed()
        ui.onNodeWithText("Last known").assertDoesNotExist()
    }

    @Test
    fun `local weather falls back to an area or no name when Android cannot resolve a city`() = runTest {
        val activity = host.get()
        shadowOf(activity.application).grantPermissions(ACCESS_COARSE_LOCATION)
        ShadowGeocoder.setIsPresent(true)
        val geocoder = Geocoder(activity)
        val location = DeviceLocation(activity, geocoder)
        val point = Coordinates(48.85, 2.35)
        val address = Address(Locale.FRANCE).apply { locality = " "; subAdminArea = " District " }
        shadowOf(geocoder).setFromLocation(listOf(address))
        assertEquals("District", location.placeName(point))
        shadowOf(geocoder).setErrorMessage("Unavailable")
        assertNull(location.placeName(point))
        ShadowGeocoder.setIsPresent(false)
        assertNull(location.placeName(point))
    }

    @Test
    fun `forecast opens hourly first and keeps daily rows with peak chances through refresh`() {
        val named = Weather.Current(null, Coordinates(48.85, 2.35), 18.0, 0, true, locationName = "Paris")
        val reading = mutableStateOf(named)
        val requests = mutableListOf<ForecastPeriod>()
        val today = LocalDate.now()
        host.get().setContent {
            HomePulseTheme {
                ForecastDialog(BoardSettings(fahrenheit = false), reading.value, { _, period ->
                    requests += period
                    when (period) {
                        ForecastPeriod.Hourly -> listOf(ForecastHour(today.atTime(12, 0), 0, 20.0, true, 0))
                        ForecastPeriod.Daily -> listOf(ForecastDay(today, 61, 12.0, 22.0, 45, cloudCover = 90))
                    }
                }, {})
            }
        }
        ui.onNodeWithText("Paris").assertIsDisplayed()
        val hourly = ui.onNodeWithText("Hourly").assertIsSelected()
        val daily = ui.onNodeWithText("Daily")
        assertTrue(hourly.fetchSemanticsNode().boundsInRoot.left < daily.fetchSemanticsNode().boundsInRoot.left)
        ui.onNodeWithText("Next 24 hours · Local time").assertDoesNotExist()
        ui.onNodeWithText("Sunny - 0% rain").assertIsDisplayed()
        assertEquals(listOf(ForecastPeriod.Hourly), requests)
        daily.performClick().assertIsSelected()
        ui.onNodeWithText("High / Low").assertDoesNotExist()
        assertForecastColumns(today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US), "Overcast - 45% rain", "22°C")
        ui.onNodeWithText("12°C").assertIsDisplayed()
        reading.value = named.copy(refresh = Weather.Refresh.Updating)
        ui.onNodeWithText("Updating…").assertIsDisplayed()
        ui.onNodeWithText("22°C").assertIsDisplayed()
        assertEquals(listOf(ForecastPeriod.Hourly, ForecastPeriod.Daily), requests)
    }

    @Test
    fun `tablet forecast leaves room for the condition and chance on one line in both tabs`() {
        val current = Weather.Current(null, Coordinates(48.85, 2.35), 2.0, 0, true)
        val date = LocalDate.now()
        host.get().setContent {
            HomePulseTheme {
                Box(Modifier.size(452.dp, 560.dp)) {
                    ForecastContent(BoardSettings(clockMode = ClockMode.Twelve, fahrenheit = false), current) { _, period ->
                        when (period) {
                            ForecastPeriod.Hourly -> listOf(ForecastHour(date.atTime(12, 0), 71, 1.0, true, 10, cloudCover = 70))
                            ForecastPeriod.Daily -> listOf(ForecastDay(date, 71, -2.0, 1.0, 10, cloudCover = 70))
                        }
                    }
                }
            }
        }
        fun assertSingleLine(condition: String) {
            val middle = ui.onNodeWithText(condition).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
            val temp = ui.onNodeWithText("1°C").fetchSemanticsNode().boundsInRoot
            assertEquals(temp.height, middle.height)
        }
        assertSingleLine("Partly cloudy - 10% snow")
        ui.onNodeWithText("Daily").performClick()
        assertSingleLine("Partly cloudy - 10% snow")
    }

    @Test
    fun `narrow forecast keeps three aligned columns and omits missing chances`() {
        val current = Weather.Current(null, Coordinates(48.85, 2.35), 2.0, 0, true)
        val noon = LocalDate.now().atTime(12, 0)
        host.get().setContent {
            HomePulseTheme {
                Box(Modifier.size(320.dp, 560.dp)) {
                    ForecastContent(BoardSettings(clockMode = ClockMode.TwentyFour, fahrenheit = false), current) { _, _ ->
                        listOf(
                            ForecastHour(noon, 71, 1.0, true, 10, cloudCover = 100),
                            ForecastHour(noon.plusHours(1), 53, 11.0, true, 55, cloudCover = 70),
                            ForecastHour(noon.plusHours(2), 3, -2.0, true, 20),
                            ForecastHour(noon.plusHours(3), 71, -3.0, true),
                        )
                    }
                }
            }
        }
        val first = assertForecastColumns("12:00", "Overcast - 10% snow", "1°C")
        val second = assertForecastColumns("13:00", "Partly cloudy - 55% drizzle", "11°C")
        assertEquals(first, second)
        ui.onNodeWithText("Overcast - 20% snow").assertIsDisplayed()
        ui.onNodeWithText("Snow").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("Precipitation:", substring = true).assertDoesNotExist()
    }

    private fun assertForecastColumns(label: String, condition: String, temperature: String): List<Float> {
        fun bounds(text: String) = ui.onNodeWithText(text).assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val left = bounds(label)
        val middle = bounds(condition)
        val right = bounds(temperature)
        assertTrue(left.right < middle.left && middle.right < right.left)
        assertTrue(left.center.y in middle.top..middle.bottom && right.center.y in middle.top..middle.bottom)
        return listOf(left.left, middle.left, right.right)
    }

    @Test
    fun `a stale first forecast day is not labeled Today`() {
        val zone = ZoneId.of("Pacific/Kiritimati")
        val yesterday = LocalDate.now(zone).minusDays(1)
        val current = Weather.Current(null, Coordinates(1.87, -157.4), 27.0, 0, true, zone = zone)
        host.get().setContent {
            HomePulseTheme {
                ForecastContent(BoardSettings(), current) { _, period ->
                    if (period == ForecastPeriod.Daily) listOf(ForecastDay(yesterday, 0, 22.0, 30.0)) else emptyList()
                }
            }
        }
        ui.onNodeWithText("Daily").performClick()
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
