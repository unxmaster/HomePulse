package com.unxmaster.homepulse

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unxmaster.homepulse.BoardSize as Dimens

@Composable
fun TimerDialog(
    timer: BoardTimer?,
    clockAccess: Boolean,
    synced: Boolean,
    onClockAccess: () -> Unit,
    onStart: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss) {
        TimerPanel(timer, clockAccess, synced, onClockAccess, onStart, onClear, onDismiss)
    }
}

@Composable
private fun TimerPanel(
    timer: BoardTimer?,
    clockAccess: Boolean,
    synced: Boolean,
    onClockAccess: () -> Unit,
    onStart: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    var hours by rememberSaveable { mutableStateOf("") }
    var minutes by rememberSaveable { mutableStateOf("") }
    var seconds by rememberSaveable { mutableStateOf("") }
    val duration = timerSeconds(hours, minutes, seconds)
    val sentToClock = timer?.sentToClock == true
    Surface(Modifier.widthIn(max = Dimens.panel), shape = MaterialTheme.shapes.extraLarge) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(Dimens.large),
            verticalArrangement = Arrangement.spacedBy(Dimens.large),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.set_timer), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (timer != null) {
                    TextButton(onClear) {
                        Text(stringResource(if (sentToClock) R.string.hide_countdown else R.string.clear_timer))
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(Dimens.small)) {
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.small)) {
                    TimerField(stringResource(R.string.timer_hours), hours, ImeAction.Next) { hours = it }
                    TimerField(stringResource(R.string.timer_minutes), minutes, ImeAction.Next) { minutes = it }
                    TimerField(stringResource(R.string.timer_seconds), seconds, ImeAction.Done) { seconds = it }
                }
                if (duration == null && listOf(hours, minutes, seconds).any { (it.toIntOrNull() ?: 0) > 0 }) {
                    Text(stringResource(R.string.timer_range), color = MaterialTheme.colorScheme.error)
                } else {
                    Text(
                        stringResource(if (sentToClock) R.string.clock_timer_running else R.string.clock_timer_hint),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Column {
                val status = when {
                    !clockAccess -> R.string.clock_sync_explain
                    synced -> R.string.clock_synced
                    sentToClock -> R.string.clock_not_synced
                    else -> R.string.clock_sync_ready
                }
                Text(
                    stringResource(status), style = MaterialTheme.typography.bodyMedium,
                    color = if (synced) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClockAccess) {
                    Text(stringResource(if (clockAccess) R.string.clock_manage_access else R.string.clock_sync_setup))
                }
            }
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(Dimens.small)) {
                TextButton(onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(onClick = { duration?.let(onStart) }, enabled = duration != null) {
                    Text(stringResource(if (sentToClock) R.string.start_another_timer else R.string.start_timer))
                }
            }
        }
    }
}

@Composable
private fun RowScope.TimerField(label: String, value: String, imeAction: ImeAction, onChange: (String) -> Unit) {
    val style = MaterialTheme.typography.headlineSmall.copy(textAlign = TextAlign.Center, fontFeatureSettings = "tnum")
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        OutlinedTextField(
            value = value,
            onValueChange = { if (it.length <= 2 && it.all(Char::isDigit)) onChange(it) },
            modifier = Modifier.padding(top = Dimens.small).fillMaxWidth().semantics { contentDescription = label },
            singleLine = true, textStyle = style,
            placeholder = { Text(stringResource(R.string.timer_placeholder, 0), Modifier.fillMaxWidth(), style = style) },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = imeAction),
        )
    }
}

@Composable
fun TimerReadout(timer: BoardTimer, compact: Boolean, actions: BoardActions) = key(timer) {
    val remaining by remember { timer.ticks(SystemClock::elapsedRealtime) }
        .collectAsStateWithLifecycle(timer.remainingSeconds(SystemClock.elapsedRealtime()))
    val finished = remaining == 0
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val (action, onTap) = when {
        finished -> R.string.dismiss_timer to actions.clearTimer
        timer.sentToClock -> R.string.open_clock_timers to actions.openClockTimers
        else -> R.string.set_timer to actions.openTimer
    }
    Surface(
        shape = CircleShape, color = colors.surface.copy(alpha = 0.74f),
        contentColor = colors.onSurface,
        border = BorderStroke(Dimens.hairline, if (finished) colors.primary else colors.outline),
    ) {
        Row(
            Modifier.clickable(role = Role.Button, onClickLabel = stringResource(action), onClick = onTap)
                .heightIn(min = Dimens.touch).padding(horizontal = Dimens.regular, vertical = Dimens.tiny),
            horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (finished) {
                Text(
                    stringResource(R.string.timer_finished), Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    color = colors.primary, style = type.titleLarge,
                )
                Text(stringResource(R.string.done), style = type.labelLarge)
            } else {
                if (timer.pausedSeconds != null) {
                    Text(stringResource(R.string.timer_paused), color = colors.primary, style = type.labelLarge)
                } else {
                    CircularProgressIndicator(
                        progress = { remaining.toFloat() / timer.durationSeconds },
                        modifier = Modifier.size(if (compact) Dimens.icon else Dimens.large),
                        trackColor = colors.outline,
                    )
                }
                val style = if (compact) type.headlineSmall else type.displaySmall
                BasicText(
                    text = timerText(remaining, LocalConfiguration.current.locales[0]),
                    style = style.copy(color = colors.onSurface, fontFeatureSettings = "tnum"), maxLines = 1,
                    autoSize = TextAutoSize.StepBased(Dimens.dateMin, style.fontSize),
                )
            }
        }
    }
}

@Preview(name = "Timer setup", widthDp = 340)
@Composable
fun TimerSetupPreview() {
    HomePulseTheme { TimerPanel(null, false, false, {}, {}, {}, {}) }
}

@Preview(name = "Clock timer", widthDp = 320)
@Composable
fun ClockTimerPreview() {
    HomePulseTheme {
        TimerPanel(BoardTimer(60, SystemClock.elapsedRealtime(), ClockTarget(null, "HomePulse")), true, true, {}, {}, {}, {})
    }
}

@Preview(name = "Paused timer", widthDp = 224)
@Composable
fun PausedTimerPreview() {
    HomePulseTheme {
        TimerReadout(BoardTimer(5400, 0, ClockTarget(null, "HomePulse"), pausedSeconds = 4202), true, previewActions)
    }
}

@Preview(name = "Finished timer")
@Composable
fun FinishedTimerPreview() {
    HomePulseTheme {
        TimerReadout(BoardTimer(1, SystemClock.elapsedRealtime() - 1000), true, previewActions)
    }
}
