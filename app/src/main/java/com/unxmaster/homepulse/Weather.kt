package com.unxmaster.homepulse

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import java.io.IOException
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
    56, 57, 66, 67 -> R.string.freezing_rain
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
    Row(verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f, fill = false).then(action).heightIn(min = Dimens.touch),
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
                    Text(
                        city?.name ?: stringResource(R.string.nearby),
                        style = (if (compact) type.bodyMedium else type.bodyLarge).copy(shadow = shadow),
                        color = colors.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        if (current != null && onClick != null) {
            val uriHandler = LocalUriHandler.current
            val context = LocalContext.current
            IconButton(onClick = {
                try {
                    uriHandler.openUri(ProviderUrl)
                } catch (_: IllegalArgumentException) {
                    Toast.makeText(context, R.string.weather_source_no_browser, Toast.LENGTH_LONG).show()
                }
            }) {
                Icon(
                    painterResource(R.drawable.ic_info), stringResource(R.string.weather_source),
                    modifier = Modifier.size(Dimens.regular), tint = colors.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun temperature(celsius: Double, fahrenheit: Boolean) = stringResource(
    if (fahrenheit) R.string.temp_fahrenheit else R.string.temp_celsius,
    celsius.degrees(fahrenheit),
)

@Composable
fun ForecastDialog(settings: BoardSettings, weather: Weather, onDismiss: () -> Unit) {
    val current = (weather as? Weather.Current)?.takeIf { it.city == settings.city }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(settings.city?.label ?: stringResource(R.string.current_location)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(Dimens.gap),
            ) {
                if (current != null) {
                    Forecast(current, settings.fahrenheit)
                    WeatherCredits()
                } else {
                    Text(stringResource(if (weather == Weather.Loading) R.string.weather_loading else R.string.weather_unavailable))
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.done)) } },
    )
}

@Composable
private fun Forecast(current: Weather.Current, fahrenheit: Boolean) {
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
        Text(stringResource(condition(current.code, current.daytime)), style = type.titleMedium)
    }
    val details = current.details
    if (details == null) {
        Text(stringResource(R.string.forecast_unavailable))
        return
    }
    val wind = if (fahrenheit) stringResource(R.string.wind_mph, (details.windKph / 1.609344).roundToInt())
    else stringResource(R.string.wind_kph, details.windKph.roundToInt())
    Column(verticalArrangement = Arrangement.spacedBy(Dimens.tiny)) {
        Text(stringResource(R.string.feels_like, temperature(details.feelsLike, fahrenheit)))
        Text(stringResource(R.string.humidity, details.humidity))
        Text(wind)
    }
    HorizontalDivider()
    val locale = LocalConfiguration.current.locales[0]
    Text(stringResource(R.string.daily_forecast), style = type.titleMedium)
    details.days.forEachIndexed { index, day ->
        Row(
            Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Dimens.gap),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(weatherIcon(day.code)), stringResource(condition(day.code)),
                modifier = Modifier.size(Dimens.icon), tint = accent,
            )
            Text(
                if (index == 0) stringResource(R.string.today) else day.date.dayOfWeek.getDisplayName(TextStyle.SHORT, locale),
                modifier = Modifier.weight(1f),
            )
            Text(temperature(day.high, fahrenheit), fontWeight = FontWeight.Medium)
            Text(temperature(day.low, fahrenheit), color = MaterialTheme.colorScheme.onSurfaceVariant)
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
