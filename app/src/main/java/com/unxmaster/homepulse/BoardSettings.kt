package com.unxmaster.homepulse

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import java.io.Serializable
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.random.Random

const val MaxPhotos = 30
const val MaxMemoLength = 160

enum class Palette { Twilight, Lagoon, Ember }
enum class Position { Left, Center, Right }
enum class ClockMode {
    System, Twelve, TwentyFour;

    fun uses24Hour(system24Hour: Boolean) = this == TwentyFour || (this == System && system24Hour)
}
enum class Interval(val seconds: Int) { TenSeconds(10), ThirtySeconds(30), Minute(60), FiveMinutes(300) }
enum class SlideOrder { Ordered, Random }
enum class ScreenOnMode { Charging, System }
enum class BrightnessMode { System, Adaptive }
enum class SleepAction { Timeout, DimOnly }

data class BoardSettings(
    val palette: Palette = Palette.Twilight,
    val position: Position = Position.Left,
    val clockMode: ClockMode = ClockMode.System,
    val showDate: Boolean = true,
    val showMemo: Boolean = true,
    val showMusic: Boolean = false,
    val memo: String = "",
    val interval: Interval = Interval.ThirtySeconds,
    val slideOrder: SlideOrder = SlideOrder.Ordered,
    val photos: List<String> = emptyList(),
    val city: City? = null,
    val fahrenheit: Boolean = Locale.getDefault().country == "US",
    val showWeather: Boolean = true,
    val locationExplained: Boolean = false,
    val showCalendar: Boolean = true,
    val showScreenSaverCalendar: Boolean = false,
    val calendarRequested: Boolean = false,
    // Null follows all visible calendars, while an empty set explicitly selects none.
    val calendarIds: Set<String>? = null,
    val screenOnMode: ScreenOnMode = ScreenOnMode.Charging,
    val brightnessMode: BrightnessMode = BrightnessMode.System,
    val minBrightness: Int = 5,
    val maxBrightness: Int = 40,
    val sleepEnabled: Boolean = true,
    val sleepAction: SleepAction = SleepAction.Timeout,
    val sleepStart: LocalTime = LocalTime.of(23, 0),
    val sleepEnd: LocalTime = LocalTime.of(6, 0),
) {
    fun allowsScreenSaverCalendar(hasPermission: Boolean, deviceLocked: Boolean) =
        showCalendar && showScreenSaverCalendar && hasPermission && !deviceLocked

    val dimDuringSleep get() = brightnessMode == BrightnessMode.Adaptive && sleepAction == SleepAction.DimOnly

    fun inSleepHours(now: LocalTime): Boolean {
        if (!sleepEnabled) return false
        return if (sleepStart < sleepEnd) {
            now >= sleepStart && now < sleepEnd
        } else {
            // Overnight, including all day when both times match.
            now >= sleepStart || now < sleepEnd
        }
    }

    fun allowsAlwaysOn(charging: Boolean, now: LocalTime, screenSaver: Boolean, canDim: Boolean = true) =
        charging && (screenSaver || screenOnMode == ScreenOnMode.Charging) &&
            (!inSleepHours(now) || (canDim && dimDuringSleep))
}

data class ClockText(val digits: String, val period: String?)

fun LocalTime.clockText(mode: ClockMode, system24Hour: Boolean, locale: Locale): ClockText {
    fun pattern(value: String) = format(DateTimeFormatter.ofPattern(value, locale))
    return if (mode.uses24Hour(system24Hour)) ClockText(pattern("HH:mm"), null)
    else ClockText(pattern("h:mm"), pattern("a"))
}

fun minuteTicks(now: () -> LocalDateTime = { LocalDateTime.now() }) = flow {
    while (true) {
        val time = now()
        emit(time)
        delay(60_000L - time.second * 1_000L - time.nano / 1_000_000)
    }
}

fun timerSeconds(hours: Int, minutes: Int, seconds: Int): Int? {
    if (hours !in 0..24 || minutes !in 0..59 || seconds !in 0..59) return null
    // AlarmClock.EXTRA_LENGTH accepts one second through exactly 24 hours.
    return (hours * 3600 + minutes * 60 + seconds).takeIf { it in 1..86_400 }
}

data class BoardTimer(
    val durationSeconds: Int,
    val startedAtMillis: Long,
    val clock: ClockTarget? = null,
    val notificationKey: String? = null,
    val pausedSeconds: Int? = null,
) : Serializable {
    val sentToClock get() = clock != null

    fun remainingSeconds(nowMillis: Long): Int {
        pausedSeconds?.let { return it }
        val elapsed = (nowMillis - startedAtMillis).coerceAtLeast(0) / 1_000
        return (durationSeconds - elapsed).coerceAtLeast(0).toInt()
    }

    fun ticks(now: () -> Long) = flow {
        while (true) {
            val time = now()
            val remaining = remainingSeconds(time)
            emit(remaining)
            if (remaining == 0 || pausedSeconds != null) break
            // Align to the original start, even after a delayed frame or a background pause.
            delay(1_000 - (time - startedAtMillis) % 1_000)
        }
    }
}

fun timerText(seconds: Int, locale: Locale): String {
    val hours = seconds / 3600
    val minutes = seconds / 60 % 60
    val remainder = seconds % 60
    return if (hours > 0) String.format(locale, "%02d:%02d:%02d", hours, minutes, remainder)
    else String.format(locale, "%02d:%02d", minutes, remainder)
}

// Save only the remaining indices and deadline, not a second copy of the photo URIs.
internal data class Slide(val remaining: List<Int>, val changeAtMillis: Long) : Serializable

internal fun BoardSettings.nextSlide(now: Long, previous: Slide? = null, random: Random = Random.Default): Slide {
    val remaining = when {
        previous != null && previous.remaining.size > 1 -> previous.remaining.drop(1)
        slideOrder == SlideOrder.Ordered -> photos.indices.toList()
        else -> photos.indices.toMutableList().apply {
            shuffle(random)
            if (size > 1 && first() == previous?.remaining?.last()) add(removeAt(0))
        }
    }
    return Slide(remaining, now + interval.seconds * 1_000L)
}
