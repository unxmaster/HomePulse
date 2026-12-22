package com.unxmaster.homepulse

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.net.toUri
import androidx.datastore.core.DataMigration
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import java.time.LocalTime
import java.time.format.DateTimeParseException

val Context.boardStore by preferencesDataStore("board", produceMigrations = { listOf(RemoveWeatherCredential) })

internal object RemoveWeatherCredential : DataMigration<Preferences> {
    private val credential = stringPreferencesKey("google_weather_credential")

    override suspend fun shouldMigrate(currentData: Preferences) = credential in currentData

    override suspend fun migrate(currentData: Preferences): Preferences =
        currentData.toMutablePreferences().apply { remove(credential) }

    override suspend fun cleanUp() {
        // The encrypted preference is gone. A keystore failure must not block the board.
        try {
            KeyStore.getInstance("AndroidKeyStore").apply {
                load(null)
                deleteEntry("homepulse.google.weather")
            }
        } catch (error: GeneralSecurityException) {
            Log.w("HomePulse", "Could not remove obsolete weather key", error)
        } catch (error: SecurityException) {
            Log.w("HomePulse", "Weather keystore access denied", error)
        } catch (error: ProviderException) {
            Log.w("HomePulse", "Weather keystore unavailable", error)
        } catch (error: IOException) {
            Log.w("HomePulse", "Could not load weather keystore", error)
        }
    }
}

interface PhotoAccess {
    fun retain(photo: String)
    fun release(photo: String)
}

internal class PhotoLimitExceeded : IllegalArgumentException("At most $MaxPhotos photos can be selected")

class PickerAccess(private val resolver: ContentResolver) : PhotoAccess {
    override fun retain(photo: String) {
        resolver.takePersistableUriPermission(photo.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    override fun release(photo: String) {
        try {
            resolver.releasePersistableUriPermission(photo.toUri(), Intent.FLAG_GRANT_READ_URI_PERMISSION)
        } catch (error: SecurityException) {
            Log.w("HomePulse", "Photo access was already revoked", error)
        }
    }
}

class BoardRepository(
    private val store: DataStore<Preferences>,
    private val access: PhotoAccess,
) {
    private val photoLock = Mutex()
    private val palette = stringPreferencesKey("palette")
    private val position = stringPreferencesKey("position")
    private val clockMode = stringPreferencesKey("clock_mode")
    private val showDate = booleanPreferencesKey("show_date")
    private val showMemo = booleanPreferencesKey("show_memo")
    private val showMusic = booleanPreferencesKey("show_music")
    private val memo = stringPreferencesKey("memo")
    private val interval = stringPreferencesKey("interval")
    private val slideOrder = stringPreferencesKey("slide_order")
    private val photos = stringPreferencesKey("photos")
    private val city = stringPreferencesKey("city")
    private val latitude = doublePreferencesKey("latitude")
    private val longitude = doublePreferencesKey("longitude")
    private val fahrenheit = booleanPreferencesKey("fahrenheit")
    private val showWeather = booleanPreferencesKey("show_weather")
    private val locationExplained = booleanPreferencesKey("location_explained")
    private val showCalendar = booleanPreferencesKey("show_calendar")
    private val showScreenSaverCalendar = booleanPreferencesKey("show_screen_saver_calendar")
    private val calendarRequested = booleanPreferencesKey("calendar_requested")
    private val calendarIds = stringSetPreferencesKey("calendar_ids")
    private val screenOnMode = stringPreferencesKey("screen_on_mode")
    private val brightnessMode = stringPreferencesKey("brightness_mode")
    private val minBrightness = intPreferencesKey("min_brightness")
    private val maxBrightness = intPreferencesKey("max_brightness")
    private val sleepEnabled = booleanPreferencesKey("sleep_enabled")
    private val sleepAction = stringPreferencesKey("sleep_action")
    private val sleepStart = stringPreferencesKey("sleep_start")
    private val sleepEnd = stringPreferencesKey("sleep_end")

    private fun Preferences.time(key: Preferences.Key<String>, default: LocalTime): LocalTime = try {
        this[key]?.let(LocalTime::parse) ?: default
    } catch (error: DateTimeParseException) {
        throw IOException("Invalid ${key.name}", error)
    }

    private fun Preferences.read(): BoardSettings {
        val defaults = BoardSettings()
        val minimum = this[minBrightness] ?: defaults.minBrightness
        val maximum = this[maxBrightness] ?: defaults.maxBrightness
        if (minimum !in 1..100 || maximum !in minimum..100) throw IOException("Invalid brightness range")
        return BoardSettings(
            palette = this[palette]?.let(Palette::valueOf) ?: defaults.palette,
            position = this[position]?.let(Position::valueOf) ?: defaults.position,
            clockMode = this[clockMode]?.let(ClockMode::valueOf) ?: defaults.clockMode,
            showDate = this[showDate] ?: defaults.showDate,
            showMemo = this[showMemo] ?: defaults.showMemo,
            showMusic = this[showMusic] ?: defaults.showMusic,
            memo = this[memo].orEmpty(),
            interval = this[interval]?.let(Interval::valueOf) ?: defaults.interval,
            slideOrder = this[slideOrder]?.let(SlideOrder::valueOf) ?: defaults.slideOrder,
            photos = this[photos].orEmpty().lines().filter(String::isNotEmpty),
            city = this[city]?.let { label ->
                City(
                    label,
                    this[latitude] ?: throw IOException("Missing city latitude"),
                    this[longitude] ?: throw IOException("Missing city longitude"),
                )
            },
            fahrenheit = this[fahrenheit] ?: defaults.fahrenheit,
            showWeather = this[showWeather] ?: defaults.showWeather,
            locationExplained = this[locationExplained] ?: defaults.locationExplained,
            showCalendar = this[showCalendar] ?: defaults.showCalendar,
            showScreenSaverCalendar = this[showScreenSaverCalendar] ?: defaults.showScreenSaverCalendar,
            calendarRequested = this[calendarRequested] ?: defaults.calendarRequested,
            calendarIds = this[calendarIds],
            screenOnMode = when (val mode = this[screenOnMode]) {
                null, "Always" -> defaults.screenOnMode
                else -> ScreenOnMode.valueOf(mode)
            },
            brightnessMode = this[brightnessMode]?.let(BrightnessMode::valueOf) ?: defaults.brightnessMode,
            minBrightness = minimum,
            maxBrightness = maximum,
            sleepEnabled = this[sleepEnabled] ?: defaults.sleepEnabled,
            sleepAction = this[sleepAction]?.let(SleepAction::valueOf) ?: defaults.sleepAction,
            sleepStart = time(sleepStart, defaults.sleepStart),
            sleepEnd = time(sleepEnd, defaults.sleepEnd),
        )
    }

    val settings = store.data.map { it.read() }.distinctUntilChanged()

    suspend fun update(change: (BoardSettings) -> BoardSettings) {
        store.edit { prefs ->
            val next = change(prefs.read())
            prefs[palette] = next.palette.name
            prefs[position] = next.position.name
            prefs[clockMode] = next.clockMode.name
            prefs[showDate] = next.showDate
            prefs[showMemo] = next.showMemo
            prefs[showMusic] = next.showMusic
            prefs[memo] = next.memo
            prefs[interval] = next.interval.name
            prefs[slideOrder] = next.slideOrder.name
            prefs[fahrenheit] = next.fahrenheit
            prefs[showWeather] = next.showWeather
            prefs[locationExplained] = next.locationExplained
            prefs[showCalendar] = next.showCalendar
            prefs[showScreenSaverCalendar] = next.showScreenSaverCalendar
            prefs[calendarRequested] = next.calendarRequested
            prefs[screenOnMode] = next.screenOnMode.name
            prefs[brightnessMode] = next.brightnessMode.name
            prefs[minBrightness] = next.minBrightness
            prefs[maxBrightness] = next.maxBrightness
            prefs[sleepEnabled] = next.sleepEnabled
            prefs[sleepAction] = next.sleepAction.name
            prefs[sleepStart] = next.sleepStart.toString()
            prefs[sleepEnd] = next.sleepEnd.toString()
            if (next.calendarIds == null) prefs.remove(calendarIds) else prefs[calendarIds] = next.calendarIds
            if (next.city == null) {
                prefs.remove(city)
                prefs.remove(latitude)
                prefs.remove(longitude)
            } else {
                prefs[city] = next.city.label
                prefs[latitude] = next.city.latitude
                prefs[longitude] = next.city.longitude
            }
        }
    }

    suspend fun addPhotos(selection: List<String>) = updatePhotos { it + selection }

    suspend fun removePhoto(photo: String) = updatePhotos { it - photo }

    suspend fun clearPhotos() = updatePhotos { emptyList() }

    private suspend fun updatePhotos(change: (List<String>) -> List<String>) = withContext(Dispatchers.IO) {
        photoLock.withLock {
            var removed = emptyList<String>()
            val acquired = mutableListOf<String>()
            var saved = false
            try {
                store.edit { prefs ->
                    val old = prefs.read().photos
                    val next = change(old).distinct()
                    // The system document picker fallback cannot enforce the remaining limit.
                    if (next.size > MaxPhotos) throw PhotoLimitExceeded()
                    removed = old - next.toSet()
                    for (photo in next - old.toSet()) {
                        access.retain(photo)
                        acquired.add(photo)
                    }
                    prefs[photos] = next.joinToString("\n")
                }
                saved = true
            } finally {
                // Keep the previous slideshow usable if any grant or the disk write failed.
                (if (saved) removed else acquired).forEach(access::release)
            }
        }
    }
}
