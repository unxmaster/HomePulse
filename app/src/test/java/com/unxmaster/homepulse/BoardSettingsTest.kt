package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class BoardSettingsTest {
    @Test
    fun `screen saver requires a separate calendar opt-in and hides events on lock or loss of permission`() {
        val settings = BoardSettings()
        assertFalse(settings.allowsScreenSaverCalendar(hasPermission = true, deviceLocked = false))
        val optedIn = settings.copy(showScreenSaverCalendar = true)
        assertTrue(optedIn.allowsScreenSaverCalendar(hasPermission = true, deviceLocked = false))
        assertFalse(optedIn.allowsScreenSaverCalendar(hasPermission = true, deviceLocked = true))
        assertFalse(optedIn.allowsScreenSaverCalendar(hasPermission = false, deviceLocked = false))
        assertFalse(optedIn.copy(showCalendar = false).allowsScreenSaverCalendar(true, false))
    }

    @Test
    fun `charging board and screen saver pause from 11 pm up to but not including 6 am`() {
        val settings = BoardSettings()
        for (saver in listOf(false, true)) {
            fun awake(time: LocalTime) = settings.allowsAlwaysOn(true, time, saver)
            assertTrue(awake(LocalTime.of(22, 59, 59)))
            assertFalse(awake(LocalTime.of(23, 0)))
            assertFalse(awake(LocalTime.MIDNIGHT))
            assertFalse(awake(LocalTime.of(5, 59, 59)))
            assertTrue(awake(LocalTime.of(6, 0)))
        }
    }

    @Test
    fun `a daytime sleep period respects minutes and matching times pause the whole day`() {
        val settings = BoardSettings(sleepStart = LocalTime.of(12, 15), sleepEnd = LocalTime.of(13, 45))
        assertTrue(settings.allowsAlwaysOn(true, LocalTime.MIDNIGHT, false))
        assertFalse(settings.allowsAlwaysOn(true, LocalTime.of(12, 15), false))
        assertFalse(settings.allowsAlwaysOn(true, LocalTime.of(13, 44), true))
        assertTrue(settings.allowsAlwaysOn(true, LocalTime.of(13, 45), true))
        val allDay = settings.copy(sleepEnd = settings.sleepStart)
        assertFalse(allDay.allowsAlwaysOn(true, LocalTime.NOON, false))
        assertFalse(allDay.allowsAlwaysOn(true, settings.sleepStart, true))
    }

    @Test
    fun `disabling sleep never enables battery use and system timeout still permits a charging saver`() {
        val settings = BoardSettings(sleepEnabled = false)
        for (saver in listOf(false, true)) {
            assertFalse(settings.allowsAlwaysOn(false, LocalTime.NOON, saver))
            assertTrue(settings.allowsAlwaysOn(true, LocalTime.MIDNIGHT, saver))
        }
        val system = BoardSettings(screenOnMode = ScreenOnMode.System)
        assertFalse(system.allowsAlwaysOn(true, LocalTime.NOON, false))
        assertTrue(system.allowsAlwaysOn(true, LocalTime.NOON, true))
        assertFalse(system.allowsAlwaysOn(true, LocalTime.MIDNIGHT, true))
    }

    @Test
    fun `clock follows system preference unless explicitly overridden`() {
        val midnight = LocalTime.MIDNIGHT
        assertEquals(ClockText("00:00", null), midnight.clockText(ClockMode.System, true, Locale.US))
        assertEquals(ClockText("12:00", "AM"), midnight.clockText(ClockMode.System, false, Locale.US))
        assertEquals(ClockText("12:00", "PM"), LocalTime.NOON.clockText(ClockMode.Twelve, true, Locale.US))
        val morning = LocalTime.of(7, 5)
        assertEquals(ClockText("07:05", null), morning.clockText(ClockMode.TwentyFour, false, Locale.US))
    }

    @Test
    fun `clock refreshes on the next minute boundary including a change of date`() = runTest {
        val start = LocalDateTime.of(2026, 12, 31, 23, 59, 59, 750_000_000)
        val midnight = LocalDateTime.of(2027, 1, 1, 0, 0)
        val ticks = minuteTicks { start.plusNanos(currentTime * 1_000_000) }.take(3).toList()
        assertEquals(listOf(start, midnight, midnight.plusMinutes(1)), ticks)
    }

    @Test
    fun `timer combines the three wheel values and rejects zero and out of range selections`() {
        assertEquals(5, timerSeconds(0, 0, 5))
        assertEquals(3723, timerSeconds(1, 2, 3))
        assertNull(timerSeconds(0, 0, 0))
        assertNull(timerSeconds(-1, 0, 0))
        assertNull(timerSeconds(0, 60, 0))
        assertNull(timerSeconds(1, 0, 60))
        assertNull(timerSeconds(1, 0, -1))
    }

    @Test
    fun `timer respects the Android Clock duration bounds without truncation`() {
        assertEquals(1, timerSeconds(0, 0, 1))
        assertEquals(86_399, timerSeconds(23, 59, 59))
        assertEquals(86_400, timerSeconds(24, 0, 0))
        assertNull(timerSeconds(24, 0, 1))
        assertNull(timerSeconds(25, 0, 0))
    }

    @Test
    fun `timer skips elapsed seconds after resuming and finishes on the original deadline`() = runTest {
        val timer = BoardTimer(durationSeconds = 10, startedAtMillis = 500)
        assertEquals(10, timer.remainingSeconds(1499))
        assertEquals(listOf(3, 2, 1, 0), timer.ticks { 8250 + currentTime }.toList())
        assertEquals(2250L, currentTime)
        assertEquals(listOf(0), timer.ticks { 15_000L }.toList())
    }

    @Test
    fun `timer shows hours only when needed and pads minutes and seconds`() {
        assertEquals("01:02:03", timerText(3723, Locale.US))
        assertEquals("01:00:00", timerText(3600, Locale.US))
        assertEquals("59:59", timerText(3599, Locale.US))
        assertEquals("00:05", timerText(5, Locale.US))
    }

    @Test
    fun `slideshow emits immediately and wraps in order at the chosen interval`() = runTest {
        val frames = slideshow(listOf("b", "a", "c"), Interval.Minute).take(4).toList()
        assertEquals(listOf("b", "a", "c", "b"), frames)
        assertEquals(180_000L, currentTime)
    }

    @Test
    fun `empty and single selections are static without scheduling a timer`() = runTest {
        assertEquals(listOf(null), slideshow(emptyList(), Interval.TenSeconds).toList())
        assertEquals(listOf("a"), slideshow(listOf("a"), Interval.TenSeconds).toList())
        assertEquals(0L, currentTime)
    }
}
