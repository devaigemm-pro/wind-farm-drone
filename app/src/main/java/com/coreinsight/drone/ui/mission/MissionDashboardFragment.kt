package com.coreinsight.drone.ui.mission

import android.Manifest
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
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.FragmentMissionDashboardBinding
import com.coreinsight.drone.domain.model.ConnectionState
import com.coreinsight.drone.domain.model.MissionState
import com.coreinsight.drone.sync.UploadState
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MissionDashboardFragment : Fragment() {

    private var _binding: FragmentMissionDashboardBinding? = null
    private val binding get() = _binding!!
    private val viewModel: MissionDashboardViewModel by viewModels()

    private val recentPhotoAdapter = RecentPhotoAdapter()
    private val logAdapter = LogAdapter()

    private var inspectionClosed = false

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            bindCamera()
        } else {
            Snackbar.make(
                binding.root,
                "Permiso de cámara denegado. La captura de fotos no funcionará.",
                Snackbar.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentMissionDashboardBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRecyclerViews()
        setupListeners()
        observeState()
        setupCamera()
    }

    private fun setupRecyclerViews() {
        // Últimas capturas (horizontal strip)
        binding.rvRecentPhotos.layoutManager =
            LinearLayoutManager(requireContext(), LinearLayoutManager.HORIZONTAL, false)
        binding.rvRecentPhotos.adapter = recentPhotoAdapter

        // Log de actividad (vertical, newest at top)
        binding.rvLog.layoutManager =
            LinearLayoutManager(requireContext()).apply { reverseLayout = false }
        binding.rvLog.adapter = logAdapter
    }

    private fun setupCamera() {
        if (!viewModel.isSimulatorMode) return

        // Show camera preview in simulator mode
        binding.cameraPreview.isVisible = true
        binding.tvMapPlaceholder.isVisible = false

        val granted = ContextCompat.checkSelfPermission(
            requireContext(), Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

        if (granted) {
            bindCamera()
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun bindCamera() {
        viewModel.cameraManager().bindToLifecycle(
            context = requireContext(),
            lifecycleOwner = viewLifecycleOwner,
            previewView = binding.cameraPreview,
            onReady = { /* camera ready for captures */ },
            onError = { err ->
                Snackbar.make(binding.root, "Error de cámara: ${err.message}", Snackbar.LENGTH_LONG).show()
            }
        )
    }

    private fun setupListeners() {
        binding.btnStart.setOnClickListener { viewModel.startMission() }
        binding.btnPause.setOnClickListener { viewModel.pauseMission() }
        binding.btnResume.setOnClickListener { viewModel.resumeMission() }
        binding.btnCancel.setOnClickListener { viewModel.cancelMission() }
        binding.btnRTH.setOnClickListener { viewModel.returnToHome() }
        binding.btnSync.setOnClickListener {
            findNavController().navigate(R.id.action_mission_to_sync)
        }
        binding.btnFinalize.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle("Finalizar Inspección")
                .setMessage("Se cerrará la inspección y no se podrán capturar más fotos. ¿Continuar?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Finalizar") { _, _ -> viewModel.finalizeInspection() }
                .show()
        }
        binding.btnGeneratePlan.setOnClickListener { viewModel.generateFlightPlan() }
        binding.btnConfigPlan.setOnClickListener {
            findNavController().navigate(R.id.action_mission_to_flightConfig)
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                // UI State
                launch {
                    viewModel.uiState.collect { state ->
                        // Turbine info
                        state.selectedTurbine?.let { turbine ->
                            binding.tvTurbineName.text = "${turbine.name} • ${turbine.model ?: "N/A"}"
                        }

                        // Flight plan info
                        state.flightPlan?.let { plan ->
                            binding.tvWaypoints.text =
                                "${plan.totalPhotos} waypoints • ~${plan.estimatedDurationMinutes.toInt()} min • ${String.format("%.1f", plan.estimatedDistanceM / 1000)} km"
                        }

                        // Inspection closed → block start & finalize
                        inspectionClosed = state.inspectionClosed
                        applyClosedState(state.isFinalizing)

                        // Error handling
                        state.error?.let { error ->
                            Snackbar.make(binding.root, error, Snackbar.LENGTH_LONG).show()
                            viewModel.clearError()
                        }

                        // Warning
                        state.warning?.let { warning ->
                            Snackbar.make(binding.root, warning, Snackbar.LENGTH_LONG)
                                .setBackgroundTint(requireContext().getColor(R.color.status_yellow))
                                .show()
                            viewModel.clearWarning()
                        }
                    }
                }

                // Battery
                launch {
                    viewModel.batteryPercent.collect { percent ->
                        binding.tvBattery.text = "$percent%"
                        val color = when {
                            percent > 50 -> R.color.status_green
                            percent > 25 -> R.color.status_yellow
                            else -> R.color.status_red
                        }
                        binding.tvBattery.setTextColor(requireContext().getColor(color))
                    }
                }

                // Connection
                launch {
                    viewModel.connectionState.collect { state ->
                        val (color, text) = when (state) {
                            ConnectionState.ONLINE -> R.color.status_green to "Online"
                            ConnectionState.OFFLINE -> R.color.status_red to "Offline"
                            ConnectionState.SYNCING -> R.color.status_blue to "Syncing"
                        }
                        binding.tvConnection.text = text
                        binding.viewConnectionIndicator.setBackgroundColor(requireContext().getColor(color))
                    }
                }

                // Mission State
                launch {
                    viewModel.missionState.collect { state ->
                        updateMissionControls(state)
                    }
                }

                // Mission Progress
                launch {
                    viewModel.missionProgress.collect { progress ->
                        binding.progressMission.progress = (progress * 100).toInt()
                    }
                }

                // Últimas capturas
                launch {
                    viewModel.recentPhotos.collect { photos ->
                        recentPhotoAdapter.submitList(photos)
                        binding.tvPhotoProgress.text = "${photos.size} capturas recientes"
                    }
                }

                // Log de actividad
                launch {
                    viewModel.recentLogs.collect { logs ->
                        logAdapter.submitList(logs)
                        if (logs.isNotEmpty()) {
                            binding.rvLog.scrollToPosition(0)
                        }
                    }
                }
            }
        }
    }

    private fun applyClosedState(isFinalizing: Boolean) {
        if (inspectionClosed) {
            binding.btnStart.isEnabled = false
            binding.btnFinalize.isEnabled = false
            binding.btnFinalize.text = "Inspección Cerrada"
            binding.btnGeneratePlan.isEnabled = false
        } else {
            binding.btnStart.isEnabled = true
            binding.btnFinalize.isEnabled = !isFinalizing
            binding.btnFinalize.setText(R.string.mission_finalize)
            binding.btnGeneratePlan.isEnabled = true
        }
    }

    private fun updateMissionControls(state: MissionState) {
        binding.layoutMissionProgress.isVisible = state != MissionState.IDLE

        binding.btnStart.isVisible = state == MissionState.IDLE || state == MissionState.READY
        binding.btnPause.isVisible = state == MissionState.EXECUTING
        binding.btnResume.isVisible = state == MissionState.PAUSED
        binding.btnCancel.isVisible = state == MissionState.EXECUTING || state == MissionState.PAUSED

        // Re-apply closed-state locking (mission-state observer can toggle visibility)
        applyClosedState(isFinalizing = false)

        binding.tvMissionState.text = when (state) {
            MissionState.IDLE -> "Listo"
            MissionState.UPLOADING_MISSION -> "Cargando misión…"
            MissionState.READY -> "Misión lista"
            MissionState.EXECUTING -> "En vuelo"
            MissionState.PAUSED -> "Pausado"
            MissionState.COMPLETED -> "Completado"
            MissionState.ERROR -> "Error"
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
