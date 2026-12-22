package com.unxmaster.homepulse

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Locale

class DeviceCalendarTest {
    private val pacific = ZoneId.of("America/Los_Angeles")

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
