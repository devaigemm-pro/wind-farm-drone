package com.coreinsight.drone.ui.progress

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.data.repository.ProgressHttpException
import com.coreinsight.drone.data.repository.ProgressRepository
import com.coreinsight.drone.data.repository.WindFarmRef
import com.coreinsight.drone.domain.progress.ProgressCalculator
import com.coreinsight.drone.domain.progress.ProgressPeriod
import com.coreinsight.drone.domain.progress.ProgressSection
import com.coreinsight.drone.domain.progress.SectionStats
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.IOException
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/**
 * "Avance de campañas": online-only. On any failure the data is cleared and an error is shown
 * (with retry); stale data is never served.
 */
@HiltViewModel
class CampaignProgressViewModel @Inject constructor(
    private val repository: ProgressRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(CampaignProgressUiState())
    val uiState: StateFlow<CampaignProgressUiState> = _uiState.asStateFlow()

    private var loadJob: Job? = null
    private var rawSections: List<ProgressSection> = emptyList()

    init {
        loadWindFarms()
    }

    fun loadWindFarms() {
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                val farms = repository.getWindFarms()
                val selected = _uiState.value.selectedFarmId?.takeIf { id -> farms.any { it.id == id } }
                    ?: farms.firstOrNull { it.name.contains("mogote", ignoreCase = true) }?.id
                    ?: farms.firstOrNull()?.id
                _uiState.update { it.copy(windFarms = farms, selectedFarmId = selected) }
                if (selected != null) fetchSections(selected)
                else _uiState.update { it.copy(isLoading = false, sections = emptyList()) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    fun selectFarm(id: String) {
        if (id == _uiState.value.selectedFarmId && _uiState.value.error == null) return
        _uiState.update { it.copy(selectedFarmId = id) }
        refresh()
    }

    fun selectPeriod(period: ProgressPeriod) {
        if (period == _uiState.value.period) return
        _uiState.update { it.copy(period = period) }
        // Period only clips the X axis: recompute from the data already read (no network).
        if (_uiState.value.error == null) publish()
    }

    /** Reloads the selected park (pull-to-refresh, retry, 5-min auto-refresh). */
    fun refresh() {
        val farm = _uiState.value.selectedFarmId
        if (farm == null) {
            loadWindFarms(); return
        }
        loadJob?.cancel()
        loadJob = viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true, error = null) }
            try {
                fetchSections(farm)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(e)
            }
        }
    }

    private suspend fun fetchSections(farmId: String) {
        rawSections = repository.loadSections(farmId)
        _uiState.update { it.copy(isLoading = false, error = null) }
        publish()
    }

    private fun publish() {
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val period = _uiState.value.period
        val stats = rawSections.map { ProgressCalculator.computeSection(it, period, today, zone) }
        _uiState.update { it.copy(sections = stats, loadedOnce = true) }
    }

    private fun fail(e: Exception) {
        rawSections = emptyList()
        val msg = when (e) {
            is IOException -> "Sin conexión. Revisa tu red e intenta de nuevo."
            is ProgressHttpException ->
                "No se pudo leer el avance (${e.message}). Puede faltar permiso de lectura."
            else -> "Error inesperado al cargar el avance."
        }
        _uiState.update { it.copy(isLoading = false, error = msg, sections = emptyList()) }
    }
}

data class CampaignProgressUiState(
    val windFarms: List<WindFarmRef> = emptyList(),
    val selectedFarmId: String? = null,
    val period: ProgressPeriod = ProgressPeriod.ALL,
    val isLoading: Boolean = false,
    val loadedOnce: Boolean = false,
    val error: String? = null,
    val sections: List<SectionStats> = emptyList()
)
