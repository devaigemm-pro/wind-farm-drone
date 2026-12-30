package com.coreinsight.drone.ui.hoist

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
import com.coreinsight.drone.databinding.FragmentHoistCertDetailBinding
import com.coreinsight.drone.dji.CameraXCaptureManager
import com.coreinsight.drone.domain.model.HoistItemType
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class HoistCertDetailFragment : Fragment() {

    private var _binding: FragmentHoistCertDetailBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HoistCertDetailViewModel by viewModels()
    private lateinit var itemAdapter: HoistItemAdapter
    private lateinit var itemReviewAdapter: HoistItemAdapter
    private lateinit var itemPhotoReviewAdapter: HoistCertPhotoAdapter
    private lateinit var captureThumbAdapter: HoistCertPhotoAdapter

    // Guard so the measurement TextWatcher doesn't echo programmatic text back into the VM.
    private var suppressMeasurementWatcher = false

    @Inject lateinit var cameraManager: CameraXCaptureManager

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted -> if (granted) bindCamera() else captureCtl?.cancelCamera() }

    private val pickMediaLauncher = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri -> if (uri != null) viewModel.attachPhotoFromGallery(uri) }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentHoistCertDetailBinding.inflate(inflater, container, false)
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

        itemAdapter = HoistItemAdapter(
            onDarkBackground = true,
            onClick = { index -> viewModel.goToItem(index) }
        )
        binding.rvItems.layoutManager = LinearLayoutManager(requireContext())
        binding.rvItems.adapter = itemAdapter
        (binding.rvItems.itemAnimator as? androidx.recyclerview.widget.SimpleItemAnimator)
            ?.supportsChangeAnimations = false

        itemPhotoReviewAdapter = HoistCertPhotoAdapter(
            onClick = { photo -> showPhotoLightbox(photo) },
            onDelete = { /* no delete in review */ }
        )
        binding.rvItemPhotos.layoutManager =
            androidx.recyclerview.widget.GridLayoutManager(requireContext(), 3)
        binding.rvItemPhotos.adapter = itemPhotoReviewAdapter

        captureThumbAdapter = HoistCertPhotoAdapter(
            onClick = { photo -> showPhotoLightbox(photo) },
            onDelete = { photo -> confirmDeletePhoto(photo) }
        )
        binding.rvCaptureThumbs.layoutManager = LinearLayoutManager(
            requireContext(), LinearLayoutManager.HORIZONTAL, false
        )
        binding.rvCaptureThumbs.adapter = captureThumbAdapter

        itemReviewAdapter = HoistItemAdapter(
            onDarkBackground = false,
            onClick = { index -> viewModel.goToItem(index) }
        )
        binding.rvItemsReview.layoutManager = LinearLayoutManager(requireContext())
        binding.rvItemsReview.adapter = itemReviewAdapter

        binding.btnCapture.setOnClickListener { viewModel.capturePhoto() }
        binding.btnGallery.setOnClickListener {
            pickMediaLauncher.launch(
                androidx.activity.result.PickVisualMediaRequest(
                    ActivityResultContracts.PickVisualMedia.ImageOnly
                )
            )
        }
        binding.btnPrev.setOnClickListener { viewModel.previousItem() }
        binding.btnNext.setOnClickListener { viewModel.nextItem() }

        // CHECK toggle.
        binding.btnPass.setOnClickListener { viewModel.setCheckPassed(true) }
        binding.btnFail.setOnClickListener { viewModel.setCheckPassed(false) }

        // MEASUREMENT input (debounced auto-save in the VM).
        binding.etMeasurement.addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                if (suppressMeasurementWatcher) return
                viewModel.updateMeasurementDraft(s?.toString().orEmpty())
            }
        })

        binding.btnFinalizeHoist.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(
                requireContext(), R.style.App_AlertDialog_Green
            )
                .setTitle("Finalizar Certificación")
                .setMessage("Se cerrará la certificación de polipastos. ¿Continuar?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Finalizar") { _, _ -> viewModel.finalizeHoist() }
                .show()
        }

        binding.btnTogglePanel.setOnClickListener { toggleSidePanel() }
        binding.btnShowPanel.setOnClickListener { toggleSidePanel() }

        binding.btnClosePhoto.setOnClickListener { binding.photoViewerOverlay.isVisible = false }
        binding.photoViewerOverlay.setOnClickListener { binding.photoViewerOverlay.isVisible = false }

        setupPinchToZoom()
        observeState()
    }

    private fun showPhotoLightbox(photo: com.coreinsight.drone.domain.model.HoistCertPhoto) {
        binding.ivPhotoFull.load(photo.url) { crossfade(true) }
        binding.photoViewerOverlay.isVisible = true
    }

    private fun confirmDeletePhoto(photo: com.coreinsight.drone.domain.model.HoistCertPhoto) {
        com.google.android.material.dialog.MaterialAlertDialogBuilder(
            requireContext(), R.style.App_AlertDialog_Green
        )
            .setTitle("Eliminar foto")
            .setMessage("¿Eliminar esta foto del ítem?")
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Eliminar") { _, _ -> viewModel.deleteItemPhoto(photo) }
            .show()
    }


    // Only auto-scroll when the SELECTED item actually changes (navigation / tap), never on
    // every state emission — otherwise a progress/sync emit yanks the list back while the user
    // is scrolling by hand (same fix applied in repair/cleaning).
    private var lastScrolledIndex = -1

    private fun scrollSelectedItemIntoView(position: Int, retry: Int = 3) {
        if (position < 0 || _binding == null) return
        binding.rvItems.post {
            if (_binding == null) return@post
            val itemView = binding.rvItems.layoutManager?.findViewByPosition(position)
            if (itemView == null) {
                if (retry > 0) scrollSelectedItemIntoView(position, retry - 1)
                return@post
            }
            val targetY = binding.rvItems.top + itemView.top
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
                    val hoist = st.hoist
                    if (hoist != null) {
                        val items = st.items
                        val rows = items.mapIndexed { i, it -> HoistItemRow(it, i == st.currentItemIndex) }
                        val indexChanged = st.currentItemIndex != lastScrolledIndex
                        itemAdapter.submitList(rows) {
                            if (indexChanged) {
                                lastScrolledIndex = st.currentItemIndex
                                scrollSelectedItemIntoView(st.currentItemIndex)
                            }
                        }

                        val item = st.currentItem
                        val readOnly = st.isReadOnly
                        val titlePrefix = if (readOnly) "Revisión · " else ""
                        val stageTitleText = "$titlePrefix${item?.itemLabel ?: ""}"
                        binding.tvItemTitle.text = stageTitleText
                        captureCtl?.setTitle(stageTitleText.removePrefix(titlePrefix))
                        val capturableTotal = items.count { it.capturable }
                        val capturablePos = items.take(st.currentItemIndex + 1).count { it.capturable }
                        val progress = "Ítem $capturablePos de $capturableTotal"
                        val parts = listOfNotNull(
                            progress,
                            st.turbineName.takeIf { it.isNotBlank() }
                        )
                        binding.tvItemProgress.text = parts.joinToString(" · ")

                        binding.btnPrev.isEnabled = !st.isFirstItem
                        binding.btnNext.isVisible = !st.isLastItem
                        binding.btnFinalizeHoist.isVisible = st.isLastItem && !readOnly

                        if (readOnly) {
                            binding.btnNext.isEnabled = true
                        } else {
                            val busy = st.isCapturing
                            binding.btnNext.isEnabled = !busy
                            binding.btnFinalizeHoist.isEnabled = !busy
                        }

                        binding.layoutReviewMode.isVisible = readOnly
                        captureCtl?.setMode(loaded = true, editable = !readOnly)
                        binding.bottomBar.isVisible = true
                        binding.btnGallery.isVisible = !readOnly

                        // Type-specific panels (check toggle / measurement input).
                        bindTypePanels(item, readOnly)

                        if (!readOnly) {
                            val showStrip = item != null && item.capturable &&
                                st.itemPhotos.isNotEmpty() && st.thumbStripVisible
                            binding.tvCaptureThumbsLabel.isVisible = showStrip
                            binding.rvCaptureThumbs.isVisible = showStrip
                            captureThumbAdapter.submitList(st.itemPhotos)
                        } else {
                            binding.tvCaptureThumbsLabel.isVisible = false
                            binding.rvCaptureThumbs.isVisible = false
                            cameraManager.unbind()
                            val reviewRows = items.mapIndexed { i, it -> HoistItemRow(it, i == st.currentItemIndex) }
                            itemReviewAdapter.submitList(reviewRows)
                            binding.rvItemsReview.smoothScrollToPosition(st.currentItemIndex)
                            itemPhotoReviewAdapter.submitList(st.itemPhotos)
                            binding.tvNoPhotos.isVisible = !st.photosLoading && st.itemPhotos.isEmpty()
                        }
                    } else {
                        captureCtl?.setMode(loaded = false, editable = false)
                        binding.bottomBar.isVisible = false
                        binding.layoutReviewMode.isVisible = false
                        binding.captureProgress.isVisible = true
                    }

                    binding.captureProgress.isVisible = st.isCapturing
                    // Capturar / Cargar imagen SOLO habilitados en ítems de tipo PHOTO
                    // (check/measurement no capturan foto). Siguen visibles pero deshabilitados.
                    val canCapture = !st.isCapturing && !st.finalized && !st.isReadOnly &&
                        (st.currentItem?.itemType == HoistItemType.PHOTO)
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
                            "Certificación finalizada. Se sincronizará al recuperar conexión."
                        else
                            "Certificación finalizada"
                        Snackbar.make(binding.root, msg, Snackbar.LENGTH_LONG).show()
                        binding.root.postDelayed({
                            if (isAdded) findNavController().popBackStack()
                        }, if (st.finalizedOffline) 1800 else 600)
                    }
                }
            }
        }
    }

    /** Show the check toggle / measurement input depending on the current item's type. */
    private fun bindTypePanels(
        item: com.coreinsight.drone.domain.model.HoistCertItem?,
        readOnly: Boolean
    ) {
        if (item == null || !item.capturable) {
            binding.panelCheck.isVisible = false
            binding.panelMeasurement.isVisible = false
            return
        }
        when (item.itemType) {
            HoistItemType.CHECK -> {
                binding.panelCheck.isVisible = true
                binding.panelMeasurement.isVisible = false
                // Reflect current state on the toggle buttons.
                val passed = item.passed
                binding.btnPass.isSelected = passed == true
                binding.btnFail.isSelected = passed == false
                binding.btnPass.alpha = if (passed == true) 1f else 0.55f
                binding.btnFail.alpha = if (passed == false) 1f else 0.55f
                binding.btnPass.isEnabled = !readOnly
                binding.btnFail.isEnabled = !readOnly
            }
            HoistItemType.MEASUREMENT -> {
                binding.panelCheck.isVisible = false
                binding.panelMeasurement.isVisible = true
                binding.tvMeasurementUnit.text = item.measurementUnit?.takeIf { it.isNotBlank() } ?: ""
                binding.tvMeasurementUnit.isVisible = !item.measurementUnit.isNullOrBlank()
                // Set text without re-triggering the watcher if it already matches the draft.
                val target = viewModel.uiState.value.measurementDraft
                if (binding.etMeasurement.text?.toString() != target) {
                    suppressMeasurementWatcher = true
                    binding.etMeasurement.setText(target)
                    binding.etMeasurement.setSelection(target.length)
                    suppressMeasurementWatcher = false
                }
                binding.etMeasurement.isEnabled = !readOnly
            }
            HoistItemType.PHOTO -> {
                binding.panelCheck.isVisible = false
                binding.panelMeasurement.isVisible = false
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
