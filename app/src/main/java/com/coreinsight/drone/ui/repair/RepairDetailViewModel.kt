package com.coreinsight.drone.ui.repair

import com.coreinsight.drone.domain.util.suspendRunCatching
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.RepairRepository
import com.coreinsight.drone.repair.RepairPhotoCapture
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class RepairDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repairRepository: RepairRepository,
    private val repairPhotoCapture: RepairPhotoCapture,
    private val repairUploadManager: com.coreinsight.drone.sync.RepairUploadManager,
    private val networkMonitor: com.coreinsight.drone.sync.NetworkMonitor
) : ViewModel() {

    private val repairId: String = savedStateHandle["repairId"] ?: ""
    private val workOrderId: String = savedStateHandle["workOrderId"] ?: ""
    private val defectName: String = savedStateHandle["defectName"] ?: ""
    private val defectSide: String? = savedStateHandle["defectSide"]

    private val _uiState = MutableStateFlow(RepairDetailUiState())
    val uiState: StateFlow<RepairDetailUiState> = _uiState.asStateFlow()

    init {
        loadRepair()
        observeSync()
        _uiState.update { it.copy(defectName = defectName, defectSide = defectSide) }
    }

    /**
     * Observe the sync queue:
     * - pendingSync: photos still to upload/link (blocks capture + finalize while > 0).
     * - isSyncing: the manager is actively uploading.
     * As the count drops (each photo gets linked to its stage), we re-read the repair
     * so the per-stage photo counts reflect what's actually linked in the DB.
     */
    private fun observeSync() {
        viewModelScope.launch {
            // Contar FOTOS reprocesables (1 fila register_photo por foto), no filas de cola,
            // para que el texto "N fotos por cargar y enlazar" sea fiel y no cuente zombis.
            repairUploadManager.pendingPhotoCountFlow()
                .distinctUntilChanged()
                .collect { count ->
                    val prev = _uiState.value.pendingSync
                    _uiState.update { it.copy(pendingSync = count) }
                    // When the pending count decreases, photos were just linked to their
                    // stages — refresh so each stage shows its real linked photo count.
                    if (count < prev) refreshStageCounts()
                    // Sync fully drained → everything is uploaded and linked.
                    if (count == 0 && prev > 0) refreshStageCounts()
                }
        }
        viewModelScope.launch {
            repairUploadManager.state.collect { st ->
                _uiState.update { it.copy(isSyncing = st == com.coreinsight.drone.sync.UploadState.UPLOADING) }
            }
        }
        // Nudge the queue in case there are leftover items from a previous offline session.
        repairUploadManager.startProcessing()
    }

    /** Re-read the repair from the repository so per-stage photo counts are up to date. */
    private fun refreshStageCounts() {
        viewModelScope.launch {
            repairRepository.getRepair(repairId).onSuccess { fresh ->
                _uiState.update { st ->
                    val current = st.repair ?: return@update st
                    // Merge only the photoCount/status per stage; keep current index/notes.
                    // Never let the badge go DOWN: the DB count may briefly lag behind the
                    // optimistic local bump right after a capture, which caused the badge to
                    // flicker (disappear then reappear). Take the max to keep it stable.
                    val merged = current.stages.map { stage ->
                        val f = fresh.stages.firstOrNull { it.id == stage.id }
                        if (f != null) stage.copy(
                            photoCount = maxOf(stage.photoCount, f.photoCount),
                            status = f.status
                        ) else stage
                    }
                    st.copy(repair = current.copy(stages = merged))
                }
            }
            // A sync drain just linked photos remotely — refresh the current stage's
            // strip so optimistic local thumbnails are replaced by their remote versions.
            currentStage?.let { loadStagePhotos(it.id, preserveLocal = true) }
        }
    }

    private fun loadRepair() {
        viewModelScope.launch {
            _uiState.update { it.copy(isLoading = true) }
            repairRepository.getRepair(repairId).fold(
                onSuccess = { repair ->
                    // Index is relative to the VISIBLE stages. Sub-stages of each optional
                    // group are hidden unless their group header is enabled (same rule as visibleStages).
                    val visible = RepairStages.visibleOf(repair.stages)
                    // Review (completed) → always start on the first stage.
                    // Editing → resume on the last worked stage (currentStage) or first.
                    val currentIndex = if (repair.status == RepairStatus.COMPLETED) {
                        0
                    } else {
                        visible.indexOfFirst { it.stageCode == repair.currentStage }
                            .let { if (it >= 0) it else 0 }
                    }
                    _uiState.update {
                        it.copy(
                            isLoading = false,
                            repair = repair,
                            currentStageIndex = currentIndex,
                            noteDraft = visible.getOrNull(currentIndex)?.note ?: ""
                        )
                    }
                    // Load photos of the initially-selected stage (both modes: review gallery
                    // and edit thumbnail strip).
                    visible.getOrNull(currentIndex)?.let { loadStagePhotos(it.id) }
                },
                onFailure = { e -> _uiState.update { it.copy(isLoading = false, error = e.message) } }
            )
        }
    }

    private val currentStage: RepairStage?
        get() = _uiState.value.visibleStages.getOrNull(_uiState.value.currentStageIndex)

    /** A locked stage = optional group header not yet enabled (visible indicator, non-navigable). */
    private fun isLockedStage(st: RepairStage) = st.optional && !st.enabled

    // ─── Navigation between stages ───────────────────────────────

    fun goToStage(requestedIndex: Int) {
        _uiState.value.repair ?: return
        val visible = _uiState.value.visibleStages
        if (visible.isEmpty()) return

        // Skip locked (optional-disabled) stages in the direction of travel — they're
        // shown as an indicator but cannot be selected. The user can skip past them.
        val forward = requestedIndex >= _uiState.value.currentStageIndex
        var index = requestedIndex
        while (index in visible.indices && isLockedStage(visible[index])) {
            index += if (forward) 1 else -1
        }
        if (index < 0 || index >= visible.size) return

        val readOnly = _uiState.value.isReadOnly

        // Free navigation: any stage can be selected/captured in any order.
        // Photo completeness is validated only when pressing "Finalizar".

        // Persist note + Z drafts for the stage we're leaving (no-op in read-only)
        if (!readOnly) {
            persistNoteDraft()
            persistZDraft()
        }
        val stage = visible[index]
        val sameStage = index == _uiState.value.currentStageIndex
        _uiState.update {
            it.copy(
                currentStageIndex = index,
                noteDraft = stage.note ?: "",
                z1Draft = stage.z1?.let { v -> formatZ(v) } ?: "",
                z2Draft = stage.z2?.let { v -> formatZ(v) } ?: "",
                // Reclick on the current stage toggles the thumbnail strip;
                // moving to a different stage always shows it.
                thumbStripVisible = if (sameStage) !it.thumbStripVisible else true
            )
        }
        // Load the photos of this stage in BOTH modes: review shows the gallery,
        // edit shows the thumbnail strip of what's been captured so far.
        loadStagePhotos(stage.id)
        // Only track current stage on the server while editing
        if (!readOnly) {
            viewModelScope.launch { repairRepository.setCurrentStage(repairId, stage.stageCode) }
        }
    }

    /**
     * Load the stored photos of a stage (gallery / thumbnail strip).
     * [preserveLocal] keeps optimistic locally-captured thumbnails that haven't been
     * uploaded/linked yet, so they don't vanish while a refresh brings in remote photos.
     */
    private fun loadStagePhotos(stageId: String, preserveLocal: Boolean = false) {
        val kept = if (preserveLocal) {
            _uiState.value.stagePhotos.filter { it.id.startsWith(LOCAL_PHOTO_PREFIX) }
        } else emptyList()
        _uiState.update { it.copy(stagePhotos = kept, photosLoading = true) }
        viewModelScope.launch {
            repairRepository.getStagePhotos(stageId).fold(
                onSuccess = { photos ->
                    // Merge remote ↔ optimistic local by captureOrder, PREFERRING the local
                    // file whenever it still exists on disk. The local file is a trustworthy
                    // source even when the remote binary hasn't finished uploading yet
                    // (typical offline / intermittent network): register_photo may have
                    // created the DB row — so the remote appears in `photos` — while
                    // upload_photo hasn't pushed the binary, making the public URL 404 and
                    // Coil show a mute gray thumb. Only fall back to the remote URL when
                    // there is no usable local file for that captureOrder.
                    //
                    // A local whose file is GONE is dropped once its remote exists (the
                    // remote is now the only source). A local still pending with an existing
                    // file is kept even if a remote row already appeared.
                    val localByOrder = kept.associateBy { it.captureOrder }
                    val localFileExists = { p: RepairPhoto -> java.io.File(p.url).exists() }

                    // Start from remotes, but swap in the local file when it exists.
                    val remoteMerged = photos.map { remote ->
                        val local = localByOrder[remote.captureOrder]
                        if (local != null && localFileExists(local)) local else remote
                    }
                    val coveredOrders = photos.map { it.captureOrder }.toSet()
                    // Locals with no matching remote yet: keep them (still pending). Also keep
                    // a local whose file exists but whose remote hasn't appeared.
                    val stillPending = kept.filterNot { it.captureOrder in coveredOrders }

                    _uiState.update { it.copy(stagePhotos = remoteMerged + stillPending, photosLoading = false) }
                },
                onFailure = { _uiState.update { it.copy(stagePhotos = kept, photosLoading = false) } }
            )
        }
    }

    /** Delete a captured photo of the current stage (edit mode). Updates count + strip. */
    fun deleteStagePhoto(photo: RepairPhoto) {
        if (_uiState.value.isReadOnly) return
        if (_uiState.value.syncInProgress) {
            _uiState.update { it.copy(error = "Espera a que terminen de sincronizar las fotos antes de eliminar.") }
            return
        }
        val stage = currentStage ?: return
        viewModelScope.launch {
            repairRepository.deleteStagePhoto(photo.id).fold(
                onSuccess = {
                    // Remove from the strip and decrement the stage count locally.
                    _uiState.update { st ->
                        val repair = st.repair
                        val updatedStages = repair?.stages?.map {
                            if (it.id == stage.id)
                                it.copy(photoCount = (it.photoCount - 1).coerceAtLeast(0))
                            else it
                        }
                        st.copy(
                            stagePhotos = st.stagePhotos.filterNot { it.id == photo.id },
                            repair = if (repair != null && updatedStages != null)
                                repair.copy(stages = updatedStages) else repair
                        )
                    }
                    // Re-read to keep counts in sync with the DB.
                    loadStagePhotos(stage.id)
                },
                onFailure = { e -> _uiState.update { it.copy(error = "No se pudo eliminar la foto: ${e.message}") } }
            )
        }
    }

    fun nextStage() = goToStage(_uiState.value.currentStageIndex + 1)
    fun previousStage() = goToStage(_uiState.value.currentStageIndex - 1)

    // ─── Optional "Laminación interior" group toggle ─────────────

    /**
     * Turn an optional group on/off by its header code ("lam_int" or "nucleo").
     * Enabling reveals its sub-stages; disabling hides them (no rows/photos are deleted).
     * The selected index is clamped to the new visible list to avoid desalignment.
     */
    fun toggleOptionalGroup(headerCode: String, on: Boolean) {
        if (_uiState.value.isReadOnly) return
        val repair = _uiState.value.repair ?: return
        val codes = RepairStages.groupCodes(headerCode) ?: return
        val alreadyOn = repair.stages.any { it.stageCode == headerCode && it.enabled }
        if (alreadyOn == on) return

        // Optimistic local update: flip enabled on the group's stages.
        val updatedStages = repair.stages.map {
            if (it.stageCode in codes) it.copy(enabled = on) else it
        }
        val newRepair = repair.copy(stages = updatedStages)
        // Recompute the visible list with the SAME rule as visibleStages.
        val newVisible = RepairStages.visibleOf(updatedStages)
        // Where to land after the toggle:
        //  • Enabling → SELECT THE HEADER ITSELF (the row the user just swiped). It stays
        //    visible and its sub-stages appear right below it. Do NOT auto-jump to a
        //    sub-stage: that scrolled the header out of view, so the user perceived the
        //    "main stage disappearing".
        //  • Disabling → keep the current stage if still visible, otherwise clamp.
        val newIndex = if (on) {
            // Enabling → select the header itself (stays visible; sub-stages appear below).
            newVisible.indexOfFirst { it.stageCode == headerCode }.coerceAtLeast(0)
        } else {
            // Disabling → if the current stage still exists keep it; otherwise (it was one
            // of the collapsed sub-stages) land on the header we just locked.
            val currentCode = _uiState.value.currentStage?.stageCode
            newVisible.indexOfFirst { it.stageCode == currentCode }
                .let { if (it >= 0) it else newVisible.indexOfFirst { s -> s.stageCode == headerCode }.coerceAtLeast(0) }
        }
        _uiState.update { it.copy(repair = newRepair, currentStageIndex = newIndex, thumbStripVisible = true) }

        // Load the selected stage's photo strip.
        newVisible.getOrNull(newIndex)?.let { loadStagePhotos(it.id) }

        // Persist to the backend (best-effort; local state already reflects the change).
        viewModelScope.launch {
            repairRepository.setStageGroupEnabled(repairId, codes, on)
        }
    }

    /** True if the current stage has at least one captured photo. */
    private fun currentStageHasPhoto(): Boolean = (currentStage?.photoCount ?: 0) > 0

    // ─── Notes ───────────────────────────────────────────────────

    fun updateNoteDraft(text: String) {
        _uiState.update { it.copy(noteDraft = text) }
    }

    fun persistNoteDraft() {
        if (_uiState.value.isReadOnly) return  // notes are locked on a completed repair
        val stage = currentStage ?: return
        val note = _uiState.value.noteDraft
        if (note == (stage.note ?: "")) return
        viewModelScope.launch {
            repairRepository.saveStageNote(stage.id, note)
            // Update local model
            _uiState.update { st ->
                val repair = st.repair ?: return@update st
                val updated = repair.stages.map { if (it.id == stage.id) it.copy(note = note) else it }
                st.copy(repair = repair.copy(stages = updated))
            }
        }
    }

    // ─── Z1/Z2 damage-span (stage 2 only) ────────────────────────

    private var zAutoSaveJob: kotlinx.coroutines.Job? = null

    fun updateZ1Draft(text: String) {
        _uiState.update { it.copy(z1Draft = text) }
        scheduleZAutoSave()
    }

    fun updateZ2Draft(text: String) {
        _uiState.update { it.copy(z2Draft = text) }
        scheduleZAutoSave()
    }

    /** Debounced auto-save of Z1/Z2 to the DB while the technician types (700 ms after the last keystroke). */
    private fun scheduleZAutoSave() {
        zAutoSaveJob?.cancel()
        zAutoSaveJob = viewModelScope.launch {
            kotlinx.coroutines.delay(700)
            persistZDraft()
        }
    }

    private fun parseZ(s: String): Double? = s.trim().replace(',', '.').toDoubleOrNull()

    /** Render a stored Z value without a trailing ".0" for whole numbers. */
    private fun formatZ(v: Double): String =
        if (v == v.toLong().toDouble()) v.toLong().toString() else v.toString()

    fun persistZDraft() {
        if (_uiState.value.isReadOnly) return
        val stage = currentStage ?: return
        if (stage.stageCode != "analisis_falla") return
        val z1 = parseZ(_uiState.value.z1Draft)
        val z2 = parseZ(_uiState.value.z2Draft)
        if (z1 == stage.z1 && z2 == stage.z2) return
        viewModelScope.launch {
            repairRepository.saveStageZ(stage.id, z1, z2)
            _uiState.update { st ->
                val repair = st.repair ?: return@update st
                val updated = repair.stages.map { if (it.id == stage.id) it.copy(z1 = z1, z2 = z2) else it }
                st.copy(repair = repair.copy(stages = updated))
            }
        }
    }

    private suspend fun persistZDraftBlocking() {
        val stage = currentStage ?: return
        if (stage.stageCode != "analisis_falla") return
        val z1 = parseZ(_uiState.value.z1Draft)
        val z2 = parseZ(_uiState.value.z2Draft)
        if (z1 == stage.z1 && z2 == stage.z2) return
        repairRepository.saveStageZ(stage.id, z1, z2)
    }

    // ─── Photo capture / import ──────────────────────────────────

    /** Capture a photo with the phone camera for the current stage. */
    fun capturePhoto() {
        if (_uiState.value.isReadOnly) return  // no new photos on a completed repair
        // Offline-first: capturing/enqueuing many photos is safe (each is stored locally
        // and queued in Room). We no longer block on a pending sync queue — otherwise, with
        // no network the pending count never drains and capture stays locked after photo #1.
        val stage = currentStage ?: return
        runPhotoOp(stage) { order ->
            repairPhotoCapture.capture(
                repairId = repairId,
                repairStageId = stage.id,
                stageCode = stage.stageCode,
                captureOrder = order
            )
        }
    }

    /** Attach a single photo chosen from the device gallery for the current stage. */
    fun attachPhotoFromGallery(uri: android.net.Uri) {
        attachPhotosFromGallery(listOf(uri))
    }

    /**
     * Attach one or more photos chosen from the device gallery for the current stage.
     *
     * The URIs are imported SEQUENTIALLY (awaiting each one before the next). This is
     * required because each import reads the current stage.photoCount to compute its
     * captureOrder; running them in parallel would make every photo grab the SAME order
     * and collide. Processing one at a time lets the optimistic photoCount bump from each
     * import be visible to the next iteration. A failure on one photo does not abort the
     * rest of the batch.
     */
    fun attachPhotosFromGallery(uris: List<android.net.Uri>) {
        if (_uiState.value.isReadOnly) return
        if (uris.isEmpty()) return
        // Offline-first: no blocking on the pending sync queue (see capturePhoto()).
        viewModelScope.launch {
            for (uri in uris) {
                // Re-read the current stage each iteration so we pick up the photoCount
                // bump from the previous import (and bail if the stage changed/cleared).
                val stage = currentStage ?: break
                runPhotoOpSuspending(stage) { order ->
                    repairPhotoCapture.importFromUri(
                        uri = uri,
                        repairId = repairId,
                        repairStageId = stage.id,
                        stageCode = stage.stageCode,
                        captureOrder = order
                    )
                }
            }
        }
    }

    /**
     * Shared handler for capture/import: saves the photo locally + enqueues for
     * upload (offline-first), then optimistically bumps the local photo count.
     */
    private fun runPhotoOp(stage: RepairStage, op: suspend (order: Int) -> Result<String>) {
        viewModelScope.launch {
            runPhotoOpSuspending(stage, op)
        }
    }

    /** Suspending core of [runPhotoOp]; see that method. Awaits the op so batches can run sequentially. */
    private suspend fun runPhotoOpSuspending(stage: RepairStage, op: suspend (order: Int) -> Result<String>) {
        run {
            _uiState.update { it.copy(isCapturing = true) }
            val nextOrder = stage.photoCount + 1
            op(nextOrder).fold(
                onSuccess = { localPath ->
                    // Best-effort remote status update; local bump does not depend on it.
                    suspendRunCatching { repairRepository.updateStageStatus(stage.id, RepairStageStatus.IN_PROGRESS) }
                    _uiState.update { st ->
                        val repair = st.repair ?: return@update st.copy(isCapturing = false)
                        val updated = repair.stages.map {
                            if (it.id == stage.id)
                                it.copy(photoCount = it.photoCount + 1, status = RepairStageStatus.IN_PROGRESS)
                            else it
                        }
                        // Optimistically add a LOCAL thumbnail so it appears immediately,
                        // before the upload/sync links it remotely. Coil loads the local
                        // file path directly. Reveal the strip too (in case it was toggled off).
                        val optimistic = st.stagePhotos + RepairPhoto(
                            id = "$LOCAL_PHOTO_PREFIX${stage.id}#$nextOrder",
                            url = localPath,
                            thumbnailUrl = localPath,
                            filename = null,
                            captureOrder = nextOrder
                        )
                        val showHere = stage.id == currentStage?.id
                        st.copy(
                            isCapturing = false,
                            repair = repair.copy(stages = updated),
                            stagePhotos = if (showHere) optimistic else st.stagePhotos,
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

    fun finalizeRepair() {
        if (_uiState.value.isReadOnly) return  // already finalized
        // Offline-first: do NOT block on the pending sync queue. The RepairUploadManager
        // defers the "finalize_repair" op until every photo of this repair has synced
        // (see processItem → getUnsyncedPhotoOpsForRepair), so enqueuing the finalize
        // offline is safe — the repair is never marked completed on the server while
        // photos are still pending.
        // Ensure EVERY visible, non-locked stage has at least one photo before finalizing.
        // The locked optional header is just an indicator and doesn't require photos.
        val stagesWithoutPhoto = _uiState.value.visibleStages
            .filter { !isLockedStage(it) && it.photoCount == 0 }
        if (stagesWithoutPhoto.isNotEmpty()) {
            val labels = stagesWithoutPhoto.joinToString(", ") { it.stageLabel }
            _uiState.update {
                it.copy(error = "Faltan fotos en: $labels")
            }
            return
        }

        viewModelScope.launch {
            _uiState.update { it.copy(isFinalizing = true) }

            // Best-effort: save note + Z values and mark last stage done (don't block finalize on these)
            suspendRunCatching { persistNoteDraftBlocking() }
            suspendRunCatching { persistZDraftBlocking() }
            currentStage?.let {
                suspendRunCatching { repairRepository.updateStageStatus(it.id, RepairStageStatus.DONE) }
            }

            // Offline-first finalize: enqueue the "complete" op. It runs only after
            // every photo of this repair has synced, so the repair is never marked
            // completed on the server while photos are still pending. Works with no
            // internet — it drains automatically when connectivity returns.
            suspendRunCatching { repairUploadManager.enqueueFinalize(repairId, workOrderId) }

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

    private suspend fun persistNoteDraftBlocking() {
        val stage = currentStage ?: return
        val note = _uiState.value.noteDraft
        if (note == (stage.note ?: "")) return
        repairRepository.saveStageNote(stage.id, note)
    }

    fun clearError() = _uiState.update { it.copy(error = null) }

    private companion object {
        /** Marks an optimistic, locally-captured photo not yet uploaded/linked remotely. */
        const val LOCAL_PHOTO_PREFIX = "local:"
    }
}

data class RepairDetailUiState(
    val isLoading: Boolean = false,
    val isCapturing: Boolean = false,
    val isFinalizing: Boolean = false,
    val finalized: Boolean = false,
    val finalizedOffline: Boolean = false,
    val repair: Repair? = null,
    val currentStageIndex: Int = 0,
    val noteDraft: String = "",
    val z1Draft: String = "",
    val z2Draft: String = "",
    val pendingSync: Int = 0,
    val isSyncing: Boolean = false,
    val stagePhotos: List<RepairPhoto> = emptyList(),
    val photosLoading: Boolean = false,
    val thumbStripVisible: Boolean = true,
    val defectName: String = "",
    val defectSide: String? = null,
    val error: String? = null
) {
    /**
     * Stages shown in the list. The optional group HEADER ("lam_int") is ALWAYS shown
     * (locked when disabled, as an indicator). Its 4 sub-stages appear only when enabled.
     * Mandatory stages are always shown.
     */
    val visibleStages: List<RepairStage>
        get() = repair?.stages?.let { RepairStages.visibleOf(it) } ?: emptyList()

    /** True if a stage is the locked optional header (visible indicator, not navigable). */
    fun isLocked(st: RepairStage) = st.optional && !st.enabled
    val currentStage: RepairStage? get() = visibleStages.getOrNull(currentStageIndex)
    /** True when the current stage is the damage-analysis stage (Z1/Z2 fields shown). */
    val isDamageAnalysisStage: Boolean get() = currentStage?.stageCode == "analisis_falla"
    /** Whether the optional "Laminación interior" group is currently enabled. */
    val laminacionInteriorEnabled: Boolean
        get() = repair?.stages?.any { it.stageCode == "lam_int" && it.enabled } ?: false
    /** True while the repair is editable and the optional toggle should be shown. */
    val showLaminacionToggle: Boolean get() = !isReadOnly && repair != null
    /** Damage location = midpoint of the Z1/Z2 span, or null if either is missing/invalid. */
    val damageMidpoint: Double? get() {
        val a = z1Draft.trim().replace(',', '.').toDoubleOrNull()
        val b = z2Draft.trim().replace(',', '.').toDoubleOrNull()
        return if (a != null && b != null) (a + b) / 2 else null
    }
    val isLastStage: Boolean get() = repair != null && currentStageIndex == visibleStages.size - 1
    val isFirstStage: Boolean get() = currentStageIndex == 0
    /** True when the current stage has at least one photo (required to advance/finalize). */
    val currentStageHasPhoto: Boolean get() = (currentStage?.photoCount ?: 0) > 0
    /** Read-only mode: the repair is already completed. Review allowed, no edits. */
    val isReadOnly: Boolean get() = repair?.status == RepairStatus.COMPLETED
    /**
     * True mientras haya fotos realmente reprocesándose. Se basa en pendingSync (fotos
     * reprocesables), NO en isSyncing solo. Con reintento perpetuo toda foto pendiente/fallida
     * cuenta aquí. Si pendingSync == 0 el drenaje ya terminó, aunque el manager reporte
     * UPLOADING momentáneamente.
     */
    val syncInProgress: Boolean get() = pendingSync > 0
}
