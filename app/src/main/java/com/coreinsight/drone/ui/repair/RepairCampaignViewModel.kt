package com.coreinsight.drone.ui.repair

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.domain.model.RepairWorkOrder
import com.coreinsight.drone.domain.repository.RepairRepository
import com.coreinsight.drone.sync.NetworkMonitor
import com.coreinsight.drone.sync.RepairUploadManager
import com.coreinsight.drone.sync.UploadState
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Detail of a repair campaign: the list of defects (work orders) to repair.
 */
@HiltViewModel
class RepairCampaignViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repairRepository: RepairRepository,
    private val tokenStorage: TokenStorage,
    private val repairUploadManager: RepairUploadManager,
    private val networkMonitor: NetworkMonitor
) : ViewModel() {

    private val quoteId: String = savedStateHandle["quoteId"] ?: ""
    val turbineName: String = savedStateHandle["turbineName"] ?: ""

    private val _uiState = MutableStateFlow(RepairCampaignUiState())
    val uiState: StateFlow<RepairCampaignUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<RepairCampaignEvent>()
    val events: SharedFlow<RepairCampaignEvent> = _events.asSharedFlow()

    init {
        loadWorkOrders()
        observeSyncStatus()
    }

    private fun observeSyncStatus() {
        viewModelScope.launch {
            repairUploadManager.pendingPhotoCountFlow().collect { count ->
                _uiState.update { it.copy(pendingSync = count) }
            }
        }
        viewModelScope.launch {
            repairUploadManager.state.collect { state ->
                _uiState.update { it.copy(isSyncing = state == UploadState.UPLOADING) }
            }
        }
    }

    /**
     * Manually push the offline queue so pending repair photos upload now.
     * forceSync() starts a drain, or wakes one that is sleeping (backoff / weak-network wait) so it
     * retries right now; a transfer in progress is not interrupted. The pendingSync/isSyncing
     * flows refresh the UI on their own.
     */
    fun syncNow() {
        if (!networkMonitor.isOnlineNow()) {
            _uiState.update { it.copy(error = "Sin conexión. Conéctate a una red para sincronizar.") }
            return
        }
        repairUploadManager.forceSync()
    }

    fun loadWorkOrders() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            repairRepository.getWorkOrdersForCampaign(quoteId).fold(
                onSuccess = { orders ->
                    _uiState.update { it.copy(isLoading = false, workOrders = orders) }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message) }
                }
            )
        }
    }

    fun openWorkOrder(order: RepairWorkOrder) {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            val techId = tokenStorage.userId
            if (techId == null) {
                _uiState.update { it.copy(isLoading = false, error = "No autenticado") }
                return@launch
            }
            repairRepository.startOrGetRepair(
                workOrderId = order.workOrderId,
                defectId = order.defectId,
                turbineId = order.turbineId,
                technicianId = techId
            ).fold(
                onSuccess = { repair ->
                    _uiState.update { it.copy(isLoading = false) }
                    // Identifier comes ONLY from the web spreadsheet (defect_identifier). Empty → blank.
                    val defectIdent = order.defectIdentifier?.takeIf { it.isNotBlank() } ?: ""
                    _events.emit(
                        RepairCampaignEvent.OpenRepair(
                            repair.id,
                            order.workOrderId,
                            defectIdent,
                            order.defectSide
                        )
                    )
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message) }
                }
            )
        }
    }
}

data class RepairCampaignUiState(
    val isLoading: Boolean = false,
    val workOrders: List<RepairWorkOrder> = emptyList(),
    val error: String? = null,
    val pendingSync: Int = 0,
    val isSyncing: Boolean = false
)

sealed class RepairCampaignEvent {
    data class OpenRepair(
        val repairId: String,
        val workOrderId: String,
        val defectName: String,
        val defectSide: String?
    ) : RepairCampaignEvent()
}
