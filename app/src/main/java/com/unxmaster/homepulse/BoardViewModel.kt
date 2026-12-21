package com.unxmaster.homepulse

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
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

enum class SaveError { Storage, PhotoAccess, TooManyPhotos, WeatherKey }

class BoardViewModel(
    private val repository: BoardRepository,
    private val deviceLocation: DeviceLocation,
    private val googleWeather: GoogleWeatherClient,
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
            googleWeather.repositories.flatMapLatest { repository ->
                when {
                    repository == null -> flowOf(Weather.KeyRequired)
                    access == LocationAccess.None -> repository.current(city)
                    else -> repository.current(city) { deviceLocation.coordinates(cacheOnly = access == LocationAccess.CacheOnly) }
                }
            }.catch { error ->
                if (error !is IOException) throw error
                emit(Weather.Unavailable)
            }
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), Weather.Loading)

    suspend fun searchCities(query: String) = deviceLocation.searchCities(query)

    suspend fun forecast(coordinates: Coordinates, period: ForecastPeriod) =
        googleWeather.repositories.first()?.forecast(coordinates, period)
            ?: throw IOException("Google Weather is not configured")

    fun saveWeatherKey(key: String?) = save { googleWeather.saveKey(key) }

    private val _saveError = MutableStateFlow<SaveError?>(null)
    val saveError = _saveError.asStateFlow()

    fun retryLoad() {
        retry.trySend(Unit)
    }

    fun dismissError() {
        _saveError.value = null
    }

    fun update(change: (BoardSettings) -> BoardSettings) = save { repository.update(change) }

    fun replacePhotos(photos: List<String>) {
        // The system document picker fallback cannot enforce the Photo Picker limit.
        if (photos.size > MaxPhotos) _saveError.value = SaveError.TooManyPhotos
        else save { repository.replacePhotos(photos) }
    }

    private fun save(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (error: WeatherKeyException) {
                _saveError.value = SaveError.WeatherKey
            } catch (error: IOException) {
                _saveError.value = SaveError.Storage
            } catch (error: SecurityException) {
                _saveError.value = SaveError.PhotoAccess
            }
        }
    }

    companion object {
        val Factory = viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                BoardViewModel(
                    BoardRepository(app.boardStore, PickerAccess(app.contentResolver)),
                    DeviceLocation(app), GoogleWeatherClient(app),
                )
            }
        }
    }
}
