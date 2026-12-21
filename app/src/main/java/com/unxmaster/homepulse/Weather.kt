package com.unxmaster.homepulse

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import java.io.IOException
import com.unxmaster.homepulse.BoardSize as Dimens

private const val ProviderUrl = "https://open-meteo.com/"

private fun Weather.Current.condition() = when (code) {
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

private fun Weather.Current.icon() = when (code) {
    0, 1 -> if (daytime) R.drawable.ic_sun else R.drawable.ic_moon
    2 -> if (daytime) R.drawable.ic_weather else R.drawable.ic_cloud
    3, 45, 48 -> R.drawable.ic_cloud
    71, 73, 75, 77, 85, 86 -> R.drawable.ic_snow
    95, 96, 99 -> R.drawable.ic_storm
    in 51..82 -> R.drawable.ic_rain
    else -> R.drawable.ic_weather
}

@Composable
fun WeatherReadout(city: City?, fahrenheit: Boolean, weather: Weather, interactive: Boolean, compact: Boolean) {
    val current = (weather as? Weather.Current)?.takeIf { it.city == city }
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val source = stringResource(if (interactive) R.string.weather_provider else R.string.weather_domain)
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surface.copy(alpha = 0.68f),
        border = BorderStroke(Dimens.hairline, colors.outline),
    ) {
        Row(
            Modifier.padding(
                horizontal = if (compact) Dimens.regular else Dimens.large,
                vertical = if (compact) Dimens.small else Dimens.gap,
            ),
            horizontalArrangement = Arrangement.spacedBy(if (compact) Dimens.small else Dimens.regular),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(
                painterResource(current?.icon() ?: R.drawable.ic_weather), contentDescription = null,
                modifier = Modifier.size(if (compact) Dimens.large else Dimens.brand), tint = colors.primary,
            )
            if (current != null) {
                Text(
                    stringResource(
                        if (fahrenheit) R.string.temp_fahrenheit else R.string.temp_celsius,
                        current.degrees(fahrenheit),
                    ),
                    style = if (compact) type.headlineMedium else type.displaySmall,
                    color = colors.primary, maxLines = 1,
                )
            }
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    when {
                        current != null -> stringResource(current.condition())
                        weather == Weather.Unavailable -> stringResource(R.string.weather_unavailable)
                        else -> stringResource(R.string.weather_loading)
                    },
                    style = if (compact) type.titleMedium else type.titleLarge,
                    fontWeight = FontWeight.Medium, color = colors.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val caption = if (compact) type.bodySmall else type.bodyMedium
                Row {
                    Text(
                        city?.name ?: stringResource(R.string.nearby), modifier = Modifier.weight(1f, fill = false),
                        style = caption, color = colors.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                    if (current != null) {
                        Text(
                            buildAnnotatedString {
                                append(" · ")
                                if (interactive) withLink(LinkAnnotation.Url(ProviderUrl)) { append(source) }
                                else append(source)
                            },
                            style = caption, color = colors.onSurfaceVariant, maxLines = 1,
                        )
                    }
                }
            }
        }
    }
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
        },
        confirmButton = {
            Button(onClick = ::submit, enabled = canSearch) { Text(stringResource(R.string.search)) }
        },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
