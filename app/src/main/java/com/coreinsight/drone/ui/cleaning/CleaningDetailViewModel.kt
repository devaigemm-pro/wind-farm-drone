package com.coreinsight.drone.ui.cleaning

import com.coreinsight.drone.domain.util.suspendRunCatching
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.cleaning.CleaningPhotoCapture
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.CleaningRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class CleaningDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val cleaningRepository: CleaningRepository,
    private val cleaningPhotoCapture: CleaningPhotoCapture,
    private val cleaningUploadManager: com.coreinsight.drone.sync.CleaningUploadManager,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : ViewModel() {

    private val campaignId: String = savedStateHandle["campaignId"] ?: ""
    private val turbineName: String = savedStateHandle["turbineName"] ?: ""

    private val _uiState = MutableStateFlow(CleaningDetailUiState())
    val uiState: StateFlow<CleaningDetailUiState> = _uiState.asStateFlow()

    init {
        loadCleaning()
        observeSync()
        _uiState.update { it.copy(turbineName = turbineName) }
    }

    private fun observeSync() {
        viewModelScope.launch {
            cleaningUploadManager.pendingPhotoCountFlow()
                .distinctUntilChanged()
                .collect { count ->
                    val prev = _uiState.value.pendingSync
                    _uiState.update { it.copy(pendingSync = count) }
                    if (count < prev) refreshZoneCounts()
                    if (count == 0 && prev > 0) refreshZoneCounts()
                }
        }
        viewModelScope.launch {
            cleaningUploadManager.state.collect { st ->
                _uiState.update { it.copy(isSyncing = st == com.coreinsight.drone.sync.UploadState.UPLOADING) }
            }
        }
        cleaningUploadManager.startProcessing()
    }

    /** Re-read the cleaning so per-zone photo counts are up to date. */
    private fun refreshZoneCounts() {
        viewModelScope.launch {
            cleaningRepository.getCleaning(campaignId).onSuccess { fresh ->
                _uiState.update { st ->
                    val current = st.cleaning ?: return@update st
                    // Never let the badge go DOWN (the DB count may lag behind the optimistic
                    // local bump right after a capture). Take the max to keep it stable.
                    val merged = current.zones.map { zone ->
                        val f = fresh.zones.firstOrNull { it.zoneCode == zone.zoneCode }
                        if (f != null) zone.copy(
                            photoCount = maxOf(zone.photoCount, f.photoCount),
                            status = f.status
                        ) else zone
                    }
                    st.copy(cleaning = current.copy(zones = merged))
                }
            }
            currentZone?.let { loadZonePhotos(it.zoneCode, preserveLocal = true) }
        }
    }

    private fun loadCleaning() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            cleaningRepository.getCleaning(campaignId).fold(
                onSuccess = { cleaning ->
                    // Land on the first capturable zone (skip container headers).
                    val visible = cleaning.zones
                    val firstCapturable = visible.indexOfFirst { it.capturable }.coerceAtLeast(0)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            cleaning = cleaning,
                            currentZoneIndex = firstCapturable
                        )
                    }
                    visible.getOrNull(firstCapturable)?.let { loadZonePhotos(it.zoneCode) }
                },
                onFailure = { e -> _uiState.update { it.copy(isLoading = false, error = e.message) } }
            )
        }
    }

    private val currentZone: CleaningZone?
        get() = _uiState.value.visibleZones.getOrNull(_uiState.value.currentZoneIndex)

    // ─── Navigation between zones (skip container headers) ───────

    fun goToZone(requestedIndex: Int) {
        _uiState.value.cleaning ?: return
        val visible = _uiState.value.visibleZones
        if (visible.isEmpty()) return

        // Skip non-capturable container headers in the direction of travel.
        val forward = requestedIndex >= _uiState.value.currentZoneIndex
        var index = requestedIndex
        while (index in visible.indices && !visible[index].capturable) {
            index += if (forward) 1 else -1
        }
        if (index < 0 || index >= visible.size) return

        val zone = visible[index]
        val sameZone = index == _uiState.value.currentZoneIndex
        _uiState.update {
            it.copy(
                currentZoneIndex = index,
                thumbStripVisible = if (sameZone) !it.thumbStripVisible else true
            )
        }
        loadZonePhotos(zone.zoneCode)
    }

    fun nextZone() = goToZone(_uiState.value.currentZoneIndex + 1)
    fun previousZone() = goToZone(_uiState.value.currentZoneIndex - 1)

    private fun loadZonePhotos(zoneCode: String, preserveLocal: Boolean = false) {
        val kept = if (preserveLocal) {
            _uiState.value.zonePhotos.filter { it.id.startsWith(LOCAL_PHOTO_PREFIX) }
        } else emptyList()
        _uiState.update { it.copy(zonePhotos = kept, photosLoading = true) }
        viewModelScope.launch {
            cleaningRepository.getZonePhotos(campaignId, zoneCode).fold(
                onSuccess = { photos ->
                    val remoteOrders = photos.map { it.captureOrder }.toSet()
                    val stillPending = kept.filterNot { it.captureOrder in remoteOrders }
                    _uiState.update { it.copy(zonePhotos = photos + stillPending, photosLoading = false) }
                },
                onFailure = { _uiState.update { it.copy(zonePhotos = kept, photosLoading = false) } }
            )
        }
    }

    /** Delete a captured photo of the current zone. Updates count + strip. */
    fun deleteZonePhoto(photo: CleaningPhoto) {
        if (_uiState.value.isReadOnly) return
        if (_uiState.value.syncInProgress) {
            _uiState.update { it.copy(error = "Espera a que terminen de sincronizar las fotos antes de eliminar.") }
            return
        }
        val zone = currentZone ?: return
        viewModelScope.launch {
            cleaningRepository.deleteZonePhoto(photo.id).fold(
                onSuccess = {
                    _uiState.update { st ->
                        val cleaning = st.cleaning
                        val updatedZones = cleaning?.zones?.map {
                            if (it.zoneCode == zone.zoneCode)
                                it.copy(photoCount = (it.photoCount - 1).coerceAtLeast(0))
                            else it
                        }
                        st.copy(
                            zonePhotos = st.zonePhotos.filterNot { it.id == photo.id },
                            cleaning = if (cleaning != null && updatedZones != null)
                                cleaning.copy(zones = updatedZones) else cleaning
                        )
                    }
                    loadZonePhotos(zone.zoneCode)
                },
                onFailure = { e -> _uiState.update { it.copy(error = "No se pudo eliminar la foto: ${e.message}") } }
            )
        }
    }

    // ─── Photo capture / import ──────────────────────────────────

    fun capturePhoto() {
        if (_uiState.value.isReadOnly) return
        val zone = currentZone ?: return
        if (!zone.capturable) return
        runPhotoOp(zone) { order ->
            cleaningPhotoCapture.capture(
                campaignId = campaignId,
                zoneCode = zone.zoneCode,
                captureOrder = order
            )
        }
    }

    fun attachPhotoFromGallery(uri: android.net.Uri) {
        if (_uiState.value.isReadOnly) return
        val zone = currentZone ?: return
        if (!zone.capturable) return
        runPhotoOp(zone) { order ->
            cleaningPhotoCapture.importFromUri(
                uri = uri,
                campaignId = campaignId,
                zoneCode = zone.zoneCode,
                captureOrder = order
            )
        }
    }

    private fun runPhotoOp(zone: CleaningZone, op: suspend (order: Int) -> Result<String>) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCapturing = true) }
            val nextOrder = zone.photoCount + 1
            op(nextOrder).fold(
                onSuccess = { localPath ->
                    // First capture promotes the campaign open → in_progress (best-effort).
                    suspendRunCatching { cleaningRepository.markInProgress(campaignId) }
                    _uiState.update { st ->
                        val cleaning = st.cleaning ?: return@update st.copy(isCapturing = false)
                        val updated = cleaning.zones.map {
                            if (it.zoneCode == zone.zoneCode)
                                it.copy(photoCount = it.photoCount + 1, status = CleaningZoneStatus.IN_PROGRESS)
                            else it
                        }
                        val optimistic = st.zonePhotos + CleaningPhoto(
                            id = "$LOCAL_PHOTO_PREFIX${zone.zoneCode}#$nextOrder",
                            url = localPath,
                            thumbnailUrl = localPath,
                            filename = null,
                            captureOrder = nextOrder
                        )
                        val showHere = zone.zoneCode == currentZone?.zoneCode
                        st.copy(
                            isCapturing = false,
                            cleaning = cleaning.copy(zones = updated),
                            zonePhotos = if (showHere) optimistic else st.zonePhotos,
                            thumbStripVisible = if (showHere) true else st.thumbStripVisible
                        )
                    }
                },
                onFailure = { e ->
                    _uiState.update { it.copy(isCapturing = false, error = e.message) }
                }
            )
        }
    }

    // ─── Finalize ────────────────────────────────────────────────

    fun finalizeCleaning() {
        if (_uiState.value.isReadOnly) return
        // Ensure EVERY capturable zone has at least one photo before finalizing.
        val zonesWithoutPhoto = _uiState.value.visibleZones
            .filter { it.capturable && it.photoCount == 0 }
        if (zonesWithoutPhoto.isNotEmpty()) {
            val labels = zonesWithoutPhoto.joinToString(", ") { it.zoneLabel }
            _uiState.update { it.copy(error = "Faltan fotos en: $labels") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isFinalizing = true) }
            // Offline-first finalize: the op runs only after every photo of the campaign
            // has synced (CleaningUploadManager.processItem → getUnsyncedPhotoOpsForCampaign).
            suspendRunCatching { cleaningUploadManager.enqueueFinalize(campaignId) }
            val online = networkMonitor.isOnline.value
            _uiState.update {
                it.copy(
                    isFinalizing = false,
                    finalized = true,
                    finalizedOffline = !online || it.pendingSync > 0
                )
            }
        }
    }

    fun clearError() = _uiState.update { it.copy(error = null) }

    private companion object {
        const val LOCAL_PHOTO_PREFIX = "local:"
    }
}

data class CleaningDetailUiState(
    val isLoading: Boolean = false,
    val isCapturing: Boolean = false,
    val isFinalizing: Boolean = false,
    val finalized: Boolean = false,
    val finalizedOffline: Boolean = false,
    val cleaning: Cleaning? = null,
    val currentZoneIndex: Int = 0,
    val pendingSync: Int = 0,
    val isSyncing: Boolean = false,
    val zonePhotos: List<CleaningPhoto> = emptyList(),
    val photosLoading: Boolean = false,
    val thumbStripVisible: Boolean = true,
    val turbineName: String = "",
    val error: String? = null
) {
    /** All zones (including container headers) in catalog order. */
    val visibleZones: List<CleaningZone> get() = cleaning?.zones ?: emptyList()
    val currentZone: CleaningZone? get() = visibleZones.getOrNull(currentZoneIndex)

    /** First / last among the CAPTURABLE zones (headers are skipped by navigation). */
    val isFirstZone: Boolean get() {
        val firstCapturable = visibleZones.indexOfFirst { it.capturable }
        return currentZoneIndex <= firstCapturable
    }
    val isLastZone: Boolean get() {
        val lastCapturable = visibleZones.indexOfLast { it.capturable }
        return cleaning != null && currentZoneIndex >= lastCapturable
    }

    val currentZoneHasPhoto: Boolean get() = (currentZone?.photoCount ?: 0) > 0
    /** Read-only mode: the cleaning is already finalized. Review allowed, no edits. */
    val isReadOnly: Boolean get() = cleaning?.status == CleaningStatus.DONE
    /** True mientras haya fotos realmente reprocesándose (basado en pendingSync). */
    val syncInProgress: Boolean get() = pendingSync > 0
}
