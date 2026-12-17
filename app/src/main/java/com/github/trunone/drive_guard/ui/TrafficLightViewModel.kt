package com.github.trunone.drive_guard.ui

import android.location.Location
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.github.trunone.drive_guard.data.TrafficLightRepository
import com.github.trunone.drive_guard.service.LocationTrackingService
import com.github.trunone.drive_guard.vision.TrafficLightVisionResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Jetpack Compose ViewModel monitoring live GPS updates, Room queries, and Vision analysis
 * SharedFlow for traffic signals.
 */
class TrafficLightViewModel(
    private val repository: TrafficLightRepository,
    private val locationFlow: StateFlow<Location?> = LocationTrackingService.locationFlow,
    private val visionFlow: SharedFlow<TrafficLightVisionResult>? = null
) : ViewModel() {

    private val _uiState = MutableStateFlow(TrafficLightUiState())
    val uiState: StateFlow<TrafficLightUiState> = _uiState.asStateFlow()

    init {
        observeLocationAndSignals()
        observeVisionFlow()
    }

    private fun observeVisionFlow() {
        visionFlow?.let { flow ->
            viewModelScope.launch {
                flow.collect { visionResult ->
                    _uiState.update { currentState ->
                        currentState.copy(visionResult = visionResult)
                    }
                }
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeLocationAndSignals() {
        viewModelScope.launch {
            locationFlow
                .filterNotNull()
                // GPS updates arrive at ~1 Hz: only re-run the nearest-intersection query when the
                // user actually moved (or on the first fix), instead of on every tick.
                .distinctUntilChanged { old, new -> old.distanceTo(new) < NEAREST_RECOMPUTE_DISTANCE_M }
                .flatMapLatest { location ->
                    flow {
                        val nearest = repository.getNearestIntersectionSync(
                            userLat = location.latitude,
                            userLng = location.longitude,
                            maxDistanceMeters = 200.0
                        )

                        if (nearest != null) {
                            val distance = calculateDistanceMeters(
                                location.latitude, location.longitude,
                                nearest.latitude, nearest.longitude
                            )
                            emitAll(
                                repository.getStatesForIntersectionFlow(nearest.id)
                                    .map { states ->
                                        val primaryState = states.firstOrNull { it.emergencyOverrideActive }
                                            ?: states.firstOrNull()

                                        _uiState.value.copy(
                                            userLatitude = location.latitude,
                                            userLongitude = location.longitude,
                                            nearestIntersection = nearest,
                                            activeState = primaryState,
                                            distanceMeters = distance,
                                            isSearchingSignal = false
                                        )
                                    }
                            )
                        } else {
                            emit(
                                _uiState.value.copy(
                                    userLatitude = location.latitude,
                                    userLongitude = location.longitude,
                                    nearestIntersection = null,
                                    activeState = null,
                                    distanceMeters = null,
                                    isSearchingSignal = true
                                )
                            )
                        }
                    }
                }
                .collect { newState ->
                    // Do not clobber a vision result that arrived while the location/DB query ran.
                    _uiState.update { current ->
                        newState.copy(visionResult = current.visionResult ?: newState.visionResult)
                    }
                }
        }
    }

    private fun calculateDistanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Float {
        val results = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, results)
        return results[0]
    }

    companion object {
        const val NEAREST_RECOMPUTE_DISTANCE_M = 25f
    }
}
