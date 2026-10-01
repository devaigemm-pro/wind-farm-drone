package com.coreinsight.drone.ui.repair

import android.content.Intent
import android.content.pm.ActivityInfo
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
import com.coreinsight.drone.databinding.FragmentRepairListBinding
import com.coreinsight.drone.domain.model.UserRole
import com.coreinsight.drone.ui.login.LoginActivity
import com.coreinsight.drone.ui.main.MainActivity
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class RepairListFragment : Fragment() {

    private var _binding: FragmentRepairListBinding? = null
    private val binding get() = _binding!!
    private val viewModel: RepairListViewModel by viewModels()
    private lateinit var adapter: RepairCampaignAdapter

    @Inject lateinit var tokenStorage: TokenStorage

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentRepairListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = RepairCampaignAdapter { viewModel.openCampaign(it) }
        binding.rvCampaigns.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCampaigns.adapter = adapter

        setupSectionToggle()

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

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { st ->
                        binding.progressBar.isVisible = st.isLoading
                        binding.tvEmpty.isVisible = !st.isLoading && st.campaigns.isEmpty()
                        adapter.submitList(st.campaigns)
                        st.error?.let { Snackbar.make(binding.root, it, Snackbar.LENGTH_LONG).show() }
                    }
                }
                launch {
                    viewModel.events.collect { ev ->
                        when (ev) {
                            is RepairListEvent.OpenCampaign -> {
                                val b = Bundle().apply {
                                    putString("quoteId", ev.quoteId)
                                    putString("turbineName", ev.turbineName)
                                }
                                findNavController().navigate(R.id.action_repairList_to_campaign, b)
                            }
                            is RepairListEvent.NavigateToLogin -> {
                                startActivity(Intent(requireContext(), LoginActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                                })
                                requireActivity().finish()
                            }
                        }
                    }
                }
            }
        }
    }

    private fun setupSectionToggle() {
        val role = UserRole.fromValue(tokenStorage.userRole ?: "")
        val hasBothCapabilities = role.canOperateDrone && role.canRepair
        if (!hasBothCapabilities) {
            binding.toggleSection.isVisible = false
            return
        }
        binding.toggleSection.isVisible = true
        // Set initial selection (Repair) before registering the listener to avoid firing navigation.
        binding.toggleSection.check(R.id.btnSectionRepair)
        binding.toggleSection.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked && checkedId == R.id.btnSectionInspection) {
                startActivity(Intent(requireContext(), MainActivity::class.java))
                requireActivity().finish()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        requireActivity().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        viewModel.loadCampaigns()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
