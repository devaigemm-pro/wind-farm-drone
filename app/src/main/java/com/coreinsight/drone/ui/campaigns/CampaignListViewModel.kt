package com.coreinsight.drone.ui.campaigns

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.AuthRepository
import com.coreinsight.drone.domain.repository.CampaignRepository
import com.coreinsight.drone.domain.repository.WindFarmRepository
import com.coreinsight.drone.sync.NetworkMonitor
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CampaignListViewModel @Inject constructor(
    private val campaignRepository: CampaignRepository,
    private val windFarmRepository: WindFarmRepository,
    private val authRepository: AuthRepository,
    private val tokenStorage: TokenStorage,
    private val networkMonitor: NetworkMonitor
) : ViewModel() {

    private val _uiState = MutableStateFlow(CampaignListUiState())
    val uiState: StateFlow<CampaignListUiState> = _uiState.asStateFlow()

    val connectionState: StateFlow<ConnectionState> = networkMonitor.connectionState

    private val _events = MutableSharedFlow<CampaignListEvent>()
    val events: SharedFlow<CampaignListEvent> = _events.asSharedFlow()

    init {
        // Only admins can create campaigns
        val isAdmin = UserRole.fromValue(tokenStorage.userRole ?: "") == UserRole.ADMIN
        _uiState.update { it.copy(canCreateCampaign = isAdmin) }
        loadCampaigns()
    }

    fun loadCampaigns() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }

            val userId = tokenStorage.userId
            if (userId == null) {
                _uiState.update { it.copy(isLoading = false, error = "Not authenticated") }
                return@launch
            }

            val result = campaignRepository.getCampaigns(userId)
            result.fold(
                onSuccess = { campaigns ->
                    // Show only campaigns pending drone capture (awaiting_photos)
                    val pendingCampaigns = campaigns.filter {
                        it.status == CampaignStatus.AWAITING_PHOTOS
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            campaigns = pendingCampaigns,
                            error = null
                        )
                    }
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(isLoading = false, error = error.message)
                    }
                }
            )
        }
    }

    fun loadWindFarms() {
        viewModelScope.launch {
            val result = windFarmRepository.getWindFarms()
            result.fold(
                onSuccess = { farms ->
                    _uiState.update { it.copy(windFarms = farms) }
                },
                onFailure = { /* handled silently */ }
            )
        }
    }

    fun createCampaign(name: String, windFarmId: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCreating = true) }

            val result = campaignRepository.createCampaign(name, windFarmId)
            result.fold(
                onSuccess = { campaign ->
                    _uiState.update { it.copy(isCreating = false) }
                    loadCampaigns()
                    _events.emit(CampaignListEvent.CampaignCreated(campaign.id))
                },
                onFailure = { error ->
                    _uiState.update {
                        it.copy(isCreating = false, error = error.message)
                    }
                }
            )
        }
    }

    fun selectCampaign(campaign: Campaign) {
        viewModelScope.launch {
            _events.emit(CampaignListEvent.NavigateToMission(campaign.id, campaign.windFarmId))
        }
    }

    fun logout() {
        viewModelScope.launch {
            authRepository.logout()
            _events.emit(CampaignListEvent.NavigateToLogin)
        }
    }
}

data class CampaignListUiState(
    val isLoading: Boolean = false,
    val isCreating: Boolean = false,
    val campaigns: List<Campaign> = emptyList(),
    val windFarms: List<WindFarm> = emptyList(),
    val canCreateCampaign: Boolean = false,
    val error: String? = null
)

sealed class CampaignListEvent {
    data class NavigateToMission(val campaignId: String, val windFarmId: String) : CampaignListEvent()
    data class CampaignCreated(val campaignId: String) : CampaignListEvent()
    data object NavigateToLogin : CampaignListEvent()
}
