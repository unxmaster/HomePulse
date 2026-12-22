package com.unxmaster.homepulse

import android.text.format.DateFormat
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.em
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.unxmaster.homepulse.BoardSize as Dimens

internal fun CalendarEvent.timeLabels(zone: ZoneId, mode: ClockMode, system24Hour: Boolean, locale: Locale) =
    listOf(startIn(zone), endIn(zone)).map {
        val time = it.toLocalTime().clockText(mode, system24Hour, locale)
        if (time.period == null) time.digits else "${time.digits} ${time.period}"
    }

@Composable
internal fun AgendaPanel(
    agenda: Agenda,
    today: LocalDate,
    mode: ClockMode,
    system24Hour: Boolean,
    onOpen: (CalendarEvent) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val shadow = boardTextShadow()
    val titleStyle = type.titleMedium.copy(fontSize = Dimens.agendaTitle, shadow = shadow, color = colors.onSurface)
    val timeStyle = type.bodyLarge.copy(
        fontSize = Dimens.agendaTime, letterSpacing = 0.em, shadow = shadow, color = colors.onSurface,
    )
    val detailStyle = type.bodyLarge.copy(shadow = shadow, color = colors.onSurface)
    val message = when (agenda) {
        Agenda.Loading -> R.string.calendar_loading
        Agenda.Unavailable -> R.string.calendar_unavailable
        Agenda.PermissionRequired -> R.string.calendar_denied
        is Agenda.Upcoming -> if (agenda.events.isEmpty()) R.string.calendar_empty else R.string.upcoming
    }
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(Dimens.tiny)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(Dimens.small),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(Dimens.large), tint = colors.primary)
            Text(
                stringResource(message), Modifier.semantics { heading() },
                style = type.headlineSmall.copy(shadow = shadow), color = colors.onSurface,
            )
        }
        if (agenda == Agenda.PermissionRequired) {
            Text(stringResource(R.string.calendar_help), style = timeStyle)
        } else if (agenda is Agenda.Upcoming && agenda.events.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxWidth()) {
                items(agenda.events, key = CalendarEvent::key) { event ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.open_event)) {
                                onOpen(event)
                            }
                            .heightIn(min = Dimens.touch)
                            .padding(vertical = Dimens.small),
                    ) {
                        Text(
                            event.title.ifBlank { stringResource(R.string.untitled_event) },
                            modifier = Modifier.fillMaxWidth(), style = titleStyle, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        event.Schedule(agenda.zone, mode, system24Hour, timeStyle, today)
                        EventPreviewLine(R.drawable.ic_location, R.string.event_location, event.location, detailStyle)
                        EventPreviewLine(R.drawable.ic_memo, R.string.event_notes, event.description, detailStyle)
                    }
                }
            }
        }
    }
}

@Composable
private fun EventPreviewLine(@DrawableRes icon: Int, @StringRes label: Int, value: String, style: TextStyle) {
    if (value.isBlank()) return
    val preview = remember(value) { value.trim().lineSequence().joinToString(" ") }
    Row(
        horizontalArrangement = Arrangement.spacedBy(Dimens.small),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(icon), stringResource(label), Modifier.size(Dimens.icon),
            tint = MaterialTheme.colorScheme.primary,
        )
        Text(preview, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun CalendarEvent.Schedule(
    zone: ZoneId,
    mode: ClockMode,
    system24Hour: Boolean,
    style: TextStyle,
    today: LocalDate? = null,
) {
    val locale = LocalConfiguration.current.locales[0]
    val detailed = today == null
    val dateFormat = remember(locale, detailed) {
        val skeleton = if (detailed) "yMMMEd" else "MMMd"
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, skeleton), locale)
    }
    val start = startIn(zone).toLocalDate()
    val last = lastDate(zone)
    val date = when {
        start != last -> stringResource(R.string.event_range, start.format(dateFormat), last.format(dateFormat))
        start == today -> stringResource(R.string.today)
        start == today?.plusDays(1) -> stringResource(R.string.tomorrow)
        else -> start.format(dateFormat)
    }
    val time = if (allDay) stringResource(R.string.all_day) else {
        val (from, to) = timeLabels(zone, mode, system24Hour, locale)
        if (detailed && start != last) {
            Text(
                stringResource(R.string.event_overnight, start.format(dateFormat), from, last.format(dateFormat), to),
                style = style,
            )
            return
        }
        stringResource(R.string.event_range, from, to)
    }
    if (detailed) {
        Text(stringResource(R.string.event_when, date, time), style = style)
    } else {
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(date, Modifier.padding(end = Dimens.small), style = style)
            Text(time, style = style)
        }
    }
}

@Composable
internal fun EventDialog(event: CalendarEvent, zone: ZoneId, mode: ClockMode, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        text = { EventDetails(event, zone, mode, DateFormat.is24HourFormat(LocalContext.current)) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun EventDetails(event: CalendarEvent, zone: ZoneId, mode: ClockMode, system24Hour: Boolean) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Dimens.gap)) {
        if (event.calendarName.isNotBlank()) {
            Text(event.calendarName, style = type.labelLarge, color = colors.primary)
        }
        Text(
            event.title.ifBlank { stringResource(R.string.untitled_event) },
            Modifier.semantics { heading() }, style = type.headlineSmall, color = colors.onSurface,
        )
        event.Schedule(zone, mode, system24Hour, type.bodyLarge)
        if (event.location.isNotBlank()) {
            Text(stringResource(R.string.event_location), style = type.labelLarge, color = colors.primary)
            Text(event.location)
        }
        if (event.description.isNotBlank()) {
            Text(stringResource(R.string.event_notes), style = type.labelLarge, color = colors.primary)
            Text(event.description)
        }
    }
}

@Preview(name = "Overnight details", widthDp = 360)
@Composable
fun EventDetailsPreview() {
    val train = CalendarEvent(
        5, "Overnight train", Instant.parse("2026-12-27T05:30:00Z"), Instant.parse("2026-12-27T15:15:00Z"), false,
        location = "Union Station", description = "Meet at the main entrance.", calendarName = "HomePulse Test",
    )
    HomePulseTheme {
        Surface {
            Column(Modifier.padding(Dimens.large)) {
                EventDetails(train, ZoneId.of("America/Los_Angeles"), ClockMode.Twelve, false)
            }
        }
    }
}
