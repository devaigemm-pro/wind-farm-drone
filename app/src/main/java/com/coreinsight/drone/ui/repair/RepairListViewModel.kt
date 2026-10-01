package com.coreinsight.drone.ui.repair

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.domain.model.RepairCampaign
import com.coreinsight.drone.domain.repository.RepairRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Top-level list: repair campaigns (approved quotes) grouped by turbine.
 */
@HiltViewModel
class RepairListViewModel @Inject constructor(
    private val repairRepository: RepairRepository,
    private val authRepository: com.coreinsight.drone.domain.repository.AuthRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(RepairListUiState())
    val uiState: StateFlow<RepairListUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<RepairListEvent>()
    val events: SharedFlow<RepairListEvent> = _events.asSharedFlow()

    init {
        loadCampaigns()
    }

    fun loadCampaigns() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            repairRepository.getRepairCampaigns().fold(
                onSuccess = { campaigns ->
                    _uiState.update { it.copy(isLoading = false, campaigns = campaigns) }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message) }
                }
            )
        }
    }

    fun openCampaign(campaign: RepairCampaign) {
        viewModelScope.launch {
            _events.emit(RepairListEvent.OpenCampaign(campaign.quoteId, campaign.turbineName ?: ""))
        }
    }

    fun logout() {
        viewModelScope.launch {
            authRepository.logout()   // clears the stored token/session
            _events.emit(RepairListEvent.NavigateToLogin)
        }
    }
}

data class RepairListUiState(
    val isLoading: Boolean = false,
    val campaigns: List<RepairCampaign> = emptyList(),
    val error: String? = null
)

sealed class RepairListEvent {
    data class OpenCampaign(val quoteId: String, val turbineName: String) : RepairListEvent()
    data object NavigateToLogin : RepairListEvent()
}
