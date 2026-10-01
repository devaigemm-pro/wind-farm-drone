package com.coreinsight.drone.ui.repair

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.FragmentRepairDetailBinding
import com.coreinsight.drone.dji.CameraXCaptureManager
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class RepairDetailFragment : Fragment() {

    private var _binding: FragmentRepairDetailBinding? = null
    private val binding get() = _binding!!
    private val viewModel: RepairDetailViewModel by viewModels()
    private lateinit var stageAdapter: StageAdapter

    // Guards the Z1/Z2 EditText watchers while we set their text programmatically.
    private var suppressZWatchers = false
    private lateinit var stagePhotoAdapter: StagePhotoAdapter
    private lateinit var stageReviewAdapter: StageAdapter
    private lateinit var captureThumbAdapter: CaptureThumbAdapter

    @Inject lateinit var cameraManager: CameraXCaptureManager

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) bindCamera() }

    // Android Photo Picker — no storage permission required, works from API 19+ via back-compat.
    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.attachPhotoFromGallery(uri) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentRepairDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onResume() {
        super.onResume()
        requireActivity().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        // Edit-mode stages live on the dark translucent side panel → white text.
        stageAdapter = StageAdapter(
            onDarkBackground = true,
            onClick = { index -> viewModel.goToStage(index) },
            // Tap the lock icon on an optional header to toggle it both ways:
            // locked → unlock (expand sub-stages), unlocked → lock (collapse them).
            onToggleLock = { stage -> viewModel.toggleOptionalGroup(stage.stageCode, !stage.enabled) }
        )
        binding.rvStages.layoutManager = LinearLayoutManager(requireContext())
        binding.rvStages.adapter = stageAdapter
        // Selection now lives in the model (StageRow.selected) so DiffUtil handles rebinds;
        // disabling change animations just keeps row updates from flickering.
        (binding.rvStages.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)
            ?.supportsChangeAnimations = false

        // Review-mode gallery: photos taken for the selected stage.
        stagePhotoAdapter = StagePhotoAdapter { photo -> showPhotoLightbox(photo) }
        binding.rvStagePhotos.layoutManager =
            androidx.recyclerview.widget.GridLayoutManager(requireContext(), 3)
        binding.rvStagePhotos.adapter = stagePhotoAdapter

        // Edit-mode thumbnail strip: photos captured for the current stage (tap to view, X to delete).
        captureThumbAdapter = CaptureThumbAdapter(
            onClick = { photo -> showPhotoLightbox(photo) },
            onDelete = { photo -> confirmDeletePhoto(photo) }
        )
        binding.rvCaptureThumbs.layoutManager = LinearLayoutManager(
            requireContext(), LinearLayoutManager.HORIZONTAL, false
        )
        binding.rvCaptureThumbs.adapter = captureThumbAdapter

        // Review-mode stages list (left column): light surface panel → dark text.
        stageReviewAdapter = StageAdapter(
            onDarkBackground = false,
            onClick = { index -> viewModel.goToStage(index) }
        )
        binding.rvStagesReview.layoutManager = LinearLayoutManager(requireContext())
        binding.rvStagesReview.adapter = stageReviewAdapter

        binding.btnCapture.setOnClickListener { viewModel.capturePhoto() }
        binding.btnGallery.setOnClickListener {
            pickMediaLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        }
        binding.btnPrev.setOnClickListener { viewModel.previousStage() }
        binding.btnNext.setOnClickListener { viewModel.nextStage() }
        binding.btnFinalizeRepair.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(
                requireContext(), R.style.App_AlertDialog_Green
            )
                .setTitle("Finalizar Reparación")
                .setMessage("Se cerrará la reparación. ¿Continuar?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Finalizar") { _, _ -> viewModel.finalizeRepair() }
                .show()
        }

        binding.btnTogglePanel.setOnClickListener { toggleSidePanel() }
        binding.btnShowPanel.setOnClickListener { toggleSidePanel() }

        // Lock/unlock optional groups by TAPPING the lock icon on the header row
        // (StageAdapter.onToggleLock) — the same tap mechanism for both directions.
        // No swipe gesture: it left translationX residue that broke the header row.

        // Z1/Z2 damage-span inputs (stage 2 only). Guard against feedback loops:
        // observeState sets the text programmatically, which would re-trigger the watcher.
        binding.etZ1.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (suppressZWatchers) return
                viewModel.updateZ1Draft(s?.toString() ?: "")
            }
        })
        binding.etZ2.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (suppressZWatchers) return
                viewModel.updateZ2Draft(s?.toString() ?: "")
            }
        })

        // Close the full-screen photo viewer (button or tapping the backdrop).
        binding.btnClosePhoto.setOnClickListener { binding.photoViewerOverlay.isVisible = false }
        binding.photoViewerOverlay.setOnClickListener { binding.photoViewerOverlay.isVisible = false }

        setupPinchToZoom()

        observeState()
    }

    /**
     * Visible stage number. The two optional groups count as one step each (4 and 5)
     * with hierarchical sub-numbers; the mandatory stages that follow continue at 6..13.
     */
    private fun stageDisplayNumber(stageCode: String?, sortOrder: Int?): String = when (stageCode) {
        "etiqueta" -> "1"
        "analisis_falla" -> "2"
        "saneado" -> "3"
        "lam_int" -> "4"
        "lam_int_vacio" -> "4.1"
        "lam_int_manta" -> "4.2"
        "lam_int_resultado" -> "4.3"
        "lam_int_ajuste" -> "4.4"
        "nucleo" -> "5"
        "nucleo_vacio" -> "5.1"
        "nucleo_manta" -> "5.2"
        "nucleo_resultado" -> "5.3"
        "nucleo_ajuste" -> "5.4"
        "laminacion" -> "6"
        "sistema_vacio" -> "7"
        "manta_termica" -> "8"
        "resultado_laminacion" -> "9"
        "ajuste_post_laminado" -> "10"
        "aplicacion_filler" -> "11"
        "ajuste_post_filler" -> "12"
        "pintura_primera_mano" -> "13"
        else -> "${sortOrder ?: ""}"
    }

    /** Show a captured stage photo full-screen in the in-layout overlay. */
    private fun showPhotoLightbox(photo: com.coreinsight.drone.domain.model.RepairPhoto) {
        binding.ivPhotoFull.load(photo.url) { crossfade(true) }
        binding.photoViewerOverlay.isVisible = true
    }

    /** Confirm before deleting a captured photo. */
    private fun confirmDeletePhoto(photo: com.coreinsight.drone.domain.model.RepairPhoto) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(
            requireContext(), R.style.App_AlertDialog_Green
        )
            .setTitle("Eliminar foto")
            .setMessage("¿Eliminar esta foto de la etapa?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ -> viewModel.deleteStagePhoto(photo) }
            .show()
    }

    private var sidePanelVisible = true

    /**
     * Bring the selected stage row into view. rvStages is wrap_content inside panelScroll
     * (nested scroll disabled), so we scroll the parent ScrollView to the row's Y position.
     * Posted so the RecyclerView has laid out its (possibly newly-revealed) rows first.
     */
    private fun scrollSelectedStageIntoView(position: Int, retry: Int = 3) {
        if (position < 0 || _binding == null) return
        binding.rvStages.post {
            if (_binding == null) return@post
            val itemView = binding.rvStages.layoutManager?.findViewByPosition(position)
            if (itemView == null) {
                // Row not laid out yet (list just changed size) — retry next frame.
                if (retry > 0) scrollSelectedStageIntoView(position, retry - 1)
                return@post
            }
            // Y of the row relative to the ScrollView content (rvStages top + item top).
            val targetY = binding.rvStages.top + itemView.top
            binding.panelScroll.smoothScrollTo(0, (targetY - 24).coerceAtLeast(0))
        }
    }

    /** Hide/show the stages panel. When hidden, a floating "show" button appears. */
    private fun toggleSidePanel() {
        sidePanelVisible = !sidePanelVisible
        binding.sidePanel.isVisible = sidePanelVisible
        // The "show" button is only useful (and reachable) when the panel is hidden.
        binding.btnShowPanel.isVisible = !sidePanelVisible
    }

    /** Pinch-to-zoom on the camera preview. */
    private fun setupPinchToZoom() {
        val scaleDetector = android.view.ScaleGestureDetector(
            requireContext(),
            object : android.view.ScaleGestureDetector.SimpleOnScaleGestureListener() {
                override fun onScale(detector: android.view.ScaleGestureDetector): Boolean {
                    cameraManager.scaleZoom(detector.scaleFactor)
                    return true
                }
            }
        )
        binding.cameraPreview.setOnTouchListener { v, event ->
            scaleDetector.onTouchEvent(event)
            if (event.action == android.view.MotionEvent.ACTION_UP) v.performClick()
            true
        }
    }

    private var cameraStarted = false

    /** Bind the camera only for editable repairs. No camera in review (read-only) mode. */
    private fun ensureCameraForEditing() {
        if (cameraStarted) return
        cameraStarted = true
        val granted = ContextCompat.checkSelfPermission(
            requireContext(), Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED
        if (granted) bindCamera() else cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun bindCamera() {
        cameraManager.bindToLifecycle(
            context = requireContext(),
            lifecycleOwner = viewLifecycleOwner,
            previewView = binding.cameraPreview,
            onError = { Snackbar.make(binding.root, "Error de cámara: ${it.message}", Snackbar.LENGTH_LONG).show() }
        )
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { st ->
                    val repair = st.repair
                    if (repair != null) {
                        val visible = st.visibleStages
                        // Selection travels WITH the list in a single submitList so DiffUtil
                        // drives every rebind — no external selectedIndex, no manual notify.
                        val rows = visible.mapIndexed { i, s ->
                            StageRow(s, i == st.currentStageIndex)
                        }
                        stageAdapter.submitList(rows) {
                            // rvStages lives inside panelScroll (wrap_content, nested scroll off),
                            // so scrolling the RecyclerView itself does nothing — scroll the
                            // parent ScrollView to bring the selected row into view instead.
                            scrollSelectedStageIntoView(st.currentStageIndex)
                        }

                        val stage = st.currentStage
                        val readOnly = st.isReadOnly
                        val titlePrefix = if (readOnly) "Revisión · " else ""
                        val stageNumber = stageDisplayNumber(stage?.stageCode, stage?.sortOrder)
                        binding.tvStageTitle.text = "$titlePrefix$stageNumber. ${stage?.stageLabel ?: ""}"
                        // Identificador del defecto (defect_identifier de la planilla web) + lado, en la MISMA línea que la etapa.
                        // Si el identificador está vacío, se omite (listOfNotNull + takeIf isNotBlank).
                        val sideCode = st.defectSide?.takeIf { it.isNotBlank() }?.uppercase()
                        val progress = "Etapa ${st.currentStageIndex + 1} de ${visible.size} · ${stage?.photoCount ?: 0} fotos"
                        val parts = listOfNotNull(
                            progress,
                            st.defectName.takeIf { it.isNotBlank() },
                            sideCode
                        )
                        binding.tvStageProgress.text = parts.joinToString(" · ")

                        // Damage-span (Z1/Z2) panel — only on stage 2, and only while editing.
                        val showDamagePanel = st.isDamageAnalysisStage && !readOnly
                        binding.damageAnalysisPanel.isVisible = showDamagePanel
                        if (showDamagePanel) {
                            // Sync EditText text without re-triggering the watchers.
                            suppressZWatchers = true
                            if (binding.etZ1.text.toString() != st.z1Draft) binding.etZ1.setText(st.z1Draft)
                            if (binding.etZ2.text.toString() != st.z2Draft) binding.etZ2.setText(st.z2Draft)
                            suppressZWatchers = false
                            val mid = st.damageMidpoint
                            binding.tvDamageLocation.text =
                                if (mid != null) "Ubicación del daño: ${if (mid == mid.toLong().toDouble()) mid.toLong().toString() else mid.toString()}"
                                else "Ubicación del daño: —"
                        }

                        // Nav buttons. In review mode, never show Finalizar.
                        binding.btnPrev.isEnabled = !st.isFirstStage
                        binding.btnNext.isVisible = !st.isLastStage
                        binding.btnFinalizeRepair.isVisible = st.isLastStage && !readOnly

                        if (readOnly) {
                            // Review mode: free navigation, no capture, no finalize
                            binding.btnNext.isEnabled = true
                        } else {
                            // Free navigation: any stage can be selected/captured in any order.
                            // Photo completeness is validated only when pressing "Finalizar".
                            // Offline-first: don't disable on the pending sync queue — only
                            // isCapturing (prevents a double-trigger during the capture itself).
                            val busy = st.isCapturing
                            binding.btnNext.isEnabled = !busy
                            binding.btnFinalizeRepair.isEnabled = !busy
                        }

                        // Show the right layout for the mode. Nothing camera-related
                        // is shown in review, so there's no black-camera flash.
                        binding.layoutReviewMode.isVisible = readOnly
                        binding.cameraPreview.isVisible = !readOnly
                        binding.sidePanel.isVisible = !readOnly
                        // Bottom bar stays visible in BOTH modes (Anterior/Siguiente).
                        binding.bottomBar.isVisible = true
                        // Capture/gallery/toggle only make sense while editing.
                        binding.btnCapture.isVisible = !readOnly
                        binding.btnGallery.isVisible = !readOnly
                        binding.btnTogglePanel.isVisible = !readOnly
                        if (readOnly) binding.btnShowPanel.isVisible = false

                        if (!readOnly) {
                            ensureCameraForEditing()
                            // Thumbnail strip of photos captured for the current stage.
                            // Hidden for locked optional headers (they don't capture photos).
                            val showStrip = stage != null && !(stage.optional && !stage.enabled) &&
                                st.stagePhotos.isNotEmpty() && st.thumbStripVisible
                            binding.tvCaptureThumbsLabel.isVisible = showStrip
                            binding.rvCaptureThumbs.isVisible = showStrip
                            captureThumbAdapter.submitList(st.stagePhotos)
                        } else {
                            binding.tvCaptureThumbsLabel.isVisible = false
                            binding.rvCaptureThumbs.isVisible = false
                            cameraManager.unbind()
                            // Review mode: stages on the left, photos on the right.
                            // In a completed repair, only stages actually done are visible.
                            val reviewRows = visible.mapIndexed { i, s ->
                                StageRow(s, i == st.currentStageIndex)
                            }
                            stageReviewAdapter.submitList(reviewRows)
                            // Always scroll the stages list to the selected one (Prev/Next).
                            binding.rvStagesReview.smoothScrollToPosition(st.currentStageIndex)
                            stagePhotoAdapter.submitList(st.stagePhotos)
                            binding.tvNoPhotos.isVisible = !st.photosLoading && st.stagePhotos.isEmpty()
                        }
                    } else {
                        // Still loading: keep everything hidden to avoid the camera flash.
                        binding.cameraPreview.isVisible = false
                        binding.bottomBar.isVisible = false
                        binding.sidePanel.isVisible = false
                        binding.layoutReviewMode.isVisible = false
                        binding.btnTogglePanel.isVisible = false
                        binding.btnShowPanel.isVisible = false
                        binding.captureProgress.isVisible = true
                    }

                    binding.captureProgress.isVisible = st.isCapturing
                    // Offline-first: capture/gallery stay enabled even with a pending sync
                    // queue (photos are stored locally + queued in Room). isCapturing still
                    // prevents a double-trigger during the capture itself. The pending count
                    // is surfaced only as info via tvSyncStatus.
                    val canCapture = !st.isCapturing && !st.finalized && !st.isReadOnly
                    binding.btnCapture.isEnabled = canCapture
                    binding.btnGallery.isEnabled = canCapture

                    // Sync indicator:
                    //  • pendingSync > 0            → "Sincronizando…" (fotos reales, no filas).
                    //  • pendingSync == 0, failedSync > 0 → alerta: no se pudieron sincronizar.
                    //  • ambos 0                    → ocultar.
                    when {
                        st.pendingSync > 0 -> {
                            binding.tvSyncStatus.isVisible = true
                            binding.tvSyncStatus.setTextColor(
                                ContextCompat.getColor(requireContext(), android.R.color.white)
                            )
                            binding.tvSyncStatus.text =
                                if (st.pendingSync == 1) "Sincronizando… 1 foto por cargar y enlazar"
                                else "Sincronizando… ${st.pendingSync} fotos por cargar y enlazar"
                        }
                        st.failedSync > 0 -> {
                            binding.tvSyncStatus.isVisible = true
                            binding.tvSyncStatus.setTextColor(
                                ContextCompat.getColor(requireContext(), android.R.color.holo_red_light)
                            )
                            binding.tvSyncStatus.text =
                                if (st.failedSync == 1) "1 foto no se pudo sincronizar. Se reintentará."
                                else "${st.failedSync} fotos no se pudieron sincronizar. Se reintentará."
                        }
                        else -> binding.tvSyncStatus.isVisible = false
                    }

                    st.error?.let {
                        Snackbar.make(binding.root, it, Snackbar.LENGTH_LONG).show()
                        viewModel.clearError()
                    }

                    if (st.finalized) {
                        val msg = if (st.finalizedOffline)
                            "Reparación finalizada. Se sincronizará al recuperar conexión."
                        else
                            "Reparación finalizada"
                        Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
                        // Give the user a moment to read the offline notice before leaving.
                        binding.root.postDelayed({
                            if (isAdded) findNavController().popBackStack()
                        }, if (st.finalizedOffline) 1800 else 600)
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        cameraManager.unbind()
        _binding = null
    }
}
