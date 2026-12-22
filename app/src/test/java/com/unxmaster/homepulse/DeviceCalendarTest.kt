package com.unxmaster.homepulse

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class DeviceCalendarTest {
    private val pacific = ZoneId.of("America/Los_Angeles")

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a transient observer registration failure reattaches without reopening the board`() = runTest {
        var attempts = 0
        val changes = flow {
            if (++attempts == 1) throw IllegalArgumentException("Provider unavailable")
            emit(Unit)
        }
        val week = Agenda.Upcoming(emptyList(), pacific)
        val results = observeWeek(changes, flowOf(null)) { _, _, _ -> week }.take(2).toList()
        assertEquals(listOf(Agenda.Unavailable, week), results)
        assertEquals(60_000L, currentTime)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a failed query retries and an observer change interrupts the next retry`() = runTest {
        val changes = flow {
            emit(Unit)
            delay(61_000)
            emit(Unit)
        }
        val week = Agenda.Upcoming(emptyList(), pacific)
        var reads = 0
        val results = observeWeek(changes, flowOf(null)) { _, _, _ ->
            when (++reads) {
                1 -> throw IllegalArgumentException("Provider unavailable")
                2 -> null
                else -> week
            }
        }.take(3).toList()
        assertEquals(listOf(Agenda.Unavailable, Agenda.Unavailable, week), results)
        assertEquals(61_000, currentTime)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `revoked access does not poll but a new selection refreshes the same subscription`() = runTest {
        val ids = flow {
            emit(setOf("1"))
            delay(90_000)
            emit(setOf("2"))
        }
        val week = Agenda.Upcoming(emptyList(), pacific)
        val results = observeWeek(flowOf(Unit), ids) { _, _, selection ->
            if (selection == setOf("1")) throw SecurityException("Calendar permission revoked")
            week
        }.take(2).toList()
        assertEquals(listOf(Agenda.PermissionRequired, week), results)
        assertEquals(90_000, currentTime)
    }

    @Test
    fun `calendar selection uses visible IDs even for duplicate names and missing sources`() {
        val sources = listOf(
            CalendarSource("1", "Shared", "Work"),
            CalendarSource("2", "Shared", "Personal"),
            CalendarSource("3", "Holidays", "Personal"),
        )
        assertEquals(setOf("1", "2", "3"), sources.selectedIds(null))
        assertEquals(setOf("2", "3"), sources.selectedIds(setOf("2", "3", "4")))
        assertEquals(emptySet<String>(), sources.selectedIds(setOf("4")))
        assertEquals(emptySet<String>(), sources.selectedIds(emptySet()))
    }

    @Test
    fun `details follow the selected recurrence when the calendar changes`() {
        val first = CalendarEvent(
            7, "Walk", Instant.parse("2026-12-22T04:00:00Z"), Instant.parse("2026-12-22T04:45:00Z"), false,
        )
        val next = first.copy(begin = first.begin.plusSeconds(86400), end = first.end.plusSeconds(86400))
        val updated = next.copy(location = "Park", description = "Bring water")
        val agenda = Agenda.Upcoming(listOf(first, updated), pacific)

        assertEquals(updated, agenda.occurrence(next.key))
        assertNull(agenda.copy(events = listOf(first)).occurrence(next.key))
    }

    @Test
    fun `all-day dates stay local through the final day even across a daylight saving change`() {
        val trip = CalendarEvent(
            1, "Trip", Instant.parse("2026-03-07T00:00:00Z"), Instant.parse("2026-03-10T00:00:00Z"), true,
        )
        for (zone in listOf(pacific, ZoneId.of("Asia/Tokyo"))) {
            assertEquals(LocalDate.of(2026, 3, 7), trip.startIn(zone).toLocalDate())
            assertEquals(LocalDate.of(2026, 3, 9), trip.lastDate(zone))
            val midnight = LocalDate.of(2026, 3, 10).atStartOfDay(zone)
            assertEquals(listOf(trip), upcomingEvents(listOf(trip), midnight.minusMinutes(1)))
            assertEquals(emptyList<CalendarEvent>(), upcomingEvents(listOf(trip), midnight))
        }
    }

    @Test
    fun `overnight event shows both local dates and honors the board clock override`() {
        val train = CalendarEvent(
            2, "Train", Instant.parse("2026-12-27T05:30:00Z"), Instant.parse("2026-12-27T15:15:00Z"), false,
        )
        assertEquals(LocalDate.of(2026, 12, 26), train.startIn(pacific).toLocalDate())
        assertEquals(LocalDate.of(2026, 12, 27), train.lastDate(pacific))
        assertEquals(listOf("9:30 PM", "7:15 AM"), train.timeLabels(pacific, ClockMode.Twelve, true, Locale.US))
        assertEquals(listOf("21:30", "07:15"), train.timeLabels(pacific, ClockMode.TwentyFour, false, Locale.US))
    }

    @Test
    fun `minute updates expire timed events without dropping all-day events or mutating the day snapshot`() {
        val midnight = LocalDate.of(2026, 12, 21).atStartOfDay(pacific)
        val allDay = CalendarEvent(
            1, "Holiday", Instant.parse("2026-12-21T00:00:00Z"), Instant.parse("2026-12-22T00:00:00Z"), true,
        )
        val evening = CalendarEvent(
            2, "Walk", midnight.plusHours(17).toInstant(), midnight.plusHours(18).toInstant(), false,
        )
        val ongoing = evening.copy(id = 3, begin = midnight.toInstant(), end = midnight.plusHours(20).toInstant())
        val week = Agenda.Upcoming(upcomingEvents(listOf(evening, ongoing, allDay), midnight), pacific)

        assertEquals(listOf(allDay, ongoing), week.remainingAt(evening.end).events)
        assertEquals(listOf(allDay), week.remainingAt(ongoing.end).events)
        assertSame(week, week.remainingAt(evening.end.minusSeconds(1)))
        assertEquals(listOf(allDay, ongoing, evening), week.events)
    }

    @Test
    fun `agenda orders occurrences by local start and excludes ended and next-week events`() {
        val now = ZonedDateTime.of(2026, 12, 21, 18, 40, 0, 0, pacific)
        fun occurrence(start: ZonedDateTime) =
            CalendarEvent(3, "Walk", start.toInstant(), start.plusMinutes(45).toInstant(), false)
        val ended = occurrence(now.minusMinutes(45))
        val ongoing = occurrence(now.minusMinutes(15))
        val tonight = occurrence(now.plusHours(1))
        val tomorrow = CalendarEvent(
            4, "Museum", Instant.parse("2026-12-22T00:00:00Z"), Instant.parse("2026-12-23T00:00:00Z"), true,
        )
        val nextWeek = now.toLocalDate().plusDays(7).atStartOfDay(pacific)
        val last = occurrence(nextWeek.minusMinutes(1))
        val events = listOf(tomorrow, ended, occurrence(nextWeek), last, tonight, ongoing)

        assertEquals(listOf(ongoing, tonight, tomorrow, last), upcomingEvents(events, now))
        assertEquals(tomorrow.startIn(pacific).toLocalDate(), tomorrow.lastDate(pacific))
    }
}
