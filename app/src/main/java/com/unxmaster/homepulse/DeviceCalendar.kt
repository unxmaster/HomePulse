package com.unxmaster.homepulse

import android.content.ContentResolver
import android.content.ContentUris
import android.database.ContentObserver
import android.database.sqlite.SQLiteException
import android.provider.CalendarContract
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Instances
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.transformLatest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset.UTC
import java.time.ZonedDateTime
import kotlin.time.Duration.Companion.minutes

private const val AgendaDays = 7L

data class CalendarSource(val id: String, val name: String, val account: String)

internal fun List<CalendarSource>.selectedIds(selection: Set<String>?): Set<String> =
    map { it.id }.filterTo(mutableSetOf()) { selection == null || it in selection }

sealed interface Agenda {
    data object Loading : Agenda
    data object PermissionRequired : Agenda
    data object Unavailable : Agenda
    data class Upcoming(
        val events: List<CalendarEvent>,
        val zone: ZoneId,
        val calendars: List<CalendarSource> = emptyList(),
    ) : Agenda {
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

// The provider snapshot is ordered from local midnight. All-day events only expire at
// a day boundary, when observeWeek replaces the snapshot. Keep it intact for clock changes.
internal fun Agenda.Upcoming.remainingAt(now: Instant): Agenda.Upcoming {
    if (events.none { !it.allDay && it.end <= now }) return this
    return copy(events = events.filter { it.allDay || it.end > now })
}

@OptIn(ExperimentalCoroutinesApi::class)
internal fun observeWeek(
    changes: Flow<Unit>,
    calendarIds: Flow<Set<String>?>,
    readWeek: (LocalDate, ZoneId, Set<String>?) -> Agenda.Upcoming?,
): Flow<Agenda> {
    val days = minuteTicks().map { it.toLocalDate() to ZoneId.systemDefault() }.distinctUntilChanged()
    return combine(changes, days, calendarIds) { _, (day, zone), ids -> Triple(day, zone, ids) }
        .transformLatest { (day, zone, ids) ->
            // A calendar change or new selection supersedes a pending retry.
            while (true) {
                val week = try {
                    readWeek(day, zone, ids) ?: Agenda.Unavailable
                } catch (_: SecurityException) {
                    Agenda.PermissionRequired
                } catch (_: SQLiteException) {
                    Agenda.Unavailable
                } catch (_: IllegalArgumentException) {
                    Agenda.Unavailable
                }
                emit(week)
                if (week != Agenda.Unavailable) break
                delay(1.minutes)
            }
        }.retryWhen { error, _ ->
            // If attaching the observer itself failed, there is no live subscription to keep.
            if (error !is SQLiteException && error !is IllegalArgumentException) return@retryWhen false
            emit(Agenda.Unavailable)
            delay(1.minutes)
            true
        }.catch { error ->
            if (error is SecurityException) emit(Agenda.PermissionRequired) else throw error
        }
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

    fun agenda(calendarIds: Flow<Set<String>?>): Flow<Agenda> {
        val week = observeWeek(changes(), calendarIds, ::readWeek)
        return combine(week, minuteTicks()) { snapshot, _ ->
            if (snapshot is Agenda.Upcoming) snapshot.remainingAt(Instant.now()) else snapshot
        }.flowOn(Dispatchers.IO)
    }

    private fun readCalendars(): List<CalendarSource>? {
        val projection = arrayOf(Calendars._ID, Calendars.CALENDAR_DISPLAY_NAME, Calendars.ACCOUNT_NAME)
        return resolver.query(
            Calendars.CONTENT_URI, projection, "${Calendars.VISIBLE} = 1", null,
            "${Calendars.CALENDAR_DISPLAY_NAME} COLLATE NOCASE, ${Calendars.ACCOUNT_NAME}",
        )?.use { rows ->
            buildList {
                while (rows.moveToNext()) {
                    add(CalendarSource(rows.getString(0), rows.getString(1).orEmpty(), rows.getString(2).orEmpty()))
                }
            }
        }
    }

    private fun readWeek(day: LocalDate, zone: ZoneId, selection: Set<String>?): Agenda.Upcoming? {
        val calendars = readCalendars() ?: return null
        val ids = calendars.selectedIds(selection)
        if (ids.isEmpty()) return Agenda.Upcoming(emptyList(), zone, calendars)

        // Include both the device-midnight and UTC-midnight boundaries before filtering locally.
        val until = day.plusDays(AgendaDays)
        val from = minOf(day.atStartOfDay(zone).toInstant(), day.atStartOfDay(UTC).toInstant())
        val to = maxOf(until.atStartOfDay(zone).toInstant(), until.atStartOfDay(UTC).toInstant())
        val projection = arrayOf(
            Instances.EVENT_ID, Instances.TITLE, Instances.BEGIN, Instances.END, Instances.ALL_DAY,
            Instances.STATUS, Instances.SELF_ATTENDEE_STATUS,
            Instances.EVENT_LOCATION, Instances.DESCRIPTION, Instances.CALENDAR_DISPLAY_NAME,
        )
        val uri = Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this, from.toEpochMilli())
            ContentUris.appendId(this, to.toEpochMilli())
        }.build()
        val where = "${Instances.VISIBLE} = 1 AND ${Instances.CALENDAR_ID} IN (${ids.joinToString { "?" }})"
        val events = resolver.query(uri, projection, where, ids.toTypedArray(), null)?.use { rows ->
            buildList<CalendarEvent> {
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
        } ?: return null
        return Agenda.Upcoming(upcomingEvents(events, day.atStartOfDay(zone)), zone, calendars)
    }
}
