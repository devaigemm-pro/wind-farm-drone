package com.coreinsight.drone.ui.flightconfig

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import com.coreinsight.drone.databinding.FragmentFlightConfigBinding
import com.coreinsight.drone.domain.model.PreferredCamera
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class FlightConfigFragment : Fragment() {

    private var _binding: FragmentFlightConfigBinding? = null
    private val binding get() = _binding!!
    private val viewModel: FlightConfigViewModel by viewModels()

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentFlightConfigBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupSliders()
        setupChips()
        observeState()

        binding.btnApplyConfig.setOnClickListener {
            findNavController().popBackStack()
        }
    }

    private fun setupSliders() {
        binding.sliderDistance.addOnChangeListener { _, value, _ ->
            viewModel.setCaptureDistance(value.toDouble())
        }
        binding.sliderOverlap.addOnChangeListener { _, value, _ ->
            viewModel.setOverlapPercent(value.toDouble())
        }
        binding.sliderSpeed.addOnChangeListener { _, value, _ ->
            viewModel.setFlightSpeed(value.toDouble())
        }
    }

    private fun setupChips() {
        binding.chipWide.setOnClickListener { viewModel.setPreferredCamera(PreferredCamera.WIDE_24MM) }
        binding.chipTele70.setOnClickListener { viewModel.setPreferredCamera(PreferredCamera.TELE_70MM) }
        binding.chipTele168.setOnClickListener { viewModel.setPreferredCamera(PreferredCamera.TELE_168MM) }

        binding.chipBladeA.setOnClickListener { viewModel.setVerticalBlade(1) }
        binding.chipBladeB.setOnClickListener { viewModel.setVerticalBlade(2) }
        binding.chipBladeC.setOnClickListener { viewModel.setVerticalBlade(3) }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    binding.tvDistanceValue.text = "${state.captureDistance} m"
                    binding.tvOverlapValue.text = "${state.overlapPercent.toInt()}%"
                    binding.tvSpeedValue.text = "${state.flightSpeed} m/s"
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
