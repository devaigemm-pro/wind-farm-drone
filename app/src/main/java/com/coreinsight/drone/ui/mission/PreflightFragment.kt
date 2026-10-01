package com.coreinsight.drone.ui.mission

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.navigation.fragment.findNavController
import com.coreinsight.drone.databinding.FragmentPreflightBinding
import com.coreinsight.drone.domain.model.PreFlightChecklist
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class PreflightFragment : Fragment() {

    private var _binding: FragmentPreflightBinding? = null
    private val binding get() = _binding!!

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentPreflightBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        val checkboxes = listOf(
            binding.cbTurbineStopped,
            binding.cbVerticalBlade,
            binding.cbWind,
            binding.cbBattery,
            binding.cbRtk,
            binding.cbStorage
        )

        checkboxes.forEach { cb ->
            cb.setOnCheckedChangeListener { _, _ ->
                binding.btnConfirmPreflight.isEnabled = checkboxes.all { it.isChecked }
            }
        }

        binding.btnConfirmPreflight.setOnClickListener {
            findNavController().popBackStack()
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
