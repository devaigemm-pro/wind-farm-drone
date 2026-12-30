package com.coreinsight.drone.ui.hoist

import android.animation.ObjectAnimator
import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.animation.LinearInterpolator
import androidx.core.view.isVisible
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.fragment.findNavController
import androidx.recyclerview.widget.LinearLayoutManager
import com.coreinsight.drone.BuildConfig
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.FragmentHoistCertListBinding
import com.coreinsight.drone.ui.cleaning.CleaningActivity
import com.coreinsight.drone.ui.login.LoginActivity
import com.coreinsight.drone.ui.repair.RepairActivity
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class HoistCertListFragment : Fragment() {

    private var _binding: FragmentHoistCertListBinding? = null
    private val binding get() = _binding!!
    private val viewModel: HoistCertListViewModel by viewModels()
    private lateinit var adapter: HoistCertCampaignAdapter
    private var syncAnimator: ObjectAnimator? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentHoistCertListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = HoistCertCampaignAdapter { viewModel.openCampaign(it) }
        binding.rvCampaigns.layoutManager = LinearLayoutManager(requireContext())
        binding.rvCampaigns.adapter = adapter

        binding.btnSync.setOnClickListener { viewModel.syncNow() }

        // Back to the home screen (Campañas tiles).
        binding.btnBack.setOnClickListener { requireActivity().finish() }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { st ->
                        binding.progressBar.isVisible = st.isLoading
                        binding.tvEmpty.isVisible = !st.isLoading && st.campaigns.isEmpty()
                        adapter.submitList(st.campaigns)
                        // Sync state (same behaviour as the repair defects screen).
                        when {
                            st.isSyncing -> {
                                binding.tvSyncState.text =
                                    if (st.pendingSync > 0) "Sincronizando… ${st.pendingSync} fotos" else "Sincronizando…"
                                binding.btnSync.isEnabled = false
                                startSyncAnimation()
                            }
                            st.pendingSync > 0 -> {
                                binding.tvSyncState.text =
                                    if (st.pendingSync == 1) "1 foto por sincronizar" else "${st.pendingSync} fotos por sincronizar"
                                binding.btnSync.isEnabled = true
                                stopSyncAnimation()
                            }
                            else -> {
                                binding.tvSyncState.text = "Todo sincronizado"
                                binding.btnSync.isEnabled = false
                                stopSyncAnimation()
                            }
                        }
                        st.error?.let { Snackbar.make(binding.root, it, Snackbar.LENGTH_LONG).show() }
                    }
                }
                launch {
                    viewModel.events.collect { ev ->
                        when (ev) {
                            is HoistCertListEvent.ShowMessage ->
                                Snackbar.make(binding.root, ev.message, Snackbar.LENGTH_LONG).show()
                            is HoistCertListEvent.OpenCampaign -> {
                                val b = Bundle().apply {
                                    putString("campaignId", ev.campaignId)
                                    putString("turbineName", ev.turbineName)
                                }
                                findNavController().navigate(R.id.action_hoistList_to_detail, b)
                            }
                            is HoistCertListEvent.NavigateToLogin -> {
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

    private fun startSyncAnimation() {
        // Guard: don't restart the spin on every StateFlow emission while still syncing.
        if (syncAnimator?.isRunning == true) return
        syncAnimator = ObjectAnimator.ofFloat(binding.btnSync, View.ROTATION, 0f, 360f).apply {
            duration = 900
            repeatCount = ObjectAnimator.INFINITE
            repeatMode = ObjectAnimator.RESTART
            interpolator = LinearInterpolator()
            start()
        }
    }

    private fun stopSyncAnimation() {
        syncAnimator?.cancel()
        syncAnimator = null
        _binding?.btnSync?.rotation = 0f
    }

    override fun onResume() {
        super.onResume()
        requireActivity().requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
        viewModel.loadCampaigns()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        syncAnimator?.cancel()
        syncAnimator = null
        _binding = null
    }
}
