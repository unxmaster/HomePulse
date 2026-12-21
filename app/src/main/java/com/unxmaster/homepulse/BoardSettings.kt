package com.unxmaster.homepulse

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

const val MaxPhotos = 30
const val MaxMemoLength = 160

enum class Palette { Twilight, Lagoon, Ember }
enum class Position { Left, Center, Right }
enum class ClockMode { System, Twelve, TwentyFour }
enum class Interval(val seconds: Int) { TenSeconds(10), ThirtySeconds(30), Minute(60), FiveMinutes(300) }

data class BoardSettings(
    val palette: Palette = Palette.Twilight,
    val position: Position = Position.Left,
    val clockMode: ClockMode = ClockMode.System,
    val showDate: Boolean = true,
    val showMemo: Boolean = true,
    val memo: String = "",
    val interval: Interval = Interval.ThirtySeconds,
    val photos: List<String> = emptyList(),
    val city: City? = null,
    val fahrenheit: Boolean = Locale.getDefault().country == "US",
    val showWeather: Boolean = true,
    val locationExplained: Boolean = false,
)

data class ClockText(val digits: String, val period: String?)

fun LocalTime.clockText(mode: ClockMode, system24Hour: Boolean, locale: Locale): ClockText {
    val use24Hour = mode == ClockMode.TwentyFour || (mode == ClockMode.System && system24Hour)
    fun pattern(value: String) = format(DateTimeFormatter.ofPattern(value, locale))
    return if (use24Hour) ClockText(pattern("HH:mm"), null)
    else ClockText(pattern("h:mm"), pattern("a"))
}

fun minuteTicks(now: () -> LocalDateTime = { LocalDateTime.now() }) = flow {
    while (true) {
        val time = now()
        emit(time)
        delay(60_000L - time.second * 1_000L - time.nano / 1_000_000)
    }
}

fun slideshow(photos: List<String>, interval: Interval) = flow {
    if (photos.size < 2) {
        emit(photos.firstOrNull())
    } else {
        while (true) {
            for (photo in photos) {
                emit(photo)
                delay(interval.seconds * 1_000L)
            }
        }
    }
}
