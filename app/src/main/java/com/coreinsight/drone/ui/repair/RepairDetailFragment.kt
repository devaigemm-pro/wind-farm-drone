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
    ) { granted -> if (granted) bindCamera() else captureCtl?.cancelCamera() }

    // Android Photo Picker — no storage permission required, works from API 19+ via back-compat.
    // PickMultipleVisualMedia (no limit) lets the technician select several photos at once.
    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia()
    ) { uris -> if (uris.isNotEmpty()) viewModel.attachPhotosFromGallery(uris) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentRepairDetailBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onResume() {
        super.onResume()
        captureCtl?.onResume()
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        captureCtl = com.coreinsight.drone.ui.common.CaptureScreenController(
            activity = requireActivity(),
            root = binding.root,
            cameraPreview = binding.cameraPreview,
            contentRow = binding.contentRow,
            sidePanel = binding.sidePanel,
            reviewLayout = binding.layoutReviewMode,
            toolBar = binding.toolBar,
            bottomBar = binding.bottomBar,
            btnGallery = binding.btnGallery,
            btnShowPanel = binding.btnShowPanel,
            overlayInfo = binding.overlayInfo,
            syncBadge = binding.syncBadge,
            tvSyncBadgeCount = binding.tvSyncBadgeCount,
            tvStageOverlay = binding.tvStageOverlay,
            btnCamera = binding.btnCamera,
            btnRotate = binding.btnRotate,
            btnCapture = binding.btnCapture,
            btnClosePanel = binding.btnTogglePanel,
            onStartCamera = { startCameraFromUser() },
            onStopCamera = { cameraManager.unbind() }
        )
        captureCtl?.applyLayout()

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
    private fun stageDisplayNumber(stageCode: String?, sortOrder: Int?, sanPedro: Boolean): String =
        com.coreinsight.drone.domain.model.RepairStages.displayNumber(stageCode, sortOrder, sanPedro)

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


    /** Last index we auto-scrolled to; guards against re-scrolling on every state emission
     *  (which fought the user's manual scroll — "the list jumps back"). */
    private var lastScrolledIndex = -1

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
        captureCtl?.togglePanel()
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

    private var captureCtl: com.coreinsight.drone.ui.common.CaptureScreenController? = null
    /** The camera is only started when the user taps the camera icon. */
    private fun startCameraFromUser() {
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
                        val sanPedro = com.coreinsight.drone.domain.model.RepairStages.isSanPedroFlow(repair.stages.map { it.stageCode })
                        // Selection travels WITH the list in a single submitList so DiffUtil
                        // drives every rebind — no external selectedIndex, no manual notify.
                        val rows = visible.mapIndexed { i, s ->
                            StageRow(s, i == st.currentStageIndex, stageDisplayNumber(s.stageCode, s.sortOrder, sanPedro))
                        }
                        val indexChanged = st.currentStageIndex != lastScrolledIndex
                        stageAdapter.submitList(rows) {
                            // Auto-scroll ONLY when the selected stage actually changed (Prev/Next
                            // or tap). Scrolling on every emission fought the user's manual scroll
                            // ("the list jumps back"). rvStages is wrap_content inside panelScroll,
                            // so we scroll the parent ScrollView to the row's Y position.
                            if (indexChanged) {
                                lastScrolledIndex = st.currentStageIndex
                                scrollSelectedStageIntoView(st.currentStageIndex)
                            }
                        }

                        val stage = st.currentStage
                        val readOnly = st.isReadOnly
                        val titlePrefix = if (readOnly) "Revisión · " else ""
                        val stageNumber = stageDisplayNumber(stage?.stageCode, stage?.sortOrder, sanPedro)
                        val stageTitleText = "$titlePrefix$stageNumber. ${stage?.stageLabel ?: ""}"
                        binding.tvStageTitle.text = stageTitleText
                        captureCtl?.setTitle(stageTitleText.removePrefix(titlePrefix))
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
                        captureCtl?.setMode(loaded = true, editable = !readOnly)
                        // Bottom bar stays visible in BOTH modes (Anterior/Siguiente).
                        binding.bottomBar.isVisible = true
                        // Capture/gallery/toggle only make sense while editing.
                        binding.btnGallery.isVisible = !readOnly

                        if (!readOnly) {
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
                                StageRow(s, i == st.currentStageIndex, stageDisplayNumber(s.stageCode, s.sortOrder, sanPedro))
                            }
                            stageReviewAdapter.submitList(reviewRows)
                            // Always scroll the stages list to the selected one (Prev/Next).
                            binding.rvStagesReview.smoothScrollToPosition(st.currentStageIndex)
                            stagePhotoAdapter.submitList(st.stagePhotos)
                            binding.tvNoPhotos.isVisible = !st.photosLoading && st.stagePhotos.isEmpty()
                        }
                    } else {
                        // Still loading: keep everything hidden to avoid the camera flash.
                        captureCtl?.setMode(loaded = false, editable = false)
                        binding.bottomBar.isVisible = false
                        binding.layoutReviewMode.isVisible = false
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

                    // Sync indicator (reintento perpetuo → no hay estado "fallidas definitivas"):
                    //  • pendingSync > 0 → "Sincronizando… N fotos por cargar y enlazar".
                    //    Toda foto pendiente/fallida se reintenta siempre, así que N baja solo
                    //    cuando suben; con mala señal se queda arriba pero el reintento es real.
                    //  • pendingSync == 0 → ocultar.
                    captureCtl?.setPendingSync(st.pendingSync)
                    if (st.pendingSync > 0) {
                        binding.tvSyncStatus.isVisible = true
                        binding.tvSyncStatus.setTextColor(
                            ContextCompat.getColor(requireContext(), android.R.color.white)
                        )
                        binding.tvSyncStatus.text =
                            if (st.pendingSync == 1) "Sincronizando… 1 foto por cargar y enlazar"
                            else "Sincronizando… ${st.pendingSync} fotos por cargar y enlazar"
                    } else {
                        binding.tvSyncStatus.isVisible = false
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

    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        captureCtl?.applyLayout()
    }
    override fun onDestroyView() {
        super.onDestroyView()
        captureCtl = null
        cameraManager.unbind()
        _binding = null
    }
}
