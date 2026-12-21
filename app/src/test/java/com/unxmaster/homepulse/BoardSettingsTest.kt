package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime
import java.util.Locale

@OptIn(ExperimentalCoroutinesApi::class)
class BoardSettingsTest {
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
