package com.coreinsight.drone.ui.cleaning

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
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import coil.load
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.FragmentCleaningDetailBinding
import com.coreinsight.drone.dji.CameraXCaptureManager
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class CleaningDetailFragment : Fragment() {

    private var _binding: FragmentCleaningDetailBinding? = null
    private val binding get() = _binding!!
    private val viewModel: CleaningDetailViewModel by viewModels()
    private lateinit var zoneAdapter: ZoneAdapter
    private lateinit var zoneReviewAdapter: ZoneAdapter
    private lateinit var zonePhotoReviewAdapter: CleaningPhotoAdapter
    private lateinit var captureThumbAdapter: CleaningPhotoAdapter

    @Inject lateinit var cameraManager: CameraXCaptureManager

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) bindCamera() else captureCtl?.cancelCamera() }

    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.attachPhotoFromGallery(uri) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentCleaningDetailBinding.inflate(inflater, container, false)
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

        // Edit-mode zones live on the dark translucent side panel → white text.
        zoneAdapter = ZoneAdapter(
            onDarkBackground = true,
            onClick = { index -> viewModel.goToZone(index) }
        )
        binding.rvZones.layoutManager = LinearLayoutManager(requireContext())
        binding.rvZones.adapter = zoneAdapter
        (binding.rvZones.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)
            ?.supportsChangeAnimations = false

        // Review-mode gallery.
        zonePhotoReviewAdapter = CleaningPhotoAdapter(
            onClick = { photo -> showPhotoLightbox(photo) },
            onDelete = { /* no delete in review */ }
        )
        binding.rvZonePhotos.layoutManager =
            androidx.recyclerview.widget.GridLayoutManager(requireContext(), 3)
        binding.rvZonePhotos.adapter = zonePhotoReviewAdapter

        // Edit-mode thumbnail strip.
        captureThumbAdapter = CleaningPhotoAdapter(
            onClick = { photo -> showPhotoLightbox(photo) },
            onDelete = { photo -> confirmDeletePhoto(photo) }
        )
        binding.rvCaptureThumbs.layoutManager = LinearLayoutManager(
            requireContext(), LinearLayoutManager.HORIZONTAL, false
        )
        binding.rvCaptureThumbs.adapter = captureThumbAdapter

        // Review-mode zones list (left column): light surface panel → dark text.
        zoneReviewAdapter = ZoneAdapter(
            onDarkBackground = false,
            onClick = { index -> viewModel.goToZone(index) }
        )
        binding.rvZonesReview.layoutManager = LinearLayoutManager(requireContext())
        binding.rvZonesReview.adapter = zoneReviewAdapter

        binding.btnCapture.setOnClickListener { viewModel.capturePhoto() }
        binding.btnGallery.setOnClickListener {
            pickMediaLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        }
        binding.btnPrev.setOnClickListener { viewModel.previousZone() }
        binding.btnNext.setOnClickListener { viewModel.nextZone() }
        binding.btnFinalizeCleaning.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(
                requireContext(), R.style.App_AlertDialog_Green
            )
                .setTitle("Finalizar Limpieza")
                .setMessage("Se cerrará la limpieza. ¿Continuar?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Finalizar") { _, _ -> viewModel.finalizeCleaning() }
                .show()
        }

        binding.btnTogglePanel.setOnClickListener { toggleSidePanel() }
        binding.btnShowPanel.setOnClickListener { toggleSidePanel() }

        binding.btnClosePhoto.setOnClickListener { binding.photoViewerOverlay.isVisible = false }
        binding.photoViewerOverlay.setOnClickListener { binding.photoViewerOverlay.isVisible = false }

        setupPinchToZoom()
        observeState()
    }

    private fun showPhotoLightbox(photo: com.coreinsight.drone.domain.model.CleaningPhoto) {
        binding.ivPhotoFull.load(photo.url) { crossfade(true) }
        binding.photoViewerOverlay.isVisible = true
    }

    private fun confirmDeletePhoto(photo: com.coreinsight.drone.domain.model.CleaningPhoto) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(
            requireContext(), R.style.App_AlertDialog_Green
        )
            .setTitle("Eliminar foto")
            .setMessage("¿Eliminar esta foto de la zona?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ -> viewModel.deleteZonePhoto(photo) }
            .show()
    }


    // Only auto-scroll when the SELECTED zone actually changes (navigation / tap), never on
    // every state emission — otherwise a progress/sync emit yanks the list back while the user
    // is scrolling by hand.
    private var lastScrolledIndex = -1

    private fun scrollSelectedZoneIntoView(position: Int, retry: Int = 3) {
        if (position < 0 || _binding == null) return
        binding.rvZones.post {
            if (_binding == null) return@post
            val itemView = binding.rvZones.layoutManager?.findViewByPosition(position)
            if (itemView == null) {
                if (retry > 0) scrollSelectedZoneIntoView(position, retry - 1)
                return@post
            }
            val targetY = binding.rvZones.top + itemView.top
            binding.panelScroll.smoothScrollTo(0, (targetY - 24).coerceAtLeast(0))
        }
    }

    private fun toggleSidePanel() {
        captureCtl?.togglePanel()
    }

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
                    val cleaning = st.cleaning
                    if (cleaning != null) {
                        val visible = st.visibleZones
                        val rows = visible.mapIndexed { i, z ->
                            ZoneRow(z, i == st.currentZoneIndex)
                        }
                        val indexChanged = st.currentZoneIndex != lastScrolledIndex
                        zoneAdapter.submitList(rows) {
                            if (indexChanged) {
                                lastScrolledIndex = st.currentZoneIndex
                                scrollSelectedZoneIntoView(st.currentZoneIndex)
                            }
                        }

                        val zone = st.currentZone
                        val readOnly = st.isReadOnly
                        val titlePrefix = if (readOnly) "Revisión · " else ""
                        val stageTitleText = "$titlePrefix${zone?.zoneLabel ?: ""}"
                        binding.tvZoneTitle.text = stageTitleText
                        captureCtl?.setTitle(stageTitleText.removePrefix(titlePrefix))
                        val capturableTotal = visible.count { it.capturable }
                        val capturablePos = visible.take(st.currentZoneIndex + 1).count { it.capturable }
                        val progress = "Zona $capturablePos de $capturableTotal · ${zone?.photoCount ?: 0} fotos"
                        val parts = listOfNotNull(
                            progress,
                            st.turbineName.takeIf { it.isNotBlank() }
                        )
                        binding.tvZoneProgress.text = parts.joinToString(" · ")

                        binding.btnPrev.isEnabled = !st.isFirstZone
                        binding.btnNext.isVisible = !st.isLastZone
                        binding.btnFinalizeCleaning.isVisible = st.isLastZone && !readOnly

                        if (readOnly) {
                            binding.btnNext.isEnabled = true
                        } else {
                            val busy = st.isCapturing
                            binding.btnNext.isEnabled = !busy
                            binding.btnFinalizeCleaning.isEnabled = !busy
                        }

                        binding.layoutReviewMode.isVisible = readOnly
                        captureCtl?.setMode(loaded = true, editable = !readOnly)
                        binding.bottomBar.isVisible = true
                        binding.btnGallery.isVisible = !readOnly

                        if (!readOnly) {
                            val showStrip = zone != null && zone.capturable &&
                                st.zonePhotos.isNotEmpty() && st.thumbStripVisible
                            binding.tvCaptureThumbsLabel.isVisible = showStrip
                            binding.rvCaptureThumbs.isVisible = showStrip
                            captureThumbAdapter.submitList(st.zonePhotos)
                        } else {
                            binding.tvCaptureThumbsLabel.isVisible = false
                            binding.rvCaptureThumbs.isVisible = false
                            cameraManager.unbind()
                            val reviewRows = visible.mapIndexed { i, z ->
                                ZoneRow(z, i == st.currentZoneIndex)
                            }
                            zoneReviewAdapter.submitList(reviewRows)
                            binding.rvZonesReview.smoothScrollToPosition(st.currentZoneIndex)
                            zonePhotoReviewAdapter.submitList(st.zonePhotos)
                            binding.tvNoPhotos.isVisible = !st.photosLoading && st.zonePhotos.isEmpty()
                        }
                    } else {
                        captureCtl?.setMode(loaded = false, editable = false)
                        binding.bottomBar.isVisible = false
                        binding.layoutReviewMode.isVisible = false
                        binding.captureProgress.isVisible = true
                    }

                    binding.captureProgress.isVisible = st.isCapturing
                    val canCapture = !st.isCapturing && !st.finalized && !st.isReadOnly &&
                        (st.currentZone?.capturable ?: false)
                    binding.btnCapture.isEnabled = canCapture
                    binding.btnGallery.isEnabled = canCapture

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
                            "Limpieza finalizada. Se sincronizará al recuperar conexión."
                        else
                            "Limpieza finalizada"
                        Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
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
