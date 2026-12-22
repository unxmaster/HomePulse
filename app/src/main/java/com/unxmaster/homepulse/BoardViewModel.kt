package com.unxmaster.homepulse

import android.content.ComponentName
import android.media.session.MediaSessionManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterIsInstance
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.IOException

sealed interface BoardState {
    data object Loading : BoardState
    data object ReadError : BoardState
    data class Ready(val settings: BoardSettings) : BoardState
}

enum class SaveError { Storage, PhotoAccess, TooManyPhotos }

class BoardViewModel(
    private val repository: BoardRepository,
    private val deviceLocation: DeviceLocation,
    calendar: DeviceCalendar,
    private val weatherRepository: WeatherRepository,
    val nowPlaying: Flow<NowPlaying?>,
) : ViewModel() {
    private val retry = Channel<Unit>(Channel.CONFLATED)
    val board = repository.settings
        .map<BoardSettings, BoardState> { BoardState.Ready(it) }
        .retryWhen { cause, _ ->
            if (cause !is IOException) return@retryWhen false
            emit(BoardState.ReadError)
            retry.receive()
            true
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), BoardState.Loading)

    enum class LocationAccess { None, Foreground, CacheOnly }

    private val locationAccess = MutableStateFlow(LocationAccess.None)

    fun setLocationAccess(access: LocationAccess) {
        locationAccess.value = access
    }

    val agenda = calendar.agenda(
        board.filterIsInstance<BoardState.Ready>().map { it.settings.calendarIds }.distinctUntilChanged(),
    ).stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), Agenda.Loading)

    @OptIn(ExperimentalCoroutinesApi::class)
    val weather = combine(board, locationAccess) { state, access ->
        val settings = (state as? BoardState.Ready)?.settings ?: return@combine null
        if (!settings.showWeather) return@combine null
        settings.city to if (settings.city == null) access else LocationAccess.None
    }
        .distinctUntilChanged()
        .flatMapLatest { request ->
            if (request == null) return@flatMapLatest flowOf(Weather.Loading)
            val (city, access) = request
            if (access == LocationAccess.None) weatherRepository.current(city)
            else weatherRepository.current(city, placeName = deviceLocation::placeName) {
                deviceLocation.coordinates(cacheOnly = access == LocationAccess.CacheOnly)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), Weather.Loading)

    suspend fun searchCities(query: String) = weatherRepository.searchCities(query)

    suspend fun forecast(coordinates: Coordinates, period: ForecastPeriod) =
        weatherRepository.forecast(coordinates, period)

    private val _saveError = MutableStateFlow<SaveError?>(null)
    val saveError = _saveError.asStateFlow()

    fun retryLoad() {
        retry.trySend(Unit)
    }

    fun dismissError() {
        _saveError.value = null
    }

    fun update(change: (BoardSettings) -> BoardSettings) = launchSave { repository.update(change) }

    suspend fun saveMemo(memo: String) = save { repository.update { it.copy(memo = memo) } }

    fun addPhotos(photos: List<String>) = launchSave { repository.addPhotos(photos) }

    fun removePhoto(photo: String) = launchSave { repository.removePhoto(photo) }

    fun clearPhotos() = launchSave { repository.clearPhotos() }

    private fun launchSave(action: suspend () -> Unit) {
        viewModelScope.launch { save(action) }
    }

    private suspend fun save(action: suspend () -> Unit): Boolean = try {
        action()
        true
    } catch (error: IOException) {
        _saveError.value = SaveError.Storage
        false
    } catch (error: SecurityException) {
        _saveError.value = SaveError.PhotoAccess
        false
    } catch (error: PhotoLimitExceeded) {
        _saveError.value = SaveError.TooManyPhotos
        false
    }

    companion object {
        // The board and dream use the same Open-Meteo quota, even across lifecycle restarts.
        private val sharedWeather = WeatherRepository()
        val Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                BoardViewModel(
                    BoardRepository(app.boardStore, PickerAccess(app.contentResolver)),
                    DeviceLocation(app),
                    DeviceCalendar(app.contentResolver),
                    sharedWeather,
                    observeNowPlaying(
                        app.getSystemService(MediaSessionManager::class.java),
                        ComponentName(app, ClockTimerListener::class.java),
                    ),
                )
            }
        }
    }
}
