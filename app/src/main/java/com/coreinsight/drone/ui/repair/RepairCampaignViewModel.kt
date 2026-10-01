package com.coreinsight.drone.ui.repair

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.domain.model.RepairWorkOrder
import com.coreinsight.drone.domain.repository.RepairRepository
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
    private val tokenStorage: TokenStorage
) : ViewModel() {

    private val quoteId: String = savedStateHandle["quoteId"] ?: ""
    val turbineName: String = savedStateHandle["turbineName"] ?: ""

    private val _uiState = MutableStateFlow(RepairCampaignUiState())
    val uiState: StateFlow<RepairCampaignUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<RepairCampaignEvent>()
    val events: SharedFlow<RepairCampaignEvent> = _events.asSharedFlow()

    init {
        loadWorkOrders()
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
    val error: String? = null
)

sealed class RepairCampaignEvent {
    data class OpenRepair(
        val repairId: String,
        val workOrderId: String,
        val defectName: String,
        val defectSide: String?
    ) : RepairCampaignEvent()
}
