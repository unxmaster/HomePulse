package com.unxmaster.homepulse

import android.text.format.DateFormat
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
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
    portrait: Boolean,
    short: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val upcoming = agenda as? Agenda.Upcoming
    val message = when {
        agenda == Agenda.Unavailable -> R.string.calendar_unavailable
        upcoming?.events.isNullOrEmpty() -> R.string.calendar_empty
        else -> R.string.upcoming
    }
    Surface(
        modifier, shape = MaterialTheme.shapes.large, color = colors.surface.copy(alpha = 0.8f),
        contentColor = colors.onSurface, border = BorderStroke(Dimens.hairline, colors.outline),
    ) {
        Column(
            Modifier.padding(horizontal = Dimens.regular, vertical = if (short) Dimens.tiny else Dimens.gap),
            verticalArrangement = Arrangement.spacedBy(Dimens.small),
        ) {
            if (!short || message != R.string.upcoming) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(Dimens.small),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(painterResource(R.drawable.ic_calendar), null, Modifier.size(Dimens.icon), tint = colors.primary)
                    Text(stringResource(message), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
                }
            }
            if (upcoming == null || upcoming.events.isEmpty()) return@Column
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val width = maxOf(Dimens.agendaItemWidth, maxWidth / 5)
                val item = if (portrait) Modifier.fillMaxWidth() else Modifier.width(width).padding(end = Dimens.gap)
                val rows: LazyListScope.() -> Unit = {
                    items(upcoming.events, key = { "${it.id}:${it.begin}" }) { event ->
                        AgendaEntry(event, upcoming.zone, today, mode, system24Hour, portrait, item)
                    }
                }

                if (portrait) LazyColumn(verticalArrangement = Arrangement.spacedBy(Dimens.gap), content = rows)
                else LazyRow(content = rows)
            }
        }
    }
}

@Composable
private fun AgendaEntry(
    event: CalendarEvent,
    zone: ZoneId,
    today: LocalDate,
    mode: ClockMode,
    system24Hour: Boolean,
    portrait: Boolean,
    modifier: Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val dateFormat = remember(locale) {
        DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, "MMMd"), locale)
    }
    val start = event.startIn(zone).toLocalDate()
    val last = event.lastDate(zone)
    val date = when {
        start != last -> stringResource(R.string.event_range, start.format(dateFormat), last.format(dateFormat))
        start == today -> stringResource(R.string.today)
        start == today.plusDays(1) -> stringResource(R.string.tomorrow)
        else -> start.format(dateFormat)
    }
    val time = if (event.allDay) stringResource(R.string.all_day) else {
        val (from, to) = event.timeLabels(zone, mode, system24Hour, locale)
        stringResource(R.string.event_range, from, to)
    }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    Column(modifier.semantics(mergeDescendants = true) {}) {
        if (!portrait) Text(date, style = type.labelLarge, color = colors.primary)
        Text(
            event.title.ifBlank { stringResource(R.string.untitled_event) },
            style = type.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        Text(
            if (portrait) stringResource(R.string.event_schedule, date, time) else time,
            style = type.bodyMedium, color = colors.onSurfaceVariant,
        )
    }
}
