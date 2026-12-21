package com.unxmaster.homepulse

import android.text.format.DateFormat
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import java.io.IOException
import java.time.LocalDate
import java.time.format.TextStyle
import kotlin.math.roundToInt
import com.unxmaster.homepulse.BoardSize as Dimens

private val ApiKeyFormat = Regex("[a-zA-Z0-9_-]+")

private fun weatherIcon(type: String, daytime: Boolean = true) = when {
    type == "CLEAR" || type == "MOSTLY_CLEAR" -> if (daytime) R.drawable.ic_sun else R.drawable.ic_moon
    type == "PARTLY_CLOUDY" -> if (daytime) R.drawable.ic_weather else R.drawable.ic_cloud
    "THUNDER" in type -> R.drawable.ic_storm
    "SNOW" in type || "HAIL" in type -> R.drawable.ic_snow
    "RAIN" in type || "SHOWER" in type -> R.drawable.ic_rain
    "CLOUD" in type || "FOG" in type -> R.drawable.ic_cloud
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
    val setup = when (weather) {
        Weather.KeyRequired, Weather.KeyRejected, Weather.QuotaExceeded,
        Weather.PermissionRequired, Weather.LocationUnavailable -> true
        else -> false
    }
    val action = if (onClick == null) Modifier else Modifier.clickable(
        role = Role.Button, onClickLabel = if (setup) null else stringResource(R.string.open_weather), onClick = onClick,
    )
    Column(action, verticalArrangement = Arrangement.spacedBy(Dimens.tiny)) {
        Row(
            Modifier.heightIn(min = Dimens.touch),
            horizontalArrangement = Arrangement.spacedBy(if (compact) Dimens.small else Dimens.regular),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(current?.let { weatherIcon(it.condition.type, it.daytime) } ?: R.drawable.ic_weather),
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
                    current?.condition?.description ?: stringResource(
                        when (weather) {
                            Weather.KeyRequired -> R.string.setup_google_weather
                            Weather.KeyRejected -> R.string.check_weather_key
                            Weather.QuotaExceeded -> R.string.weather_quota
                            Weather.PermissionRequired -> R.string.enable_weather
                            Weather.LocationUnavailable -> R.string.location_unavailable
                            Weather.Unavailable -> R.string.weather_unavailable
                            else -> R.string.weather_loading
                        },
                    ),
                    style = (if (compact) type.titleMedium else type.titleLarge).copy(shadow = shadow),
                    color = colors.onSurface, maxLines = if (setup) 2 else 1, overflow = TextOverflow.Ellipsis,
                )
                if (!setup) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            city?.name ?: stringResource(R.string.nearby),
                            modifier = Modifier.weight(1f, fill = false),
                            style = (if (compact) type.bodyMedium else type.bodyLarge).copy(shadow = shadow),
                            color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                        if (current != null) {
                            Text(
                                stringResource(R.string.google_maps_credit),
                                style = type.bodySmall.copy(shadow = shadow), color = colors.onSurface,
                            )
                        }
                    }
                }
            }
        }
        if (current != null) WeatherCredits(current.timeZone, shadow, showMapsName = false)
    }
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
    val current = (weather as? Weather.Current)?.takeIf { it.city == settings.city }
    val (period, selectPeriod) = rememberSaveable { mutableStateOf(ForecastPeriod.Daily) }
    val forecasts = remember(current?.coordinates) { mutableStateMapOf<ForecastPeriod, List<ForecastEntry>>() }
    var failed by remember(current?.coordinates, period) { mutableStateOf(false) }
    LaunchedEffect(current?.coordinates, period, failed) {
        if (current == null || failed || period in forecasts) return@LaunchedEffect
        try {
            forecasts[period] = load(current.coordinates, period)
        } catch (_: IOException) {
            failed = true
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(settings.city?.label ?: stringResource(R.string.current_location)) },
        text = {
            if (current != null) {
                ForecastPanel(
                    current, settings, period, forecasts[period], failed,
                    onSelect = selectPeriod, onRetry = { failed = false },
                )
            } else {
                Text(stringResource(if (weather == Weather.Loading) R.string.weather_loading else R.string.weather_unavailable))
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun ForecastPanel(
    current: Weather.Current,
    settings: BoardSettings,
    period: ForecastPeriod,
    entries: List<ForecastEntry>?,
    failed: Boolean,
    onSelect: (ForecastPeriod) -> Unit,
    onRetry: () -> Unit,
) {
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
                    text = { Text(stringResource(label)) },
                )
            }
        }
        Text(
            stringResource(if (period == ForecastPeriod.Daily) R.string.daily_forecast else R.string.hourly_forecast),
            style = MaterialTheme.typography.labelLarge,
        )
        Box(Modifier.fillMaxWidth().height(Dimens.forecastHeight)) {
            when {
                failed -> Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.forecast_unavailable))
                    TextButton(onRetry) { Text(stringResource(R.string.retry)) }
                }
                entries == null -> LinearProgressIndicator(Modifier.fillMaxWidth())
                else -> key(period) { ForecastRows(entries, settings) }
            }
        }
        WeatherCredits(current.timeZone)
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
            painterResource(weatherIcon(current.condition.type, current.daytime)), contentDescription = null,
            modifier = Modifier.size(Dimens.brand), tint = accent,
        )
        Text(temperature(current.celsius, fahrenheit), style = type.headlineLarge, color = accent)
        Text(current.condition.description, style = type.titleMedium)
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
private fun ForecastRows(entries: List<ForecastEntry>, settings: BoardSettings) {
    val locale = LocalConfiguration.current.locales[0]
    val system24Hour = DateFormat.is24HourFormat(LocalContext.current)
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(Dimens.gap),
    ) {
        entries.forEachIndexed { index, entry ->
            Row(
                Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.small),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painterResource(weatherIcon(entry.condition.type, entry !is ForecastHour || entry.daytime)),
                    contentDescription = if (entry is ForecastDay) entry.condition.description else null,
                    modifier = Modifier.size(Dimens.icon), tint = colors.primary,
                )
                when (entry) {
                    is ForecastDay -> {
                        Text(
                            if (index == 0) stringResource(R.string.today)
                            else entry.date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale),
                            modifier = Modifier.weight(1f),
                        )
                        Text(temperature(entry.high, settings.fahrenheit), fontWeight = FontWeight.Medium)
                        Text(temperature(entry.low, settings.fahrenheit), color = colors.onSurfaceVariant)
                    }
                    is ForecastHour -> {
                        val clock = entry.time.toLocalTime().clockText(settings.clockMode, system24Hour, locale)
                        val weekday = entry.time.dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
                        Text(listOfNotNull(weekday, clock.digits, clock.period).joinToString(" "), Modifier.weight(1f))
                        Text(
                            entry.condition.description, Modifier.weight(1f),
                            maxLines = 2, overflow = TextOverflow.Ellipsis, color = colors.onSurfaceVariant,
                        )
                        Text(temperature(entry.celsius, settings.fahrenheit), fontWeight = FontWeight.Medium)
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
    val clear = Condition("CLEAR", "Clear")
    val cloudy = Condition("CLOUDY", "Cloudy")
    val current = Weather.Current(
        null, Coordinates(48.85, 2.35), 7.0, clear, false, "Europe/Paris", WeatherDetails(5.0, 78, 12.0),
    )
    val entries = when (period) {
        ForecastPeriod.Daily -> List(7) {
            ForecastDay(date.plusDays(it.toLong()), if (it in 2..4) cloudy else clear, 2.0 + it, 8.0 + it)
        }
        ForecastPeriod.Hourly -> List(24) {
            val time = date.atTime(21, 0).plusHours(it.toLong())
            ForecastHour(time, if (it < 3) clear else cloudy, 7.0 - it.coerceAtMost(4), time.hour in 8..16)
        }
    }
    HomePulseTheme {
        Surface {
            Column(Modifier.padding(Dimens.large)) {
                val settings = BoardSettings(clockMode = ClockMode.Twelve, fahrenheit = false)
                ForecastPanel(current, settings, period, entries, false, {}, {})
            }
        }
    }
}

@Composable
private fun WeatherCredits(timeZone: String, shadow: Shadow? = null, showMapsName: Boolean = true) {
    val style = MaterialTheme.typography.bodySmall.copy(shadow = shadow, color = MaterialTheme.colorScheme.onSurface)
    Text(
        stringResource(R.string.weather_source) + if (showMapsName) stringResource(R.string.google_maps_credit) else "",
        style = style,
    )
    when (timeZone) {
        "Asia/Tokyo" -> Text(buildAnnotatedString {
            withLink(LinkAnnotation.Url("https://jp.weathernews.com/")) { append(stringResource(R.string.weather_japan)) }
        }, style = style)
        "Asia/Seoul" -> Text(buildAnnotatedString {
            withLink(LinkAnnotation.Url("https://kr.weathernews.com/")) { append(stringResource(R.string.weather_korea)) }
        }, style = style)
    }
}

@Composable
fun WeatherKeyDialog(weather: Weather, onSave: (String?) -> Unit, onDismiss: () -> Unit) {
    // Never put the key in saved instance state or read an existing value back into the editor.
    var draft by remember { mutableStateOf("") }
    val valid = ApiKeyFormat.matches(draft)
    AlertDialog(
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.google_weather_key)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.gap),
            ) {
                if (weather == Weather.KeyRejected || weather == Weather.QuotaExceeded) {
                    Text(
                        stringResource(if (weather == Weather.KeyRejected) R.string.weather_key_rejected else R.string.weather_quota),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                Text(stringResource(R.string.weather_key_help))
                Text(buildAnnotatedString {
                    withLink(LinkAnnotation.Url("https://developers.google.com/maps/documentation/weather/get-api-key")) {
                        append(stringResource(R.string.weather_key_instructions))
                    }
                }, color = MaterialTheme.colorScheme.primary)
                OutlinedTextField(
                    draft, onValueChange = { draft = it.trim() }, singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.api_key)) },
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    isError = draft.isNotEmpty() && !valid,
                )
                if (draft.isNotEmpty() && !valid) {
                    Text(stringResource(R.string.weather_key_invalid), color = MaterialTheme.colorScheme.error)
                }
                if (weather != Weather.KeyRequired && weather != Weather.Loading) {
                    TextButton({ onSave(null) }) { Text(stringResource(R.string.remove_weather_key)) }
                }
            }
        },
        confirmButton = {
            Button({ onSave(draft) }, enabled = valid) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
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
            }
        },
        confirmButton = {
            Button(onClick = ::submit, enabled = canSearch) { Text(stringResource(R.string.search)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
