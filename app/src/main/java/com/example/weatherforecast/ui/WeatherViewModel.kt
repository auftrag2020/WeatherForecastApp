package com.example.weatherforecast.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.weatherforecast.data.BrightSkyClient
import com.example.weatherforecast.data.CurrentWeather
import com.example.weatherforecast.data.DailyForecast
import com.example.weatherforecast.data.LocationProvider
import com.example.weatherforecast.data.Place
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WeatherUiState(
    val place: Place? = null,
    val days: List<DailyForecast> = emptyList(),
    /** Current observed weather; null if not loaded or unavailable. */
    val current: CurrentWeather? = null,
    val stationName: String? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val needsPlaceChoice: Boolean = false,
    /** Day whose hour-by-hour forecast is open, or null for the 5-day list. */
    val selectedDate: java.time.LocalDate? = null,
) {
    val selectedDay: DailyForecast? get() = days.firstOrNull { it.date == selectedDate }
}

class WeatherViewModel(app: Application) : AndroidViewModel(app) {

    private val client = BrightSkyClient()
    private val locationProvider = LocationProvider(app)
    private val _state = MutableStateFlow(WeatherUiState())
    val state: StateFlow<WeatherUiState> = _state.asStateFlow()
    private var job: Job? = null

    /** Called once the location permission request has been answered. */
    fun onPermissionResult(granted: Boolean) {
        if (granted) loadForCurrentLocation()
        else if (_state.value.place == null) _state.update { it.copy(needsPlaceChoice = true) }
    }

    fun loadForCurrentLocation() {
        job?.cancel()
        job = viewModelScope.launch {
            _state.update { it.copy(loading = true, error = null, needsPlaceChoice = false) }
            val location = runCatching { locationProvider.currentLocation() }.getOrNull()
            if (location == null) {
                _state.update {
                    it.copy(
                        loading = false,
                        needsPlaceChoice = true,
                        error = "Couldn't get your location. Turn on location or pick a city.",
                    )
                }
                return@launch
            }
            val name = locationProvider.placeName(location)
            fetch(Place(name, location.latitude, location.longitude))
        }
    }

    fun choosePlace(place: Place) {
        job?.cancel()
        job = viewModelScope.launch { fetch(place) }
    }

    fun refresh() {
        val place = _state.value.place
        if (place == null) loadForCurrentLocation() else choosePlace(place)
    }

    fun showPlaceChoice(show: Boolean) = _state.update { it.copy(needsPlaceChoice = show, selectedDate = null) }

    fun openDay(date: java.time.LocalDate?) = _state.update { it.copy(selectedDate = date) }

    private suspend fun fetch(place: Place) {
        _state.update { it.copy(place = place, loading = true, error = null, needsPlaceChoice = false) }
        // Current conditions are a bonus: if they fail, the forecast still shows.
        val (forecast, current) = coroutineScope {
            val f = async { runCatching { client.fetchForecast(place.latitude, place.longitude) } }
            val c = async { runCatching { client.fetchCurrent(place.latitude, place.longitude) }.getOrNull() }
            f.await() to c.await()
        }
        forecast
            .onSuccess { result ->
                _state.update {
                    it.copy(
                        days = result.days,
                        current = current,
                        stationName = result.stationName,
                        loading = false,
                        error = if (result.days.isEmpty()) "No forecast available for this place." else null,
                    )
                }
            }
            .onFailure { e ->
                _state.update {
                    it.copy(loading = false, error = "Couldn't load the forecast: ${e.message ?: e.javaClass.simpleName}")
                }
            }
    }

    companion object {
        /** A few German cities, for when location is off or not allowed. */
        val CITIES = listOf(
            Place("Berlin", 52.5200, 13.4050),
            Place("Hamburg", 53.5511, 9.9937),
            Place("München", 48.1374, 11.5755),
            Place("Köln", 50.9375, 6.9603),
            Place("Frankfurt am Main", 50.1109, 8.6821),
            Place("Stuttgart", 48.7758, 9.1829),
            Place("Düsseldorf", 51.2277, 6.7735),
            Place("Leipzig", 51.3397, 12.3731),
            Place("Dresden", 51.0504, 13.7373),
            Place("Hannover", 52.3759, 9.7320),
            Place("Nürnberg", 49.4521, 11.0767),
            Place("Bremen", 53.0793, 8.8017),
        )
    }
}
