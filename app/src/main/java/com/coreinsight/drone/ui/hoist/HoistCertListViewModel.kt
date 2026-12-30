package com.coreinsight.drone.ui.hoist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.domain.model.HoistCertCampaign
import com.coreinsight.drone.domain.repository.HoistCertRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Top-level list: hoist-certification campaigns (campaign.type = 'hoist_certification').
 */
@HiltViewModel
class HoistCertListViewModel @Inject constructor(
    private val hoistRepository: HoistCertRepository,
    private val authRepository: com.coreinsight.drone.domain.repository.AuthRepository,
    private val hoistUploadManager: com.coreinsight.drone.sync.HoistCertUploadManager,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : ViewModel() {

    private val _uiState = MutableStateFlow(HoistCertListUiState())
    val uiState: StateFlow<HoistCertListUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<HoistCertListEvent>()
    val events: SharedFlow<HoistCertListEvent> = _events.asSharedFlow()

    init {
        loadCampaigns()
        observeSyncStatus()
    }

    private fun observeSyncStatus() {
        viewModelScope.launch {
            hoistUploadManager.pendingPhotoCountFlow().collect { count ->
                _uiState.update { it.copy(pendingSync = count) }
            }
        }
        viewModelScope.launch {
            hoistUploadManager.state.collect { st ->
                _uiState.update {
                    it.copy(isSyncing = st == com.coreinsight.drone.sync.UploadState.UPLOADING)
                }
            }
        }
    }

    /**
     * Manually push the offline queue so pending certification photos upload now.
     * forceSync() starts a drain, or wakes one that is sleeping (backoff / weak-network wait) so it
     * retries right now; a transfer in progress is not interrupted. The pendingSync/isSyncing
     * flows refresh the UI on their own.
     */
    fun syncNow() {
        if (!networkMonitor.isOnlineNow()) {
            viewModelScope.launch {
                _events.emit(HoistCertListEvent.ShowMessage("Sin conexión. Conéctate a una red para sincronizar."))
            }
            return
        }
        hoistUploadManager.forceSync()
    }

    fun loadCampaigns() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            hoistRepository.getHoistCampaigns().fold(
                onSuccess = { campaigns ->
                    _uiState.update { it.copy(isLoading = false, campaigns = campaigns) }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message) }
                }
            )
        }
    }

    fun openCampaign(campaign: HoistCertCampaign) {
        viewModelScope.launch {
            val title = listOfNotNull(
                campaign.windFarmName?.takeIf { it.isNotBlank() },
                campaign.turbineName?.takeIf { it.isNotBlank() }
            ).joinToString(" ").ifBlank { campaign.name ?: "" }
            _events.emit(HoistCertListEvent.OpenCampaign(campaign.campaignId, title))
        }
    }

    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
            _events.emit(HoistCertListEvent.NavigateToLogin)
        }
    }
}

data class HoistCertListUiState(
    val isLoading: Boolean = false,
    val campaigns: List<HoistCertCampaign> = emptyList(),
    val error: String? = null,
    val pendingSync: Int = 0,
    val isSyncing: Boolean = false
)

sealed class HoistCertListEvent {
    data class OpenCampaign(val campaignId: String, val turbineName: String) : HoistCertListEvent()
    data class ShowMessage(val message: String) : HoistCertListEvent()
    data object NavigateToLogin : HoistCertListEvent()
}
