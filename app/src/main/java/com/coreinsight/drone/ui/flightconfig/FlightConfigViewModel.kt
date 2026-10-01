package com.coreinsight.drone.ui.flightconfig

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.domain.model.BladeFace
import com.coreinsight.drone.domain.model.PreferredCamera
import com.coreinsight.drone.domain.model.TurbineModelFlightConfig
import com.coreinsight.drone.domain.repository.WindFarmRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * ViewModel for the flight plan configuration screen (RF-074).
 * Allows the operator to adjust flight parameters before mission execution.
 */
@HiltViewModel
class FlightConfigViewModel @Inject constructor(
    private val windFarmRepository: WindFarmRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(FlightConfigUiState())
    val uiState: StateFlow<FlightConfigUiState> = _uiState.asStateFlow()

    fun loadConfigForModel(modelName: String) {
        viewModelScope.launch {
            val result = windFarmRepository.getFlightConfig(modelName)
            result.fold(
                onSuccess = { config ->
                    _uiState.update {
                        it.copy(
                            config = config,
                            captureDistance = config.captureDistanceM,
                            overlapPercent = config.overlapPercent,
                            flightSpeed = config.flightSpeedMs,
                            preferredCamera = config.preferredCamera,
                            photosPerFace = config.photosPerFace,
                            facesToInspect = BladeFace.inspectionOrder.toMutableList()
                        )
                    }
                },
                onFailure = {
                    // Use defaults
                    _uiState.update {
                        it.copy(
                            captureDistance = 4.0,
                            overlapPercent = 75.0,
                            flightSpeed = 2.0,
                            preferredCamera = PreferredCamera.TELE_70MM,
                            photosPerFace = 20,
                            facesToInspect = BladeFace.inspectionOrder.toMutableList()
                        )
                    }
                }
            )
        }
    }

    fun setCaptureDistance(distance: Double) {
        _uiState.update { it.copy(captureDistance = distance.coerceIn(2.0, 8.0)) }
    }

    fun setOverlapPercent(overlap: Double) {
        _uiState.update { it.copy(overlapPercent = overlap.coerceIn(50.0, 90.0)) }
    }

    fun setFlightSpeed(speed: Double) {
        _uiState.update { it.copy(flightSpeed = speed.coerceIn(0.5, 5.0)) }
    }

    fun setPreferredCamera(camera: PreferredCamera) {
        _uiState.update { it.copy(preferredCamera = camera) }
    }

    fun setPhotosPerFace(count: Int) {
        _uiState.update { it.copy(photosPerFace = count.coerceIn(5, 50)) }
    }

    fun toggleFace(face: BladeFace) {
        _uiState.update { state ->
            val faces = state.facesToInspect.toMutableList()
            if (faces.contains(face)) {
                if (faces.size > 1) faces.remove(face) // Keep at least one face
            } else {
                faces.add(face)
            }
            state.copy(facesToInspect = faces)
        }
    }

    fun setVerticalBlade(position: Int) {
        _uiState.update { it.copy(verticalBladePosition = position.coerceIn(1, 3)) }
    }

    /**
     * Build a modified config from user adjustments.
     */
    fun getModifiedConfig(): TurbineModelFlightConfig? {
        val state = _uiState.value
        val baseConfig = state.config ?: return null

        return baseConfig.copy(
            captureDistanceM = state.captureDistance,
            overlapPercent = state.overlapPercent,
            flightSpeedMs = state.flightSpeed,
            preferredCamera = state.preferredCamera,
            photosPerFace = state.photosPerFace
        )
    }
}

data class FlightConfigUiState(
    val config: TurbineModelFlightConfig? = null,
    val captureDistance: Double = 4.0,
    val overlapPercent: Double = 75.0,
    val flightSpeed: Double = 2.0,
    val preferredCamera: PreferredCamera = PreferredCamera.TELE_70MM,
    val photosPerFace: Int = 20,
    val facesToInspect: List<BladeFace> = BladeFace.inspectionOrder,
    val verticalBladePosition: Int = 1
)
