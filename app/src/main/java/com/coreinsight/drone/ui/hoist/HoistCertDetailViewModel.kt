package com.coreinsight.drone.ui.hoist

import com.coreinsight.drone.domain.util.suspendRunCatching
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.HoistCertRepository
import com.coreinsight.drone.hoist.HoistCertPhotoCapture
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class HoistCertDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val hoistRepository: HoistCertRepository,
    private val hoistPhotoCapture: HoistCertPhotoCapture,
    private val hoistUploadManager: com.coreinsight.drone.sync.HoistCertUploadManager,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : ViewModel() {

    private val campaignId: String = savedStateHandle["campaignId"] ?: ""
    private val turbineName: String = savedStateHandle["turbineName"] ?: ""

    private val _uiState = MutableStateFlow(HoistCertDetailUiState())
    val uiState: StateFlow<HoistCertDetailUiState> = _uiState.asStateFlow()

    init {
        loadHoist()
        observeSync()
        _uiState.update { it.copy(turbineName = turbineName) }
    }

    private fun observeSync() {
        viewModelScope.launch {
            hoistUploadManager.pendingPhotoCountFlow()
                .distinctUntilChanged()
                .collect { count ->
                    val prev = _uiState.value.pendingSync
                    _uiState.update { it.copy(pendingSync = count) }
                    if (count < prev) refreshCounts()
                    if (count == 0 && prev > 0) refreshCounts()
                }
        }
        viewModelScope.launch {
            hoistUploadManager.state.collect { st ->
                _uiState.update { it.copy(isSyncing = st == com.coreinsight.drone.sync.UploadState.UPLOADING) }
            }
        }
        hoistUploadManager.startProcessing()
    }

    /** Re-read the hoist so per-item photo counts / state are up to date. */
    private fun refreshCounts() {
        viewModelScope.launch {
            hoistRepository.getHoistCert(campaignId).onSuccess { fresh ->
                _uiState.update { st ->
                    val current = st.hoist ?: return@update st
                    // Never let a photo badge go DOWN (DB count may lag the optimistic bump).
                    val merged = current.items.map { item ->
                        val f = fresh.items.firstOrNull { it.itemCode == item.itemCode }
                        if (f != null) item.copy(
                            photoCount = maxOf(item.photoCount, f.photoCount),
                            passed = f.passed ?: item.passed,
                            measurementValue = f.measurementValue ?: item.measurementValue
                        ) else item
                    }
                    st.copy(hoist = current.copy(items = merged))
                }
            }
            currentItem?.let { loadItemPhotos(it.itemCode, preserveLocal = true) }
        }
    }

    private fun loadHoist() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            hoistRepository.getHoistCert(campaignId).fold(
                onSuccess = { hoist ->
                    // Land on the first capturable (leaf) item, skipping step/subgroup headers.
                    val firstCapturable = hoist.items.indexOfFirst { it.capturable }.coerceAtLeast(0)
                    val firstItem = hoist.items.getOrNull(firstCapturable)
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            hoist = hoist,
                            currentItemIndex = firstCapturable,
                            measurementDraft = firstItem?.measurementValue.orEmpty()
                        )
                    }
                    hoist.items.getOrNull(firstCapturable)?.let { loadItemPhotos(it.itemCode) }
                },
                onFailure = { e -> _uiState.update { it.copy(isLoading = false, error = e.message) } }
            )
        }
    }

    private val currentItem: HoistCertItem?
        get() = _uiState.value.items.getOrNull(_uiState.value.currentItemIndex)

    // ─── Navigation between items (skip step/subgroup headers) ───

    fun goToItem(requestedIndex: Int) {
        _uiState.value.hoist ?: return
        val items = _uiState.value.items
        if (items.isEmpty()) return

        // Skip non-capturable headers in the direction of travel.
        val forward = requestedIndex >= _uiState.value.currentItemIndex
        var index = requestedIndex
        while (index in items.indices && !items[index].capturable) {
            index += if (forward) 1 else -1
        }
        if (index < 0 || index >= items.size) return

        // Flush any pending measurement draft before leaving the current item.
        flushMeasurementDraft()

        val item = items[index]
        val sameItem = index == _uiState.value.currentItemIndex
        _uiState.update {
            it.copy(
                currentItemIndex = index,
                thumbStripVisible = if (sameItem) !it.thumbStripVisible else true,
                measurementDraft = item.measurementValue.orEmpty()
            )
        }
        loadItemPhotos(item.itemCode)
    }

    fun nextItem() = goToItem(_uiState.value.currentItemIndex + 1)
    fun previousItem() = goToItem(_uiState.value.currentItemIndex - 1)

    private fun loadItemPhotos(itemCode: String, preserveLocal: Boolean = false) {
        val kept = if (preserveLocal) {
            _uiState.value.itemPhotos.filter { it.id.startsWith(LOCAL_PHOTO_PREFIX) }
        } else emptyList()
        _uiState.update { it.copy(itemPhotos = kept, photosLoading = true) }
        viewModelScope.launch {
            hoistRepository.getItemPhotos(campaignId, itemCode).fold(
                onSuccess = { photos ->
                    val remoteOrders = photos.map { it.captureOrder }.toSet()
                    val stillPending = kept.filterNot { it.captureOrder in remoteOrders }
                    _uiState.update { it.copy(itemPhotos = photos + stillPending, photosLoading = false) }
                },
                onFailure = { _uiState.update { it.copy(itemPhotos = kept, photosLoading = false) } }
            )
        }
    }

    // ─── CHECK: Cumple / No cumple ───────────────────────────────

    fun setCheckPassed(passed: Boolean) {
        if (_uiState.value.isReadOnly) return
        val item = currentItem ?: return
        if (item.itemType != HoistItemType.CHECK) return
        applyItemState(item, passed = passed, measurementValue = null)
    }

    // ─── MEASUREMENT: debounced auto-save (700 ms after last keystroke) ──

    private var measurementAutoSaveJob: Job? = null

    fun updateMeasurementDraft(text: String) {
        if (_uiState.value.isReadOnly) return
        _uiState.update { it.copy(measurementDraft = text) }
        scheduleMeasurementAutoSave()
    }

    private fun scheduleMeasurementAutoSave() {
        measurementAutoSaveJob?.cancel()
        measurementAutoSaveJob = viewModelScope.launch {
            delay(700)
            persistMeasurementDraft()
        }
    }

    /** Persist the current measurement draft immediately (on navigation / finalize). */
    private fun flushMeasurementDraft() {
        measurementAutoSaveJob?.cancel()
        persistMeasurementDraft()
    }

    private fun persistMeasurementDraft() {
        val item = currentItem ?: return
        if (item.itemType != HoistItemType.MEASUREMENT) return
        val value = _uiState.value.measurementDraft.trim()
        if (value == item.measurementValue.orEmpty().trim()) return
        applyItemState(item, passed = null, measurementValue = value.ifBlank { null })
    }

    /** Optimistically update the item, promote the campaign, and enqueue the upsert offline-first. */
    private fun applyItemState(item: HoistCertItem, passed: Boolean?, measurementValue: String?) {
        _uiState.update { st ->
            val hoist = st.hoist ?: return@update st
            val updated = hoist.items.map {
                if (it.itemCode == item.itemCode) it.copy(
                    passed = if (item.itemType == HoistItemType.CHECK) passed else it.passed,
                    measurementValue = if (item.itemType == HoistItemType.MEASUREMENT) measurementValue else it.measurementValue
                ) else it
            }
            st.copy(hoist = hoist.copy(items = updated))
        }
        viewModelScope.launch {
            suspendRunCatching { hoistRepository.markInProgress(campaignId) }
            suspendRunCatching {
                hoistUploadManager.enqueueItemState(
                    campaignId = campaignId,
                    itemCode = item.itemCode,
                    itemType = item.itemType.value,
                    passed = if (item.itemType == HoistItemType.CHECK) passed else null,
                    measurementValue = if (item.itemType == HoistItemType.MEASUREMENT) measurementValue else null,
                    measurementUnit = if (item.itemType == HoistItemType.MEASUREMENT) item.measurementUnit else null
                )
            }
        }
    }

    // ─── Photo capture / import (optional for check/measurement) ──

    fun capturePhoto() {
        if (_uiState.value.isReadOnly) return
        val item = currentItem ?: return
        if (!item.capturable) return
        runPhotoOp(item) { order ->
            hoistPhotoCapture.capture(campaignId, item.itemCode, order)
        }
    }

    fun attachPhotoFromGallery(uri: android.net.Uri) {
        if (_uiState.value.isReadOnly) return
        val item = currentItem ?: return
        if (!item.capturable) return
        runPhotoOp(item) { order ->
            hoistPhotoCapture.importFromUri(uri, campaignId, item.itemCode, order)
        }
    }

    private fun runPhotoOp(item: HoistCertItem, op: suspend (order: Int) -> Result<String>) {
        viewModelScope.launch {
            _uiState.update { it.copy(isCapturing = true) }
            val nextOrder = item.photoCount + 1
            op(nextOrder).fold(
                onSuccess = { localPath ->
                    suspendRunCatching { hoistRepository.markInProgress(campaignId) }
                    _uiState.update { st ->
                        val hoist = st.hoist ?: return@update st.copy(isCapturing = false)
                        val updated = hoist.items.map {
                            if (it.itemCode == item.itemCode) it.copy(photoCount = it.photoCount + 1) else it
                        }
                        val optimistic = st.itemPhotos + HoistCertPhoto(
                            id = "$LOCAL_PHOTO_PREFIX${item.itemCode}#$nextOrder",
                            url = localPath,
                            thumbnailUrl = localPath,
                            filename = null,
                            captureOrder = nextOrder
                        )
                        val showHere = item.itemCode == currentItem?.itemCode
                        st.copy(
                            isCapturing = false,
                            hoist = hoist.copy(items = updated),
                            itemPhotos = if (showHere) optimistic else st.itemPhotos,
                            thumbStripVisible = if (showHere) true else st.thumbStripVisible
                        )
                    }
                },
                onFailure = { e -> _uiState.update { it.copy(isCapturing = false, error = e.message) } }
            )
        }
    }

    fun deleteItemPhoto(photo: HoistCertPhoto) {
        if (_uiState.value.isReadOnly) return
        if (_uiState.value.syncInProgress) {
            _uiState.update { it.copy(error = "Espera a que terminen de sincronizar las fotos antes de eliminar.") }
            return
        }
        val item = currentItem ?: return
        viewModelScope.launch {
            hoistRepository.deleteItemPhoto(photo.id).fold(
                onSuccess = {
                    _uiState.update { st ->
                        val hoist = st.hoist
                        val updated = hoist?.items?.map {
                            if (it.itemCode == item.itemCode)
                                it.copy(photoCount = (it.photoCount - 1).coerceAtLeast(0))
                            else it
                        }
                        st.copy(
                            itemPhotos = st.itemPhotos.filterNot { it.id == photo.id },
                            hoist = if (hoist != null && updated != null) hoist.copy(items = updated) else hoist
                        )
                    }
                    loadItemPhotos(item.itemCode)
                },
                onFailure = { e -> _uiState.update { it.copy(error = "No se pudo eliminar la foto: ${e.message}") } }
            )
        }
    }

    // ─── Finalize ────────────────────────────────────────────────

    fun finalizeHoist() {
        if (_uiState.value.isReadOnly) return
        flushMeasurementDraft()

        // Every LEAF item must be complete (type-dependent rule).
        // Holgura de freno: son alternativas (0.20-0.50 ó 0.50-1mm); basta con que UNA esté completa.
        val all = _uiState.value.items
        val brakeCodes = setOf("critica_holgura_freno_020_050", "critica_holgura_freno_050_100")
        val brakeOk = all.any { it.itemCode in brakeCodes && it.isComplete }
        val incomplete = all.filter {
            it.capturable && !it.isComplete && !(brakeOk && it.itemCode in brakeCodes)
        }
        if (incomplete.isNotEmpty()) {
            val labels = incomplete.joinToString(", ") { it.itemLabel }
            _uiState.update { it.copy(error = "Faltan ítems por completar: $labels") }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isFinalizing = true) }
            suspendRunCatching { hoistUploadManager.enqueueFinalize(campaignId) }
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

data class HoistCertDetailUiState(
    val isLoading: Boolean = false,
    val isCapturing: Boolean = false,
    val isFinalizing: Boolean = false,
    val finalized: Boolean = false,
    val finalizedOffline: Boolean = false,
    val hoist: HoistCert? = null,
    val currentItemIndex: Int = 0,
    val pendingSync: Int = 0,
    val isSyncing: Boolean = false,
    val itemPhotos: List<HoistCertPhoto> = emptyList(),
    val photosLoading: Boolean = false,
    val thumbStripVisible: Boolean = true,
    val measurementDraft: String = "",
    val turbineName: String = "",
    val error: String? = null
) {
    /** All items (including step/subgroup headers) in catalog order. */
    val items: List<HoistCertItem> get() = hoist?.items ?: emptyList()
    val currentItem: HoistCertItem? get() = items.getOrNull(currentItemIndex)

    /** First / last among the CAPTURABLE items (headers are skipped by navigation). */
    val isFirstItem: Boolean get() {
        val firstCapturable = items.indexOfFirst { it.capturable }
        return currentItemIndex <= firstCapturable
    }
    val isLastItem: Boolean get() {
        val lastCapturable = items.indexOfLast { it.capturable }
        return hoist != null && currentItemIndex >= lastCapturable
    }

    /** Read-only mode: the certification is already finalized. Review allowed, no edits. */
    val isReadOnly: Boolean get() = hoist?.status == HoistCertStatus.DONE
    /** True while photos are actually reprocessing (based on pendingSync). */
    val syncInProgress: Boolean get() = pendingSync > 0
}
