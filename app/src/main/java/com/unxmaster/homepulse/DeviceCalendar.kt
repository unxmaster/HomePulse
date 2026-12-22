package com.unxmaster.homepulse

import android.content.ContentResolver
import android.database.ContentObserver
import android.database.sqlite.SQLiteException
import android.provider.CalendarContract
import android.provider.CalendarContract.Instances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset.UTC
import java.time.ZonedDateTime

private const val AgendaDays = 7L

sealed interface Agenda {
    data object Loading : Agenda
    data object PermissionRequired : Agenda
    data object Unavailable : Agenda
    data class Upcoming(val events: List<CalendarEvent>, val zone: ZoneId) : Agenda {
        fun occurrence(key: String?) = key?.let { events.firstOrNull { event -> event.key == key } }
    }
}

data class CalendarEvent(
    val id: Long,
    val title: String,
    val begin: Instant,
    val end: Instant,
    val allDay: Boolean,
    val location: String = "",
    val description: String = "",
    val calendarName: String = "",
) {
    // Recurrences share an event ID. Keep the occurrence, not its position in the list.
    val key = "$id:$begin"

    // All-day timestamps encode calendar dates at UTC midnight, not instants in the user's zone.
    private fun localTime(time: Instant, zone: ZoneId) =
        if (allDay) time.atZone(UTC).toLocalDate().atStartOfDay(zone) else time.atZone(zone)

    fun startIn(zone: ZoneId) = localTime(begin, zone)
    fun endIn(zone: ZoneId) = localTime(end, zone)
    fun lastDate(zone: ZoneId): LocalDate = endIn(zone).toLocalDate().minusDays(if (allDay) 1 else 0)
}

internal fun upcomingEvents(events: List<CalendarEvent>, now: ZonedDateTime): List<CalendarEvent> {
    val until = now.toLocalDate().plusDays(AgendaDays).atStartOfDay(now.zone)
    return events.asSequence()
        .filter { it.endIn(now.zone) > now && it.startIn(now.zone) < until }
        .sortedWith(compareBy({ it.startIn(now.zone) }, { it.end }, { it.title }))
        .toList()
}

class DeviceCalendar(private val resolver: ContentResolver) {
    private fun changes() = callbackFlow {
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) {
                trySend(Unit)
            }
        }
        resolver.registerContentObserver(CalendarContract.CONTENT_URI, true, observer)
        trySend(Unit)
        awaitClose { resolver.unregisterContentObserver(observer) }
    }.conflate()

    fun agenda(): Flow<Agenda> {
        val days = minuteTicks().map { it.toLocalDate() to ZoneId.systemDefault() }.distinctUntilChanged()
        // Expand recurring instances only on calendar edits, day/zone changes or a new subscription.
        val week = combine(changes(), days) { _, (day, zone) -> readWeek(day, zone) }
        return combine(week, minuteTicks()) { events, _ ->
            val now = ZonedDateTime.now()
            if (events == null) Agenda.Unavailable else Agenda.Upcoming(upcomingEvents(events, now), now.zone)
        }.catch { error ->
            when (error) {
                is SecurityException -> emit(Agenda.PermissionRequired)
                is SQLiteException, is IllegalArgumentException -> emit(Agenda.Unavailable)
                else -> throw error
            }
        }.flowOn(Dispatchers.IO)
    }

    private fun readWeek(day: LocalDate, zone: ZoneId): List<CalendarEvent>? {
        // Include both the device-midnight and UTC-midnight boundaries before filtering locally.
        val until = day.plusDays(AgendaDays)
        val from = minOf(day.atStartOfDay(zone).toInstant(), day.atStartOfDay(UTC).toInstant())
        val to = maxOf(until.atStartOfDay(zone).toInstant(), until.atStartOfDay(UTC).toInstant())
        val projection = arrayOf(
            Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
            Instances.STATUS, Instances.SELF_ATTENDEE_STATUS,
            Instances.EVENT_LOCATION, Instances.DESCRIPTION, Instances.CALENDAR_DISPLAY_NAME,
        )
        return Instances.query(resolver, projection, from.toEpochMilli(), to.toEpochMilli())?.use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    if (rows.getInt(5) == Instances.STATUS_CANCELED ||
                        rows.getInt(6) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED
                    ) continue
                    add(
                        CalendarEvent(
                            rows.getLong(0), rows.getString(1).orEmpty(), Instant.ofEpochMilli(rows.getLong(2)),
                            Instant.ofEpochMilli(rows.getLong(3)), rows.getInt(4) != 0,
                            location = rows.getString(7).orEmpty(), description = rows.getString(8).orEmpty(),
                            calendarName = rows.getString(9).orEmpty(),
                        ),
                    )
                }
            }
        }
    }
}
