package com.unxmaster.homepulse

import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.AlarmClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.Dialog
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.unxmaster.homepulse.BoardSize as Dimens
import kotlin.math.roundToInt

@Composable
fun TimerDialog(
    timer: BoardTimer?,
    clockAccess: Boolean,
    synced: Boolean,
    onClockAccess: () -> Unit,
    onStart: (Int, ComponentName?) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val packages = LocalContext.current.packageManager
    val choices = remember(packages) {
        val intent = Intent(AlarmClock.ACTION_SET_TIMER)
        val resolved = intent.resolveActivity(packages)
        val apps = packages.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
            .associate { ComponentName(it.activityInfo.packageName, it.activityInfo.name) to it.loadLabel(packages).toString() }
        // A resolver activity can open successfully without the user ever selecting a Clock.
        if (resolved != null && resolved in apps) mapOf(resolved to apps.getValue(resolved)) else apps
    }
    var pending by rememberSaveable { mutableStateOf<Int?>(null) }
    Dialog(onDismissRequest = onDismiss) {
        TimerPanel(timer, clockAccess, synced, onClockAccess, onStart = { seconds ->
            if (choices.size > 1) pending = seconds else onStart(seconds, choices.keys.singleOrNull())
        }, onClear, onDismiss)
    }
    pending?.let { seconds ->
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(stringResource(R.string.choose_clock)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    choices.forEach { (component, label) ->
                        TextButton({ onStart(seconds, component) }, Modifier.fillMaxWidth()) {
                            Text(if (choices.values.count { it == label } > 1) "$label (${component.packageName})" else label)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ pending = null }) { Text(stringResource(R.string.back_to_timer)) } },
        )
    }
}

@Composable
internal fun TimerPanel(
    timer: BoardTimer?,
    clockAccess: Boolean,
    synced: Boolean,
    onClockAccess: (() -> Unit)?,
    onStart: (Int) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val hours = rememberPagerState { 25 }
    val minutes = rememberPagerState { 60 }
    val seconds = rememberPagerState { 60 }
    val duration = timerSeconds(hours.currentPage, minutes.currentPage, seconds.currentPage)
    val scrolling = hours.isScrollInProgress || minutes.isScrollInProgress || seconds.isScrollInProgress
    val sentToClock = timer?.sentToClock == true
    Surface(Modifier.widthIn(max = Dimens.panel), shape = MaterialTheme.shapes.extraLarge) {
        Column(
            Modifier.padding(horizontal = Dimens.large, vertical = Dimens.regular),
            verticalArrangement = Arrangement.spacedBy(Dimens.gap),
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
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.gap),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.small)) {
                    TimerWheel(stringResource(R.string.timer_hours), hours)
                    TimerWheel(stringResource(R.string.timer_minutes), minutes)
                    TimerWheel(stringResource(R.string.timer_seconds), seconds)
                }
                if (duration == null && hours.currentPage == 24) {
                    Text(stringResource(R.string.timer_range), color = MaterialTheme.colorScheme.error)
                } else {
                    val hint = when {
                        onClockAccess == null -> R.string.screen_saver_timer_hint
                        sentToClock -> R.string.clock_timer_running
                        timer != null -> R.string.silent_timer_hint
                        else -> R.string.clock_timer_hint
                    }
                    Text(
                        stringResource(hint),
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (onClockAccess != null) {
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
            }
            Row(Modifier.align(Alignment.End), horizontalArrangement = Arrangement.spacedBy(Dimens.small)) {
                TextButton(onDismiss) { Text(stringResource(R.string.cancel)) }
                Button(onClick = { duration?.let(onStart) }, enabled = duration != null && !scrolling) {
                    Text(stringResource(if (sentToClock) R.string.start_another_timer else R.string.start_timer))
                }
            }
        }
    }
}

@Composable
private fun RowScope.TimerWheel(label: String, state: PagerState) {
    val colors = MaterialTheme.colorScheme
    val max = state.pageCount - 1
    val selected = stringResource(R.string.timer_digits, state.currentPage)
    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = colors.onSurfaceVariant)
        Column(
            Modifier.padding(top = Dimens.small).background(colors.surfaceVariant, MaterialTheme.shapes.large),
        ) {
            TimerArrow(label, state, increase = true)
            VerticalPager(
                state = state,
                flingBehavior = PagerDefaults.flingBehavior(state, pagerSnapDistance = PagerSnapDistance.atMost(max)),
                modifier = Modifier.fillMaxWidth().height(Dimens.touch + Dimens.regular).clearAndSetSemantics {
                    contentDescription = label
                    stateDescription = selected
                    progressBarRangeInfo = ProgressBarRangeInfo(state.currentPage.toFloat(), 0f..max.toFloat(), max - 1)
                    setProgress { value ->
                        val page = value.roundToInt().coerceIn(0, max)
                        if (page == state.currentPage) return@setProgress false
                        state.requestScrollToPage(page)
                        true
                    }
                },
            ) { page ->
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    val style = MaterialTheme.typography.displaySmall
                    BasicText(
                        stringResource(R.string.timer_digits, page),
                        style = style.copy(color = colors.onSurface, fontFeatureSettings = "tnum"),
                        maxLines = 1, autoSize = TextAutoSize.StepBased(Dimens.dateMin, style.fontSize),
                    )
                }
            }
            TimerArrow(label, state, increase = false)
        }
    }
}

@Composable
private fun TimerArrow(label: String, state: PagerState, increase: Boolean) {
    val nextPage = state.currentPage + if (increase) 1 else -1
    IconButton(
        onClick = { state.requestScrollToPage(nextPage) },
        enabled = nextPage in 0 until state.pageCount,
        modifier = Modifier.fillMaxWidth().height(Dimens.touch),
        colors = IconButtonDefaults.iconButtonColors(contentColor = MaterialTheme.colorScheme.primary),
    ) {
        Icon(
            painterResource(R.drawable.ic_chevron_up),
            stringResource(if (increase) R.string.timer_increase else R.string.timer_decrease, label),
            Modifier.size(Dimens.large).rotate(if (increase) 0f else 180f),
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
        timer.sentToClock && actions.openClockTimers != null -> R.string.open_clock_timers to actions.openClockTimers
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
                if (!timer.sentToClock && actions.exitScreenSaver == null) {
                    Text(stringResource(R.string.silent_timer), color = colors.primary, style = type.labelLarge)
                } else if (timer.pausedSeconds != null) {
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
@Preview(name = "Landscape timer setup", widthDp = 500, heightDp = 320)
@Composable
fun TimerSetupPreview() {
    HomePulseTheme { TimerPanel(null, false, false, {}, {}, {}, {}) }
}

@Preview(name = "Screen saver timer", widthDp = 328)
@Composable
fun ScreenSaverTimerPreview() {
    HomePulseTheme { TimerPanel(null, false, false, null, {}, {}, {}) }
}

@Preview(name = "Clock timer", widthDp = 320)
@Composable
fun ClockTimerPreview() {
    HomePulseTheme {
        TimerPanel(BoardTimer(60, SystemClock.elapsedRealtime(), ClockTarget("clock", "HomePulse")), true, true, {}, {}, {}, {})
    }
}

@Preview(name = "Paused timer", widthDp = 224)
@Composable
fun PausedTimerPreview() {
    HomePulseTheme {
        TimerReadout(BoardTimer(5400, 0, ClockTarget("clock", "HomePulse"), pausedSeconds = 4202), true, previewActions)
    }
}

@Preview(name = "Finished timer")
@Composable
fun FinishedTimerPreview() {
    HomePulseTheme {
        TimerReadout(BoardTimer(1, SystemClock.elapsedRealtime() - 1000), true, previewActions)
    }
}
