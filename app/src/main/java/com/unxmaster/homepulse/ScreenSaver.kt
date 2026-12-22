package com.unxmaster.homepulse

import android.os.SystemClock
import android.text.format.DateFormat
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.tooling.preview.Preview
import kotlinx.coroutines.delay
import java.time.Instant
import java.time.ZoneId
import com.unxmaster.homepulse.BoardSize as Dimens

internal sealed interface SaverPanel {
    data object Timer : SaverPanel
    data object Forecast : SaverPanel
    data class Event(val key: String) : SaverPanel
}

internal class ScreenSaverSession(onExit: () -> Unit, canReadCalendar: () -> Boolean) {
    var panel by mutableStateOf<SaverPanel?>(null)
        private set
    var timer by mutableStateOf<BoardTimer?>(null)
        private set

    val actions = BoardActions(
        customize = null,
        editMemo = null,
        openWeather = { panel = SaverPanel.Forecast },
        openTimer = { panel = SaverPanel.Timer },
        openClockTimers = null,
        clearTimer = ::clearTimer,
        openEvent = { if (canReadCalendar()) panel = SaverPanel.Event(it.key) },
        exitScreenSaver = onExit,
    )

    fun dismiss() {
        panel = null
    }

    fun startTimer(seconds: Int, now: Long) {
        timer = BoardTimer(seconds, now)
        dismiss()
    }

    suspend fun alertAtDeadline(now: () -> Long, alert: suspend () -> Unit) {
        val current = timer ?: return
        delay(current.startedAtMillis + current.durationSeconds * 1_000L - now())
        if (timer != current) return
        dismiss()
        alert()
    }

    fun clearTimer() {
        timer = null
        dismiss()
    }
}

@Composable
internal fun ScreenSaverBoard(
    settings: BoardSettings,
    weather: Weather,
    agenda: Agenda?,
    session: ScreenSaverSession,
    forecast: suspend (Coordinates, ForecastPeriod) -> List<ForecastEntry>,
) {
    val panel = session.panel
    Box(if (panel == null) Modifier else Modifier.clearAndSetSemantics {}) {
        LiveBoard(settings, weather, session.actions, session.timer, agenda)
    }
    if (panel == null) return

    // A DreamService doesn't always have an Activity token. Keep controls in the dream window.
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.58f))
                .clearAndSetSemantics {}
                .clickable(interactionSource = null, indication = null, onClick = session::dismiss),
        )
        Box(Modifier.safeDrawingPadding().padding(Dimens.regular).semantics { dialog() }) {
            when (panel) {
                SaverPanel.Timer -> TimerPanel(
                    session.timer, clockAccess = false, synced = false, onClockAccess = null,
                    onStart = { session.startTimer(it, SystemClock.elapsedRealtime()) },
                    onClear = session::clearTimer, onDismiss = session::dismiss,
                )
                SaverPanel.Forecast -> SaverDetails(session::dismiss) {
                    ForecastContent(settings, weather, forecast)
                }
                is SaverPanel.Event -> {
                    val event = (agenda as? Agenda.Upcoming)?.occurrence(panel.key)
                    if (event == null) {
                        LaunchedEffect(panel) { session.dismiss() }
                    } else {
                        SaverDetails(session::dismiss) {
                            EventDetails(event, agenda.zone, settings.clockMode, DateFormat.is24HourFormat(LocalContext.current))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SaverDetails(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Surface(Modifier.widthIn(max = Dimens.panel).fillMaxWidth(), shape = MaterialTheme.shapes.extraLarge) {
        Column(Modifier.padding(Dimens.large), verticalArrangement = Arrangement.spacedBy(Dimens.gap)) {
            Box(Modifier.weight(1f, fill = false)) { content() }
            TextButton(onDismiss, Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.done), style = MaterialTheme.typography.titleLarge)
            }
        }
    }
}

@Preview(name = "Event in screen saver", widthDp = 1024, heightDp = 600)
@Preview(name = "Phone event in screen saver", widthDp = 360, heightDp = 800)
@Composable
fun ScreenSaverEventPreview() {
    val event = CalendarEvent(
        1, "Evening walk", Instant.parse("2026-12-22T04:00:00Z"), Instant.parse("2026-12-22T04:45:00Z"), false,
        location = "Riverside Park", description = "Meet at the footbridge.", calendarName = "Family",
    )
    val session = remember { ScreenSaverSession({}, { true }).apply { actions.openEvent(event) } }
    HomePulseTheme {
        ScreenSaverBoard(
            BoardSettings(showScreenSaverCalendar = true), Weather.Loading,
            Agenda.Upcoming(listOf(event), ZoneId.of("America/Los_Angeles")), session,
        ) { _, _ -> emptyList() }
    }
}
