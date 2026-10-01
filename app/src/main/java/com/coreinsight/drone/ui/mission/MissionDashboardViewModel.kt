package com.coreinsight.drone.ui.mission

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.data.local.dao.CapturedPhotoDao
import com.coreinsight.drone.data.local.dao.FlightLogDao
import com.coreinsight.drone.data.local.dao.SyncQueueDao
import com.coreinsight.drone.data.local.entity.CapturedPhotoEntity
import com.coreinsight.drone.data.local.entity.FlightLogEntity
import com.coreinsight.drone.dji.*
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.CampaignRepository
import com.coreinsight.drone.domain.repository.WindFarmRepository
import com.coreinsight.drone.flightplan.FlightPlanGenerator
import com.coreinsight.drone.sync.*
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class MissionDashboardViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val campaignRepository: CampaignRepository,
    private val windFarmRepository: WindFarmRepository,
    private val flightPlanGenerator: FlightPlanGenerator,
    private val photoRepository: com.coreinsight.drone.domain.repository.PhotoRepository,
    private val waypointMissionManager: WaypointMissionManager,
    private val droneConnection: DroneConnectionManager,
    private val telemetryManager: TelemetryManager,
    private val flightController: FlightController,
    private val photoCaptureHandler: PhotoCaptureHandler,
    private val uploadManager: UploadManager,
    private val networkMonitor: NetworkMonitor,
    private val simulatorMode: SimulatorMode,
    private val cameraXCaptureManager: CameraXCaptureManager,
    private val tokenStorage: com.coreinsight.drone.data.local.TokenStorage,
    private val capturedPhotoDao: CapturedPhotoDao,
    private val syncQueueDao: SyncQueueDao,
    private val flightLogDao: FlightLogDao
) : ViewModel() {

    private val campaignId: String = savedStateHandle["campaignId"] ?: ""
    private val windFarmId: String = savedStateHandle["windFarmId"] ?: ""

    private val useSimulator: Boolean get() = SimulatorMode.enabled

    private val _uiState = MutableStateFlow(MissionDashboardUiState())
    val uiState: StateFlow<MissionDashboardUiState> = _uiState.asStateFlow()

    // Telemetry flows exposed directly (from simulator or real telemetry)
    val batteryPercent = if (SimulatorMode.enabled) simulatorMode.batteryPercent else telemetryManager.batteryPercent
    val connectionState = networkMonitor.connectionState
    val missionState = if (SimulatorMode.enabled) simulatorMode.missionState else waypointMissionManager.missionState
    val missionProgress = if (SimulatorMode.enabled) simulatorMode.missionProgress else waypointMissionManager.missionProgress
    val uploadProgress = uploadManager.uploadProgress
    val uploadState = uploadManager.uploadState

    private var currentFlightPlan: FlightPlan? = null

    /** Exposed so the Fragment can bind the CameraX preview when in simulator mode. */
    fun cameraManager(): CameraXCaptureManager = cameraXCaptureManager

    val isSimulatorMode: Boolean get() = SimulatorMode.enabled

    // Live feeds for the dashboard "Últimas capturas" and "Log de Actividad" panels
    val recentPhotos = capturedPhotoDao.getRecentPhotosFlow(campaignId, limit = 15)
    val recentLogs = flightLogDao.getRecentLogsFlow(limit = 50)

    init {
        loadCampaignData()
        observeTelemetry()
    }

    private fun loadCampaignData() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }

            // Load campaign
            val campaignResult = campaignRepository.getCampaignById(campaignId)
            val campaign = campaignResult.getOrNull()

            // Load turbines
            val turbinesResult = windFarmRepository.getTurbinesForFarm(windFarmId)
            val turbines = turbinesResult.getOrElse { emptyList() }

            // Load inspections for the campaign
            val inspectionsResult = campaignRepository.getInspectionsForCampaign(campaignId)
            val inspections = inspectionsResult.getOrElse { emptyList() }

            // Load recent photos
            val photos = capturedPhotoDao.getForCampaign(campaignId)

            _uiState.update {
                it.copy(
                    isLoading = false,
                    campaign = campaign,
                    turbines = turbines,
                    inspections = inspections,
                    capturedPhotos = photos,
                    selectedTurbine = turbines.firstOrNull(),
                    inspectionClosed = campaign?.status != CampaignStatus.AWAITING_PHOTOS && campaign != null
                )
            }
        }
    }

    private fun observeTelemetry() {
        val batteryFlow = if (useSimulator) simulatorMode.batteryPercent else telemetryManager.batteryPercent
        val windFlow = if (useSimulator) simulatorMode.windSpeedMs else telemetryManager.windSpeedMs

        viewModelScope.launch {
            batteryFlow.collect { battery ->
                // Auto-RTH if battery critical (only while actively flying)
                if (battery in 1..25 && missionState.value == MissionState.EXECUTING) {
                    returnToHome()
                }
            }
        }

        viewModelScope.launch {
            windFlow.collect { wind ->
                // Abort if wind too strong
                if (wind > 12.0 && missionState.value == MissionState.EXECUTING) {
                    pauseMission()
                    _uiState.update { it.copy(warning = "Viento fuerte detectado: ${wind} m/s. Misión pausada.") }
                }
            }
        }
    }

    // ─── Turbine Selection ───────────────────────────────────────

    fun selectTurbine(turbine: Turbine) {
        _uiState.update { it.copy(selectedTurbine = turbine) }
    }

    // ─── Pre-Flight Checklist ────────────────────────────────────

    fun updateChecklist(checklist: PreFlightChecklist) {
        _uiState.update { it.copy(preFlightChecklist = checklist) }
    }

    fun validatePreFlight(): Boolean {
        val checklist = _uiState.value.preFlightChecklist

        val updated = if (useSimulator) {
            // In simulator mode, all checks pass automatically (no physical turbine/drone)
            val telemetry = simulatorMode.getCurrentPosition()
            checklist.copy(
                turbineStopped = true,
                verticalBladeIdentified = true,
                batteryAbove80 = telemetry.batteryPercent >= 80,
                rtkFixAcquired = true,
                windBelowLimit = telemetry.windSpeedMs < 12.0,
                storageAvailable = photoCaptureHandler.hasEnoughStorage(
                    _uiState.value.flightPlan?.totalPhotos ?: 100
                )
            )
        } else {
            val telemetry = telemetryManager.getCurrentPosition()
            checklist.copy(
                batteryAbove80 = telemetry.batteryPercent >= 80,
                rtkFixAcquired = telemetryManager.hasRtkFix(),
                windBelowLimit = telemetryManager.isWindSafe(),
                storageAvailable = photoCaptureHandler.hasEnoughStorage(
                    _uiState.value.flightPlan?.totalPhotos ?: 100
                )
            )
        }

        _uiState.update { it.copy(preFlightChecklist = updated) }
        return updated.allPassed
    }

    // ─── Flight Plan Generation ──────────────────────────────────

    fun generateFlightPlan(
        verticalBladePosition: Int = 1,
        facesToInspect: List<BladeFace> = BladeFace.inspectionOrder
    ) {
        viewModelScope.launch {
            val turbine = _uiState.value.selectedTurbine ?: return@launch
            val modelName = turbine.model ?: return@launch

            _uiState.update { it.copy(isGeneratingPlan = true) }

            // Get flight config for this turbine model
            val configResult = windFarmRepository.getFlightConfig(modelName)
            val config = configResult.getOrElse {
                // Use default config if not found
                TurbineModelFlightConfig(
                    id = "",
                    modelName = modelName,
                    hubHeightM = turbine.hubHeight ?: 80.0,
                    rotorDiameterM = 90.0,
                    bladeLengthM = turbine.blades.firstOrNull()?.lengthMeters ?: 44.0
                )
            }

            val input = FlightPlanInput(
                turbine = turbine,
                config = config,
                verticalBladePosition = verticalBladePosition,
                facesToInspect = facesToInspect
            )

            // Continue numbering from photos already uploaded to the backend so a new
            // inspection round does not overwrite previously captured photos.
            val existingCount = photoRepository.getPhotoCount(campaignId).getOrDefault(0)

            val plan = flightPlanGenerator.generateFlightPlan(input, orderOffset = existingCount)
            currentFlightPlan = plan

            _uiState.update {
                it.copy(
                    isGeneratingPlan = false,
                    flightPlan = plan,
                    flightConfig = config
                )
            }
        }
    }

    /**
     * Resolve the inspection id for the selected turbine, creating one if needed
     * (Paso 3 of the sync spec: one inspection per turbine in the campaign).
     */
    private suspend fun resolveInspectionId(): String? {
        val turbine = _uiState.value.selectedTurbine ?: return null

        // Reuse an existing inspection for this turbine in the campaign
        val existing = _uiState.value.inspections.firstOrNull { it.turbineId == turbine.id }
        if (existing != null) return existing.id

        // Otherwise create it
        val inspectorId = tokenStorage.userId ?: return null
        val created = campaignRepository.createInspection(campaignId, turbine.id, inspectorId).getOrNull()
        if (created != null) {
            _uiState.update { it.copy(inspections = it.inspections + created) }
        }
        return created?.id
    }

    // ─── Mission Control ─────────────────────────────────────────

    fun prepareMission() {
        viewModelScope.launch {
            val plan = currentFlightPlan ?: return@launch
            val result = if (useSimulator) {
                simulatorMode.prepareMission(plan)
            } else {
                waypointMissionManager.prepareMission(plan)
            }

            if (result.isFailure) {
                _uiState.update { it.copy(error = result.exceptionOrNull()?.message) }
            }
        }
    }

    fun startMission() {
        viewModelScope.launch {
            if (_uiState.value.inspectionClosed) {
                _uiState.update { it.copy(error = "La inspección está cerrada. No se pueden capturar más fotos.") }
                return@launch
            }
            if (!validatePreFlight()) {
                _uiState.update { it.copy(error = "Pre-flight checklist no completado") }
                return@launch
            }

            // Ensure a mission is prepared (simulator needs waypoints loaded)
            val plan = currentFlightPlan
            if (plan == null) {
                _uiState.update { it.copy(error = "Genera un plan de vuelo primero") }
                return@launch
            }

            // Set vertical blade on inspection
            val inspection = _uiState.value.inspections.firstOrNull()
            if (inspection != null) {
                campaignRepository.setVerticalBlade(inspection.id, "A")
            }

            // "Cargado por" must reflect the drone operator who uploads the photos,
            // not the web user who created the campaign.
            tokenStorage.userId?.let { operatorId ->
                campaignRepository.setCampaignUploader(campaignId, operatorId)
            }

            // Clean only COMPLETED sync entries so the queue stays small, but keep
            // captured photos — inspections are cumulative and previously uploaded
            // photos must remain.
            uploadManager.clearCompleted()

            if (useSimulator) {
                // Prepare then run through the simulator, capturing a real photo at each waypoint
                simulatorMode.prepareMission(plan)
                val inspectionId = resolveInspectionId()
                simulatorMode.startMission { _, waypoint ->
                    val result = photoCaptureHandler.captureAtWaypoint(campaignId, waypoint, inspectionId)
                    // Refresh the captured photo list so the UI updates live
                    val photos = capturedPhotoDao.getForCampaign(campaignId)
                    _uiState.update { it.copy(capturedPhotos = photos) }
                    if (result is CaptureResult.Error) {
                        _uiState.update { it.copy(warning = "Captura falló: ${result.message}") }
                    }
                }
                // Auto-start upload as photos come in
                uploadManager.startProcessing(campaignId)
            } else {
                val result = waypointMissionManager.startMission()
                if (result.isFailure) {
                    _uiState.update { it.copy(error = result.exceptionOrNull()?.message) }
                }
            }

            // Log takeoff
            val telemetry = if (useSimulator) simulatorMode.getCurrentPosition()
                            else telemetryManager.getCurrentPosition()
            flightLogDao.insert(FlightLogEntity(
                campaignId = campaignId,
                turbineId = _uiState.value.selectedTurbine?.id ?: "",
                eventType = "takeoff",
                latitude = telemetry.latitude,
                longitude = telemetry.longitude,
                altitudeAgl = telemetry.altitudeAgl,
                batteryPercent = telemetry.batteryPercent,
                windSpeedMs = telemetry.windSpeedMs,
                message = "Mission started"
            ))
        }
    }

    fun pauseMission() {
        viewModelScope.launch {
            if (useSimulator) simulatorMode.pauseMission()
            else waypointMissionManager.pauseMission()
        }
    }

    fun resumeMission() {
        viewModelScope.launch {
            if (useSimulator) {
                val inspectionId = resolveInspectionId()
                simulatorMode.resumeMission { _, waypoint ->
                    photoCaptureHandler.captureAtWaypoint(campaignId, waypoint, inspectionId)
                    val photos = capturedPhotoDao.getForCampaign(campaignId)
                    _uiState.update { it.copy(capturedPhotos = photos) }
                }
            } else {
                waypointMissionManager.resumeMission()
            }
        }
    }

    fun cancelMission() {
        viewModelScope.launch {
            if (useSimulator) simulatorMode.stopMission()
            else waypointMissionManager.stopMission()
        }
    }

    fun returnToHome() {
        viewModelScope.launch {
            if (useSimulator) {
                simulatorMode.returnToHome()
            } else {
                waypointMissionManager.stopMission()
                flightController.returnToHome()
            }

            flightLogDao.insert(FlightLogEntity(
                campaignId = campaignId,
                turbineId = _uiState.value.selectedTurbine?.id ?: "",
                eventType = "rth",
                latitude = telemetryManager.latitude.value,
                longitude = telemetryManager.longitude.value,
                altitudeAgl = telemetryManager.altitudeAgl.value,
                batteryPercent = telemetryManager.batteryPercent.value,
                windSpeedMs = telemetryManager.windSpeedMs.value,
                message = "Return to home initiated"
            ))
        }
    }

    // ─── Upload/Sync ─────────────────────────────────────────────

    fun startSync() {
        uploadManager.startProcessing(campaignId)
    }

    fun stopSync() {
        uploadManager.stopProcessing()
    }

    fun verifyIntegrity() {
        viewModelScope.launch {
            val result = uploadManager.verifyIntegrity(campaignId)
            result.fold(
                onSuccess = { isValid ->
                    if (isValid) {
                        // Photos synced OK. Do NOT close the campaign here — inspections are
                        // cumulative; only the "Finalizar Inspección" button closes it.
                        _uiState.update { it.copy(syncComplete = true) }
                    } else {
                        _uiState.update { it.copy(warning = "Discrepancia detectada. Re-subiendo fotos faltantes.") }
                        uploadManager.startProcessing(campaignId)
                    }
                },
                onFailure = { error ->
                    _uiState.update { it.copy(error = error.message) }
                }
            )
        }
    }

    /**
     * Finalize the inspection: stop any active mission, flush pending uploads,
     * verify integrity, mark the campaign as closed (no more captures allowed),
     * and update the campaign status to photos_uploaded.
     */
    fun finalizeInspection() {
        viewModelScope.launch {
            _uiState.update { it.copy(isFinalizing = true) }

            // Stop any running mission
            if (useSimulator) simulatorMode.stopMission()
            else waypointMissionManager.stopMission()

            // Ensure pending uploads are processed
            uploadManager.startProcessing(campaignId)

            // Verify local vs remote counts
            val integrity = uploadManager.verifyIntegrity(campaignId).getOrDefault(false)

            // Close the inspection at the DB level (status change blocks further captures
            // consistently across devices and the web platform)
            val statusResult = campaignRepository.updateCampaignStatus(
                campaignId, CampaignStatus.PHOTOS_UPLOADED
            )

            if (statusResult.isFailure) {
                // Do NOT mark as closed if the backend rejected the change (e.g. RLS)
                _uiState.update {
                    it.copy(
                        isFinalizing = false,
                        error = "No se pudo finalizar: ${statusResult.exceptionOrNull()?.message}"
                    )
                }
                return@launch
            }

            // Log the closure
            flightLogDao.insert(FlightLogEntity(
                campaignId = campaignId,
                turbineId = _uiState.value.selectedTurbine?.id ?: "",
                eventType = "finalize",
                latitude = null,
                longitude = null,
                altitudeAgl = null,
                batteryPercent = null,
                windSpeedMs = null,
                message = "Inspección finalizada y cerrada"
            ))

            _uiState.update {
                it.copy(
                    isFinalizing = false,
                    inspectionClosed = true,
                    syncComplete = integrity,
                    warning = if (!integrity)
                        "Inspección cerrada. Algunas fotos podrían seguir subiéndose."
                        else null
                )
            }
        }
    }

    // ─── Utilities ───────────────────────────────────────────────

    fun clearError() {
        _uiState.update { it.copy(error = null) }
    }

    fun clearWarning() {
        _uiState.update { it.copy(warning = null) }
    }

    fun getBladeProgress(): Map<String, Map<BladeFace, Int>> {
        val photos = _uiState.value.capturedPhotos
        val progress = mutableMapOf<String, MutableMap<BladeFace, Int>>()

        for (photo in photos) {
            val bladeMap = progress.getOrPut(photo.bladeId) { mutableMapOf() }
            val face = BladeFace.fromValue(photo.face)
            bladeMap[face] = (bladeMap[face] ?: 0) + 1
        }

        return progress
    }
}

data class MissionDashboardUiState(
    val isLoading: Boolean = false,
    val isGeneratingPlan: Boolean = false,
    val campaign: Campaign? = null,
    val turbines: List<Turbine> = emptyList(),
    val selectedTurbine: Turbine? = null,
    val inspections: List<Inspection> = emptyList(),
    val flightPlan: FlightPlan? = null,
    val flightConfig: TurbineModelFlightConfig? = null,
    val preFlightChecklist: PreFlightChecklist = PreFlightChecklist(),
    val capturedPhotos: List<CapturedPhotoEntity> = emptyList(),
    val syncComplete: Boolean = false,
    val isFinalizing: Boolean = false,
    val inspectionClosed: Boolean = false,
    val error: String? = null,
    val warning: String? = null
)
