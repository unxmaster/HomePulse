package com.unxmaster.homepulse

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.io.IOException
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import kotlin.math.roundToInt
import com.unxmaster.homepulse.BoardSize as Dimens

private const val ProviderUrl = "https://open-meteo.com/"

private fun condition(code: Int, daytime: Boolean = true) = when (code) {
    0 -> if (daytime) R.string.sunny else R.string.clear_night
    1 -> R.string.mostly_clear
    2 -> R.string.partly_cloudy
    3 -> R.string.overcast
    45, 48 -> R.string.fog
    51, 53, 55 -> R.string.drizzle
    56, 57 -> R.string.freezing_drizzle
    66, 67 -> R.string.freezing_rain
    61, 63, 65 -> R.string.rain
    71, 73, 75, 77, 85, 86 -> R.string.snow
    80, 81, 82 -> R.string.showers
    95, 96, 99 -> R.string.thunderstorm
    else -> R.string.weather
}

private fun weatherIcon(code: Int, daytime: Boolean = true) = when (code) {
    0, 1 -> if (daytime) R.drawable.ic_sun else R.drawable.ic_moon
    2 -> if (daytime) R.drawable.ic_weather else R.drawable.ic_cloud
    3, 45, 48 -> R.drawable.ic_cloud
    71, 73, 75, 77, 85, 86 -> R.drawable.ic_snow
    95, 96, 99 -> R.drawable.ic_storm
    in 51..82 -> R.drawable.ic_rain
    else -> R.drawable.ic_weather
}

@Composable
fun WeatherReadout(
    city: City?,
    fahrenheit: Boolean,
    weather: Weather,
    onClick: (() -> Unit)?,
    compact: Boolean,
    shadow: Shadow,
) {
    val current = (weather as? Weather.Current)?.takeIf { it.city == city }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val setup = weather == Weather.PermissionRequired || weather == Weather.LocationUnavailable
    val action = if (onClick == null) Modifier else Modifier.clickable(
        role = Role.Button, onClickLabel = if (setup) null else stringResource(R.string.open_weather), onClick = onClick,
    )
    Row(
        action.heightIn(min = Dimens.touch),
        horizontalArrangement = Arrangement.spacedBy(if (compact) Dimens.small else Dimens.regular),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(current?.let { weatherIcon(it.code, it.daytime) } ?: R.drawable.ic_weather),
            contentDescription = null, tint = colors.primary,
            modifier = Modifier.size(if (compact) Dimens.generous else Dimens.touch),
        )
        if (current != null) {
            Text(
                temperature(current.celsius, fahrenheit),
                style = (if (compact) type.headlineMedium else type.displaySmall).copy(shadow = shadow),
                color = colors.onSurface, fontWeight = FontWeight.Light, maxLines = 1,
            )
        }
        Column(Modifier.weight(1f, fill = false)) {
            Text(
                stringResource(
                    when {
                        current != null -> condition(current.code, current.daytime)
                        weather == Weather.QuotaExceeded -> R.string.weather_quota
                        weather == Weather.PermissionRequired -> R.string.enable_weather
                        weather == Weather.LocationUnavailable -> R.string.location_unavailable
                        weather == Weather.Unavailable -> R.string.weather_unavailable
                        else -> R.string.weather_loading
                    },
                ),
                style = (if (compact) type.titleMedium else type.titleLarge).copy(shadow = shadow),
                color = colors.onSurface, maxLines = if (setup) 2 else 1, overflow = TextOverflow.Ellipsis,
            )
            if (!setup) {
                Row(horizontalArrangement = Arrangement.spacedBy(Dimens.small), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        city?.name ?: current?.locationName ?: stringResource(R.string.current_location),
                        modifier = Modifier.weight(1f, fill = false),
                        style = (if (compact) type.bodyMedium else type.bodyLarge).copy(shadow = shadow),
                        color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (current != null) RefreshLabel(current.refresh, shadow)
                }
            }
        }
    }
}

@Composable
private fun RefreshLabel(refresh: Weather.Refresh, shadow: Shadow? = null) {
    val label = when (refresh) {
        Weather.Refresh.Idle -> return
        Weather.Refresh.Updating -> R.string.weather_refreshing
        Weather.Refresh.Stale -> R.string.weather_stale
    }
    Text(
        stringResource(label), style = MaterialTheme.typography.labelSmall.copy(shadow = shadow),
        color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1,
    )
}

@Composable
private fun temperature(celsius: Double, fahrenheit: Boolean) = stringResource(
    if (fahrenheit) R.string.temp_fahrenheit else R.string.temp_celsius,
    celsius.degrees(fahrenheit),
)

@Composable
fun ForecastDialog(
    settings: BoardSettings,
    weather: Weather,
    load: suspend (Coordinates, ForecastPeriod) -> List<ForecastEntry>,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            val local = (weather as? Weather.Current)?.takeIf { it.city == null }?.locationName
            Text(settings.city?.label ?: local ?: stringResource(R.string.current_location))
        },
        text = { ForecastContent(settings, weather, load) },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done)) } },
    )
}

private data class ForecastSnapshot(val window: LocalDateTime, val entries: List<ForecastEntry>)

@Composable
internal fun ForecastContent(
    settings: BoardSettings,
    weather: Weather,
    load: suspend (Coordinates, ForecastPeriod) -> List<ForecastEntry>,
) {
    val current = (weather as? Weather.Current)?.takeIf { it.city == settings.city }
    val (period, selectPeriod) = rememberSaveable { mutableStateOf(ForecastPeriod.Hourly) }
    if (current == null) {
        val message = when (weather) {
            Weather.Loading -> R.string.weather_loading
            Weather.QuotaExceeded -> R.string.weather_quota
            else -> R.string.weather_unavailable
        }
        Text(stringResource(message), style = MaterialTheme.typography.detailBody)
        return
    }
    val window by remember(current.zone) { forecastWindows(current.zone) }.collectAsStateWithLifecycle(null)
    val forecasts = remember(current.coordinates) { mutableStateMapOf<ForecastPeriod, ForecastSnapshot>() }
    val snapshot = forecasts[period]
    var failed by remember(current.coordinates, window, period) { mutableStateOf(false) }
    LaunchedEffect(current.coordinates, window, period, failed) {
        val start = window ?: return@LaunchedEffect
        if (failed || snapshot?.window == start) return@LaunchedEffect
        try {
            forecasts[period] = ForecastSnapshot(start, load(current.coordinates, period))
        } catch (_: IOException) {
            failed = true
        }
    }
    ForecastPanel(
        current, settings, period, snapshot?.entries, failed,
        refreshing = !failed && snapshot != null && snapshot.window != window,
        today = window?.toLocalDate()?.takeIf { current.zone != null },
        onSelect = selectPeriod, onRetry = { failed = false },
    )
}

@Composable
private fun ForecastPanel(
    current: Weather.Current,
    settings: BoardSettings,
    period: ForecastPeriod,
    entries: List<ForecastEntry>?,
    failed: Boolean,
    today: LocalDate?,
    onSelect: (ForecastPeriod) -> Unit,
    onRetry: () -> Unit,
    refreshing: Boolean = false,
) = ProvideTextStyle(MaterialTheme.typography.detailBody) {
    val labelStyle = MaterialTheme.typography.detailBody.copy(fontWeight = FontWeight.Medium)
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        CurrentConditions(current, settings.fahrenheit)
        PrimaryTabRow(selectedTabIndex = period.ordinal, containerColor = Color.Transparent) {
            ForecastPeriod.entries.forEach { option ->
                val label = when (option) {
                    ForecastPeriod.Daily -> R.string.daily
                    ForecastPeriod.Hourly -> R.string.hourly
                }
                Tab(
                    selected = option == period, onClick = { onSelect(option) },
                    selectedContentColor = MaterialTheme.colorScheme.primary,
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    text = { Text(stringResource(label), style = labelStyle) },
                )
            }
        }
        RefreshLabel(if (refreshing) Weather.Refresh.Updating else current.refresh)
        if (failed && entries != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.forecast_update_failed), style = MaterialTheme.typography.bodySmall)
                TextButton(onRetry) { Text(stringResource(R.string.retry)) }
            }
        }
        Box(Modifier.fillMaxWidth().height(Dimens.forecastHeight)) {
            when {
                entries != null -> key(period) { ForecastRows(entries, settings, today) }
                failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.forecast_unavailable))
                    TextButton(onRetry) { Text(stringResource(R.string.retry)) }
                }
                else -> LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        }
    }
}

@Composable
private fun CurrentConditions(current: Weather.Current, fahrenheit: Boolean) {
    val type = MaterialTheme.typography
    val accent = MaterialTheme.colorScheme.primary
    Row(
        horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(
            painterResource(weatherIcon(current.code, current.daytime)), contentDescription = null,
            modifier = Modifier.size(Dimens.brand), tint = accent,
        )
        Text(temperature(current.celsius, fahrenheit), style = type.headlineLarge, color = accent)
        Text(stringResource(condition(current.code, current.daytime)), fontWeight = FontWeight.Medium)
    }
    val details = current.details
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.tiny)) {
        details.feelsLike?.let { Text(stringResource(R.string.feels_like, temperature(it, fahrenheit))) }
        details.humidity?.let { Text(stringResource(R.string.humidity, it)) }
        details.windKph?.let {
            val wind = if (fahrenheit) stringResource(R.string.wind_mph, (it / 1.609344).roundToInt())
            else stringResource(R.string.wind_kph, it.roundToInt())
            Text(wind)
        }
    }
}

@Composable
private fun forecastCondition(entry: ForecastEntry): String {
    val daytime = entry !is ForecastHour || entry.daytime
    val description = condition(entry.code, daytime)
    val chance = entry.precipitationProbability ?: return stringResource(description)
    // Open-Meteo supplies one probability. Estimate the type only for codes without one.
    val type = when (description) {
        R.string.rain, R.string.showers, R.string.snow, R.string.drizzle,
        R.string.freezing_rain, R.string.freezing_drizzle -> description
        else -> {
            val temperature = when (entry) {
                is ForecastHour -> entry.celsius
                is ForecastDay -> (entry.low + entry.high) / 2
            }
            if (temperature <= 0) R.string.snow else R.string.rain
        }
    }
    val name = stringResource(type).lowercase(LocalConfiguration.current.locales[0])
    val probability = stringResource(R.string.forecast_chance, chance, name)
    // A wet weather code describes the precipitation instead of the sky.
    val sky = if (type != description) description else when (entry.cloudCover) {
        null -> return probability
        in 0..10 -> condition(0, daytime)
        in 11..50 -> R.string.mostly_clear
        in 51..80 -> R.string.partly_cloudy
        else -> R.string.overcast
    }
    return stringResource(R.string.forecast_condition_chance, stringResource(sky), probability)
}

@Composable
private fun ForecastRows(entries: List<ForecastEntry>, settings: BoardSettings, today: LocalDate?) {
    val locale = LocalConfiguration.current.locales[0]
    val system24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        entries.forEach { entry ->
            val label = when (entry) {
                is ForecastDay -> {
                    if (entry.date == today) stringResource(R.string.today)
                    else entry.date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                }
                is ForecastHour -> {
                    val clock = entry.time.toLocalTime().clockText(settings.clockMode, system24Hour, locale)
                    listOfNotNull(clock.digits, clock.period).joinToString(" ")
                }
            }
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.tiny),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(weatherIcon(entry.code, entry !is ForecastHour || entry.daytime)),
                    contentDescription = null, modifier = Modifier.size(Dimens.icon), tint = colors.primary,
                )
                Text(label, Modifier.weight(1.2f))
                Text(forecastCondition(entry), Modifier.weight(3f), color = colors.onSurfaceVariant)
                FlowRow(
                    Modifier.weight(if (entry is ForecastDay) 1.5f else 1f),
                    horizontalArrangement = Arrangement.spacedBy(Dimens.small, Alignment.End),
                ) {
                    when (entry) {
                        is ForecastDay -> {
                            Text(temperature(entry.high, settings.fahrenheit), fontWeight = FontWeight.Medium)
                            Text(temperature(entry.low, settings.fahrenheit), color = colors.onSurfaceVariant)
                        }
                        is ForecastHour -> Text(temperature(entry.celsius, settings.fahrenheit), fontWeight = FontWeight.Medium)
                    }
                }
            }
        }
    }
}

@Preview(name = "Daily", widthDp = 360)
@Composable
fun DailyForecastPreview() = ForecastPreview(ForecastPeriod.Daily)

@Preview(name = "Hourly", widthDp = 360)
@Composable
fun HourlyForecastPreview() = ForecastPreview(ForecastPeriod.Hourly)

@Composable
private fun ForecastPreview(period: ForecastPeriod) {
    val date = LocalDate.of(2026, 12, 31)
    val clear = 0
    val cloudy = 3
    val current = Weather.Current(
        null, Coordinates(48.85, 2.35), 7.0, clear, false, WeatherDetails(5.0, 78, 12.0),
    )
    val entries = when (period) {
        ForecastPeriod.Daily -> List(7) {
            ForecastDay(date.plusDays(it.toLong()), if (it in 2..4) cloudy else clear, 2.0 + it, 8.0 + it, it * 10)
        }
        ForecastPeriod.Hourly -> List(24) {
            val time = date.atTime(21, 0).plusHours(it.toLong())
            ForecastHour(time, if (it < 3) clear else cloudy, 7.0 - it.coerceAtMost(4), time.hour in 8..16, it * 3)
        }
    }
    HomePulseTheme {
        Surface {
            Column(Modifier.padding(Dimens.large)) {
                val settings = BoardSettings(clockMode = ClockMode.Twelve, fahrenheit = false)
                ForecastPanel(current, settings, period, entries, false, date, {}, {})
            }
        }
    }
}

@Composable
fun WeatherCredits() {
    Text(
        buildAnnotatedString {
            withLink(LinkAnnotation.Url(ProviderUrl)) { append(stringResource(R.string.weather_provider)) }
            append(" · ")
            withLink(LinkAnnotation.Url("https://www.geonames.org/")) { append(stringResource(R.string.city_provider)) }
            append(" · ")
            withLink(LinkAnnotation.Url("https://creativecommons.org/licenses/by/4.0/")) {
                append(stringResource(R.string.weather_license))
            }
        },
        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
fun LocationDialog(denied: Boolean, onConfirm: () -> Unit, onChooseCity: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (denied) R.string.location_denied else R.string.local_weather)) },
        text = { Text(stringResource(if (denied) R.string.location_help else R.string.location_reason)) },
        confirmButton = {
            Button(onConfirm) {
                Text(stringResource(if (denied) R.string.app_settings else R.string.use_current_location))
            }
        },
        dismissButton = {
            TextButton(onDismiss) { Text(stringResource(R.string.not_now)) }
            TextButton(onChooseCity) { Text(stringResource(R.string.choose_city)) }
        },
    )
}

@Composable
fun CityDialog(search: suspend (String) -> List<City>, onSelect: (City) -> Unit, onDismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    var pending by rememberSaveable { mutableStateOf<String?>(null) }
    var matches by remember(query) { mutableStateOf<List<City>?>(null) }
    var failed by remember(query) { mutableStateOf(false) }
    val canSearch = query.trim().length >= 2 && pending == null
    fun submit() {
        if (canSearch) {
            failed = false
            matches = null
            pending = query.trim()
        }
    }
    LaunchedEffect(pending) {
        val term = pending ?: return@LaunchedEffect
        try {
            matches = search(term)
        } catch (error: IOException) {
            failed = true
        }
        pending = null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.weather_city)) },
        text = {
            val focus = LocalFocusManager.current
            LaunchedEffect(pending) {
                if (pending != null) focus.clearFocus()
            }
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.small),
            ) {
                OutlinedTextField(
                    query,
                    onValueChange = {
                        query = it
                        pending = null
                    },
                    modifier = Modifier.fillMaxWidth(), singleLine = true,
                    label = { Text(stringResource(R.string.city_hint)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { submit() }),
                )
                when {
                    pending != null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                    failed -> Text(stringResource(R.string.city_failure), color = MaterialTheme.colorScheme.error)
                    matches?.isEmpty() == true -> Text(stringResource(R.string.city_empty))
                }
                matches?.forEach { city ->
                    Row(
                        Modifier.fillMaxWidth().clickable(role = Role.Button) { onSelect(city) }
                            .heightIn(min = Dimens.touch),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(city.label, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(stringResource(R.string.weather_privacy), style = MaterialTheme.typography.bodySmall)
                WeatherCredits()
            }
        },
        confirmButton = {
            Button(onClick = ::submit, enabled = canSearch) { Text(stringResource(R.string.search)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
