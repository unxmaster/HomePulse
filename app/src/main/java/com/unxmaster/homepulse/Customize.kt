package com.unxmaster.homepulse

import android.app.TimePickerDialog
import android.hardware.Sensor
import android.hardware.SensorManager
import android.text.format.DateFormat
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onFirstVisible
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInspectionMode
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import kotlinx.coroutines.launch
import java.time.LocalTime
import java.time.ZoneId
import kotlin.math.roundToInt
import com.unxmaster.homepulse.BoardSize as Dimens

@Composable
fun MemoDialog(memo: String, onSave: suspend (String) -> Boolean, onDismiss: () -> Unit) {
    var draft by rememberSaveable { mutableStateOf(memo) }
    var saving by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(if (memo.isEmpty()) R.string.add_memo else R.string.edit_memo)) },
        text = {
            OutlinedTextField(
                draft, onValueChange = { if (it.length <= MaxMemoLength) draft = it },
                modifier = Modifier.fillMaxWidth(),
                readOnly = saving,
                label = { Text(stringResource(R.string.memo_hint)) },
                minLines = 2, maxLines = 5,
                supportingText = {
                    Text(stringResource(R.string.memo_length, draft.length, MaxMemoLength))
                },
            )
        },
        dismissButton = { TextButton(onDismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) } },
        confirmButton = {
            Button(
                onClick = {
                    saving = true
                    scope.launch {
                        if (onSave(draft.trim())) onDismiss() else saving = false
                    }
                },
                enabled = !saving && (memo.isNotEmpty() || draft.isNotBlank()),
            ) {
                Text(stringResource(if (draft.isBlank() && memo.isNotEmpty()) R.string.clear else R.string.save))
            }
        },
    )
}

@Composable
fun CustomizeDialog(
    settings: BoardSettings,
    agenda: Agenda?,
    onChange: ((BoardSettings) -> BoardSettings) -> Unit,
    notificationAccess: Boolean,
    onNotificationAccess: () -> Unit,
    onPick: () -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onChooseCity: () -> Unit,
    onUseCurrentLocation: (() -> Unit)?,
    onScreenSaver: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.padding(Dimens.regular)) {
            CustomizePanel(
                settings, agenda, onChange, notificationAccess, onNotificationAccess,
                onPick, onRemove, onClear, onChooseCity, onUseCurrentLocation, onScreenSaver, onDismiss,
            )
        }
    }
}

@Composable
private fun CustomizePanel(
    settings: BoardSettings,
    agenda: Agenda?,
    onChange: ((BoardSettings) -> BoardSettings) -> Unit,
    notificationAccess: Boolean,
    onNotificationAccess: () -> Unit,
    onPick: () -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
    onChooseCity: () -> Unit,
    onUseCurrentLocation: (() -> Unit)?,
    onScreenSaver: () -> Unit,
    onDismiss: () -> Unit,
) {
    Surface(
        modifier = Modifier.widthIn(max = Dimens.panel).fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
    ) {
        Column(Modifier.padding(horizontal = Dimens.large, vertical = Dimens.regular)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.customize), style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                TextButton(onDismiss) { Text(stringResource(R.string.done)) }
            }
            Column(
                Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                    .padding(vertical = Dimens.gap),
                verticalArrangement = Arrangement.spacedBy(Dimens.regular),
            ) {
                Options(R.string.scene, Palette.entries, settings.palette, { value ->
                    onChange { it.copy(palette = value) }
                }) { palette ->
                    Landscape(palette.scene, Modifier.fillMaxWidth().height(Dimens.touch))
                    OptionLabel(
                        stringResource(
                            when (palette) {
                                Palette.Twilight -> R.string.twilight
                                Palette.Lagoon -> R.string.lagoon
                                Palette.Ember -> R.string.ember
                            },
                        ),
                    )
                }
                PhotoChoices(settings.photos, onPick, onRemove, onClear)
                if (settings.photos.size > 1) {
                    Options(R.string.slide_order, SlideOrder.entries, settings.slideOrder, { value ->
                        onChange { it.copy(slideOrder = value) }
                    }) { order ->
                        OptionLabel(stringResource(if (order == SlideOrder.Ordered) R.string.ordered else R.string.random))
                    }
                    Options(R.string.slide_interval, Interval.entries, settings.interval, { value ->
                        onChange { it.copy(interval = value) }
                    }) { interval ->
                        OptionLabel(
                            if (interval.seconds < 60) stringResource(R.string.seconds, interval.seconds)
                            else stringResource(R.string.minutes, interval.seconds / 60),
                        )
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Options(R.string.clock_format, ClockMode.entries, settings.clockMode, { value ->
                    onChange { it.copy(clockMode = value) }
                }) { mode ->
                    OptionLabel(
                        stringResource(
                            when (mode) {
                                ClockMode.System -> R.string.system
                                ClockMode.Twelve -> R.string.twelve_hour
                                ClockMode.TwentyFour -> R.string.twenty_four_hour
                            },
                        ),
                    )
                }
                Column {
                    Toggle(R.string.show_date, settings.showDate) { show -> onChange { it.copy(showDate = show) } }
                    Toggle(R.string.show_calendar, settings.showCalendar) { show ->
                        onChange { it.copy(showCalendar = show, calendarRequested = false) }
                    }
                }
                if (settings.showCalendar) {
                    val layouts = listOf(Position.Left, Position.Right, Position.Center)
                    Options(R.string.agenda_layout, layouts, settings.position, { value ->
                        onChange { it.copy(position = value) }
                    }) { position ->
                        OptionLabel(
                            stringResource(
                                when (position) {
                                    Position.Left -> R.string.clock_left_events_right
                                    Position.Right -> R.string.clock_right_events_left
                                    Position.Center -> R.string.clock_events_centered
                                },
                            ),
                        )
                    }
                    CalendarChoices(agenda, settings.calendarIds, onChange)
                    Column {
                        Toggle(R.string.screen_saver_calendar, settings.showScreenSaverCalendar) { show ->
                            onChange { it.copy(showScreenSaverCalendar = show) }
                        }
                        Text(
                            stringResource(R.string.screen_saver_calendar_hint),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.small)) {
                    Toggle(R.string.show_weather, settings.showWeather) { show -> onChange { it.copy(showWeather = show) } }
                    if (settings.showWeather) {
                        val automatic = if (onUseCurrentLocation == null) R.string.current_location else R.string.location_denied
                        Text(
                            settings.city?.label ?: stringResource(automatic),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(Dimens.small)) {
                            OutlinedButton(onChooseCity) {
                                Text(stringResource(if (settings.city == null) R.string.choose_city else R.string.change_city))
                            }
                            if (onUseCurrentLocation != null) {
                                TextButton(onUseCurrentLocation) { Text(stringResource(R.string.use_current_location)) }
                            }
                        }
                    }
                }
                if (settings.showWeather) {
                    Options(R.string.temperature, listOf(false, true), settings.fahrenheit, { value ->
                        onChange { it.copy(fahrenheit = value) }
                    }) { useFahrenheit ->
                        OptionLabel(stringResource(if (useFahrenheit) R.string.fahrenheit else R.string.celsius))
                    }
                    WeatherCredits()
                }
                Column {
                    Toggle(R.string.show_memo, settings.showMemo) { show -> onChange { it.copy(showMemo = show) } }
                    Toggle(R.string.show_music, settings.showMusic) { show -> onChange { it.copy(showMusic = show) } }
                    if (settings.showMusic) {
                        Text(
                            stringResource(if (notificationAccess) R.string.music_ready else R.string.music_access_hint),
                            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        TextButton(onNotificationAccess) {
                            Text(stringResource(if (notificationAccess) R.string.clock_manage_access else R.string.music_access))
                        }
                    }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                Column(verticalArrangement = Arrangement.spacedBy(Dimens.small)) {
                    val context = LocalContext.current
                    val hasLightSensor = LocalInspectionMode.current || remember(context) {
                        context.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_LIGHT) != null
                    }
                    val adaptive = settings.brightnessMode == BrightnessMode.Adaptive && hasLightSensor
                    Options(R.string.display_brightness, BrightnessMode.entries, settings.brightnessMode, { mode ->
                        onChange { it.copy(brightnessMode = mode) }
                    }) { mode ->
                        OptionLabel(stringResource(
                            if (mode == BrightnessMode.System) R.string.follow_system else R.string.homepulse_adaptive,
                        ))
                    }
                    if (adaptive) {
                        BrightnessLimits(settings, onChange)
                    } else if (!hasLightSensor) {
                        Text(
                            stringResource(R.string.light_sensor_missing),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Options(R.string.keep_board_on, ScreenOnMode.entries, settings.screenOnMode, { value ->
                        onChange { it.copy(screenOnMode = value) }
                    }) { mode ->
                        OptionLabel(
                            stringResource(
                                when (mode) {
                                    ScreenOnMode.Charging -> R.string.charging_only
                                    ScreenOnMode.System -> R.string.system_timeout
                                },
                            ),
                        )
                    }
                    Text(
                        stringResource(
                            when (settings.screenOnMode) {
                                ScreenOnMode.Charging -> R.string.charging_only_hint
                                ScreenOnMode.System -> R.string.system_timeout_hint
                            },
                        ),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Toggle(R.string.sleep_mode, settings.sleepEnabled) { enabled ->
                        onChange { it.copy(sleepEnabled = enabled) }
                    }
                    if (settings.sleepEnabled) {
                        if (adaptive) {
                            Options(R.string.during_sleep, SleepAction.entries, settings.sleepAction, { action ->
                                onChange { it.copy(sleepAction = action) }
                            }) { action ->
                                OptionLabel(stringResource(
                                    if (action == SleepAction.DimOnly) R.string.dim_only else R.string.allow_screen_timeout,
                                ))
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(Dimens.small)) {
                            SleepTime(R.string.sleep_start, settings.sleepStart, settings.clockMode) { time ->
                                onChange { it.copy(sleepStart = time) }
                            }
                            SleepTime(R.string.sleep_end, settings.sleepEnd, settings.clockMode) { time ->
                                onChange { it.copy(sleepEnd = time) }
                            }
                        }
                        val allDay = settings.sleepStart == settings.sleepEnd
                        Text(
                            if (adaptive && settings.dimDuringSleep) {
                                stringResource(
                                    if (allDay) R.string.dim_all_day else R.string.dim_hint, settings.minBrightness,
                                )
                            } else stringResource(if (allDay) R.string.sleep_all_day else R.string.sleep_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    OutlinedButton(onScreenSaver) { Text(stringResource(R.string.screen_saver_setup)) }
                }
            }
        }
    }
}

@Composable
private fun BrightnessLimits(settings: BoardSettings, onChange: ((BoardSettings) -> BoardSettings) -> Unit) {
    var range by remember(settings.minBrightness, settings.maxBrightness) {
        mutableStateOf(settings.minBrightness.toFloat()..settings.maxBrightness.toFloat())
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.small)) {
        Text(
            stringResource(R.string.dark_room, range.start.roundToInt()),
            Modifier.weight(1f), style = MaterialTheme.typography.labelLarge,
        )
        Text(
            stringResource(R.string.bright_room, range.endInclusive.roundToInt()),
            Modifier.weight(1f), textAlign = TextAlign.End, style = MaterialTheme.typography.labelLarge,
        )
    }
    RangeSlider(
        value = range,
        onValueChange = { range = it },
        valueRange = 1f..100f,
        onValueChangeFinished = {
            val minimum = range.start.roundToInt()
            val maximum = range.endInclusive.roundToInt()
            onChange { it.copy(minBrightness = minimum, maxBrightness = maximum) }
        },
    )
    Text(
        stringResource(R.string.adaptive_hint),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
internal fun PhotoChoices(
    photos: List<String>,
    onPick: () -> Unit,
    onRemove: (String) -> Unit,
    onClear: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.small)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                SectionTitle(R.string.photos)
                if (photos.isNotEmpty()) {
                    Text(
                        pluralStringResource(R.plurals.photos_selected, photos.size, photos.size),
                        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
                    )
                }
            }
            if (photos.isNotEmpty()) TextButton(onClear) { Text(stringResource(R.string.clear)) }
            OutlinedButton(onPick, enabled = photos.size < MaxPhotos) {
                Text(stringResource(if (photos.isEmpty()) R.string.add_photos else R.string.add))
            }
        }
        if (photos.isEmpty()) {
            Text(
                stringResource(R.string.photo_hint, MaxPhotos),
                style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
            )
        } else {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Dimens.small),
                verticalArrangement = Arrangement.spacedBy(Dimens.small),
            ) {
                photos.forEachIndexed { index, photo ->
                    key(photo) {
                        PhotoThumbnail(photo, index + 1) { onRemove(photo) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PhotoThumbnail(photo: String, number: Int, onRemove: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    var load by remember(photo) { mutableStateOf(false) }
    var unavailable by remember(photo) { mutableStateOf(false) }
    Box(
        Modifier.size(Dimens.photoThumbnail).clip(MaterialTheme.shapes.medium).background(colors.surfaceVariant)
            .onFirstVisible(minFractionVisible = 0f) { load = true },
    ) {
        if (load) {
            AsyncImage(
                model = photo, contentDescription = stringResource(R.string.photo_number, number),
                modifier = Modifier.fillMaxSize(), contentScale = ContentScale.Crop,
                onError = { unavailable = true },
                onSuccess = { unavailable = false },
            )
        }
        if (unavailable) {
            Text(
                stringResource(R.string.photo_unavailable),
                Modifier.align(Alignment.BottomCenter).padding(Dimens.tiny),
                style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center,
            )
        }
        Box(
            Modifier.align(Alignment.TopEnd).size(Dimens.touch)
                .clickable(role = Role.Button, onClick = onRemove).padding(Dimens.tiny),
            contentAlignment = Alignment.TopEnd,
        ) {
            Icon(
                painterResource(R.drawable.ic_close), stringResource(R.string.remove_photo, number),
                Modifier.size(Dimens.large).background(colors.surface.copy(alpha = 0.85f), CircleShape)
                    .padding(Dimens.tiny),
                tint = colors.onSurface,
            )
        }
    }
}

@Composable
private fun RowScope.SleepTime(@StringRes label: Int, time: LocalTime, mode: ClockMode, onSet: (LocalTime) -> Unit) {
    val context = LocalContext.current
    val system24Hour = DateFormat.is24HourFormat(context)
    val clock = time.clockText(mode, system24Hour, LocalConfiguration.current.locales[0])
    var editing by rememberSaveable { mutableStateOf(false) }
    Surface(
        onClick = { editing = true },
        modifier = Modifier.weight(1f).semantics { role = Role.Button },
        shape = MaterialTheme.shapes.medium,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(
            Modifier.heightIn(min = Dimens.touch).padding(Dimens.small),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(stringResource(label), style = MaterialTheme.typography.labelLarge)
            Text(
                listOfNotNull(clock.digits, clock.period).joinToString(" "),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.primary,
            )
        }
    }
    if (editing) {
        DisposableEffect(context, mode, system24Hour) {
            val picker = TimePickerDialog(
                context, { _, hour, minute -> onSet(LocalTime.of(hour, minute)) },
                time.hour, time.minute, mode.uses24Hour(system24Hour),
            )
            picker.setTitle(label)
            picker.setOnDismissListener { editing = false }
            picker.show()
            onDispose {
                picker.setOnDismissListener(null)
                picker.dismiss()
            }
        }
    }
}

@Composable
private fun CalendarChoices(
    agenda: Agenda?,
    selectedIds: Set<String>?,
    onChange: ((BoardSettings) -> BoardSettings) -> Unit,
) {
    val calendars = (agenda as? Agenda.Upcoming)?.calendars.orEmpty()
    Column {
        Row(
            Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            SectionTitle(R.string.calendars)
            if (calendars.size > 1) {
                val all = calendars.selectedIds(selectedIds).size == calendars.size
                TextButton({ onChange { it.copy(calendarIds = if (all) emptySet() else null) } }) {
                    Text(stringResource(if (all) R.string.clear_all else R.string.select_all))
                }
            }
        }
        if (calendars.isEmpty()) {
            val message = when (agenda) {
                Agenda.PermissionRequired -> R.string.calendar_help
                Agenda.Unavailable -> R.string.calendar_unavailable
                is Agenda.Upcoming -> R.string.no_calendars
                else -> R.string.calendar_loading
            }
            Text(stringResource(message), style = MaterialTheme.typography.bodyMedium)
        }
        calendars.forEach { calendar ->
            val checked = selectedIds == null || calendar.id in selectedIds
            Row(
                Modifier.fillMaxWidth().toggleable(checked, role = Role.Checkbox) { enabled ->
                    onChange { current ->
                        val ids = current.calendarIds ?: calendars.selectedIds(null)
                        current.copy(calendarIds = if (enabled) ids + calendar.id else ids - calendar.id)
                    }
                }.heightIn(min = Dimens.touch),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
            ) {
                Checkbox(checked, onCheckedChange = null)
                Column(Modifier.weight(1f).padding(vertical = Dimens.tiny)) {
                    Text(
                        calendar.name.ifBlank { stringResource(R.string.unnamed_calendar, calendar.id) },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    if (calendar.account.isNotBlank() && calendar.account != calendar.name) {
                        Text(
                            calendar.account, style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(@StringRes title: Int) {
    Text(
        stringResource(title), style = MaterialTheme.typography.titleMedium,
        modifier = Modifier.semantics { heading() },
    )
}

@Composable
private fun <T> Options(
    @StringRes title: Int,
    items: List<T>,
    current: T,
    onSelect: (T) -> Unit,
    content: @Composable (T) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.small)) {
        SectionTitle(title)
        Row(
            Modifier.selectableGroup().height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(Dimens.small),
        ) {
            items.forEach { option ->
                val selected = option == current
                val colors = MaterialTheme.colorScheme
                Surface(
                    modifier = Modifier.weight(1f),
                    shape = MaterialTheme.shapes.medium,
                    color = if (selected) colors.primary.copy(alpha = 0.14f) else colors.surfaceVariant,
                    contentColor = if (selected) colors.primary else colors.onSurface,
                    border = if (selected) BorderStroke(Dimens.hairline, colors.primary) else null,
                ) {
                    Column(
                        Modifier.selectable(selected, role = Role.RadioButton, onClick = { onSelect(option) })
                            .fillMaxHeight().heightIn(min = Dimens.touch),
                        verticalArrangement = Arrangement.Center,
                    ) {
                        content(option)
                    }
                }
            }
        }
    }
}

@Composable
private fun OptionLabel(text: String) {
    Text(
        text, modifier = Modifier.fillMaxWidth().padding(horizontal = Dimens.tiny, vertical = Dimens.small),
        textAlign = TextAlign.Center, style = MaterialTheme.typography.labelLarge,
    )
}

@Composable
private fun Toggle(@StringRes label: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = Dimens.touch),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        Switch(checked, onCheckedChange = null)
    }
}

@Preview(widthDp = 500, heightDp = 1024)
@Preview(name = "Narrow settings", widthDp = 328, heightDp = 740)
@Composable
fun CustomizePreview() {
    val settings = BoardSettings(
        city = City("Paris, FR", 48.85, 2.35), calendarIds = setOf("1", "3"),
        brightnessMode = BrightnessMode.Adaptive, sleepAction = SleepAction.DimOnly,
    )
    val agenda = Agenda.Upcoming(
        emptyList(), ZoneId.systemDefault(),
        listOf(
            CalendarSource("1", "Family", "Personal"),
            CalendarSource("2", "Work", "Office"),
            CalendarSource("3", "Holidays", ""),
        ),
    )
    HomePulseTheme { CustomizePanel(settings, agenda, {}, false, {}, {}, {}, {}, {}, {}, {}, {}) }
}

@Preview(name = "Calendar off", widthDp = 500, heightDp = 800)
@Composable
fun CalendarOffPreview() {
    val settings = BoardSettings(showCalendar = false, screenOnMode = ScreenOnMode.System, sleepEnabled = false)
    HomePulseTheme { CustomizePanel(settings, null, {}, false, {}, {}, {}, {}, {}, null, {}, {}) }
}
