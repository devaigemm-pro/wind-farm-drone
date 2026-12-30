package com.coreinsight.drone.ui.cleaning

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.domain.model.CleaningCampaign
import com.coreinsight.drone.domain.repository.CleaningRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

/**
 * Top-level list: cleaning campaigns (campaign.type = 'cleaning') for the technician.
 */
@HiltViewModel
class CleaningListViewModel @Inject constructor(
    private val cleaningRepository: CleaningRepository,
    private val authRepository: com.coreinsight.drone.domain.repository.AuthRepository,
    private val cleaningUploadManager: com.coreinsight.drone.sync.CleaningUploadManager,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : ViewModel() {

    private val _uiState = MutableStateFlow(CleaningListUiState())
    val uiState: StateFlow<CleaningListUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<CleaningListEvent>()
    val events: SharedFlow<CleaningListEvent> = _events.asSharedFlow()

    init {
        loadCampaigns()
        observeSyncStatus()
    }

    private fun observeSyncStatus() {
        viewModelScope.launch {
            cleaningUploadManager.pendingPhotoCountFlow().collect { count ->
                _uiState.update { it.copy(pendingSync = count) }
            }
        }
        viewModelScope.launch {
            cleaningUploadManager.state.collect { st ->
                _uiState.update {
                    it.copy(isSyncing = st == com.coreinsight.drone.sync.UploadState.UPLOADING)
                }
            }
        }
    }

    /**
     * Manually push the offline queue so pending cleaning photos upload now.
     * forceSync() starts a drain, or wakes one that is sleeping (backoff / weak-network wait) so it
     * retries right now; a transfer in progress is not interrupted. The pendingSync/isSyncing
     * flows refresh the UI on their own.
     */
    fun syncNow() {
        if (!networkMonitor.isOnlineNow()) {
            viewModelScope.launch {
                _events.emit(CleaningListEvent.ShowMessage("Sin conexión. Conéctate a una red para sincronizar."))
            }
            return
        }
        cleaningUploadManager.forceSync()
    }

    fun loadCampaigns() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            cleaningRepository.getCleaningCampaigns().fold(
                onSuccess = { campaigns ->
                    _uiState.update { it.copy(isLoading = false, campaigns = campaigns) }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isLoading = false, error = e.message) }
                }
            )
        }
    }

    fun openCampaign(campaign: CleaningCampaign) {
        viewModelScope.launch {
            val title = listOfNotNull(
                campaign.windFarmName?.takeIf { it.isNotBlank() },
                campaign.turbineName?.takeIf { it.isNotBlank() }
            ).joinToString(" ").ifBlank { campaign.name ?: "" }
            _events.emit(CleaningListEvent.OpenCampaign(campaign.campaignId, title))
        }
    }

    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
            _events.emit(CleaningListEvent.NavigateToLogin)
        }
    }
}

data class CleaningListUiState(
    val isLoading: Boolean = false,
    val campaigns: List<CleaningCampaign> = emptyList(),
    val error: String? = null,
    val pendingSync: Int = 0,
    val isSyncing: Boolean = false
)

sealed class CleaningListEvent {
    data class OpenCampaign(val campaignId: String, val turbineName: String) : CleaningListEvent()
    data class ShowMessage(val message: String) : CleaningListEvent()
    data object NavigateToLogin : CleaningListEvent()
}
