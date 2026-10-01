package com.coreinsight.drone.ui.campaigns

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.coreinsight.drone.R
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.databinding.FragmentCampaignListBinding
import com.coreinsight.drone.domain.model.Campaign
import com.coreinsight.drone.domain.model.ConnectionState
import com.coreinsight.drone.domain.model.UserRole
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class CampaignListFragment : Fragment() {

    private var _binding: FragmentCampaignListBinding? = null
    private val binding get() = _binding!!
    private val viewModel: CampaignListViewModel by viewModels()
    private lateinit var adapter: CampaignAdapter

    @Inject lateinit var tokenStorage: TokenStorage

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentCampaignListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupRecyclerView()
        setupSectionToggle()
        setupListeners()
        observeState()
    }

    private fun setupSectionToggle() {
        val role = UserRole.fromValue(tokenStorage.userRole ?: "")
        val hasBothCapabilities = role.canOperateDrone && role.canRepair
        if (!hasBothCapabilities) {
            binding.toggleSection.isVisible = false
            return
        }
        binding.toggleSection.isVisible = true
        // Set initial selection (Inspection) before registering the listener to avoid firing navigation.
        binding.toggleSection.check(R.id.btnSectionInspection)
        binding.toggleSection.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked && checkedId == R.id.btnSectionRepair) {
                val intent = android.content.Intent(
                    requireContext(),
                    com.coreinsight.drone.ui.repair.RepairActivity::class.java
                )
                startActivity(intent)
                requireActivity().finish()
            }
        }
    }

    private fun setupRecyclerView() {
        adapter = CampaignAdapter { campaign ->
            viewModel.selectCampaign(campaign)
        }
        binding.rvCampaigns.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCampaigns.adapter = adapter
    }

    private fun setupListeners() {
        binding.btnCreateCampaign.setOnClickListener {
            // Show create campaign dialog
            viewModel.loadWindFarms()
        }

        binding.btnLogout.setOnClickListener {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(
                requireContext(), R.style.App_AlertDialog_Green
            )
                .setTitle("Cerrar Sesión")
                .setMessage("¿Seguro que quieres cerrar sesión?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Cerrar Sesión") { _, _ -> viewModel.logout() }
                .show()
        }
    }

    private fun observeState() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        binding.progressBar.isVisible = state.isLoading
                        binding.tvEmpty.isVisible = !state.isLoading && state.campaigns.isEmpty()
                        binding.rvCampaigns.isVisible = state.campaigns.isNotEmpty()
                        binding.btnCreateCampaign.isVisible = state.canCreateCampaign
                        adapter.submitList(state.campaigns)
                    }
                }

                launch {
                    viewModel.connectionState.collect { state ->
                        updateConnectionIndicator(state)
                    }
                }

                launch {
                    viewModel.events.collect { event ->
                        when (event) {
                            is CampaignListEvent.NavigateToMission -> {
                                val bundle = Bundle().apply {
                                    putString("campaignId", event.campaignId)
                                    putString("windFarmId", event.windFarmId)
                                }
                                findNavController().navigate(
                                    R.id.action_campaigns_to_mission,
                                    bundle
                                )
                            }
                            is CampaignListEvent.CampaignCreated -> {
                                // Navigate or show success
                            }
                            is CampaignListEvent.NavigateToLogin -> {
                                val intent = android.content.Intent(
                                    requireContext(),
                                    com.coreinsight.drone.ui.login.LoginActivity::class.java
                                ).apply {
                                    flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                                        android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
                                }
                                startActivity(intent)
                                requireActivity().finish()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateConnectionIndicator(state: ConnectionState) {
        val (color, text) = when (state) {
            ConnectionState.ONLINE -> R.color.status_green to getString(R.string.connection_online)
            ConnectionState.OFFLINE -> R.color.status_red to getString(R.string.connection_offline)
            ConnectionState.SYNCING -> R.color.status_blue to getString(R.string.connection_syncing)
        }
        binding.viewConnectionDot.setBackgroundColor(requireContext().getColor(color))
        binding.tvConnectionState.text = text
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
