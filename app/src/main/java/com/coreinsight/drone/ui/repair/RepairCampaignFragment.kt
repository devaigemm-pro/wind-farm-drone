package com.coreinsight.drone.ui.repair

import android.animation.ObjectAnimator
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
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.FragmentRepairCampaignBinding
import com.google.android.material.snackbar.Snackbar
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch

@AndroidEntryPoint
class RepairCampaignFragment : Fragment() {

    private var _binding: FragmentRepairCampaignBinding? = null
    private val binding get() = _binding!!
    private val viewModel: RepairCampaignViewModel by viewModels()
    private lateinit var adapter: DefectAdapter
    private val expandedBlades = mutableSetOf<String>()
    private var lastWorkOrders: List<com.coreinsight.drone.domain.model.RepairWorkOrder> = emptyList()
    private var syncAnimator: ObjectAnimator? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, s: Bundle?): View {
        _binding = FragmentRepairCampaignBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        binding.tvTitle.text = "Defectos — ${viewModel.turbineName}"

        adapter = DefectAdapter(
            onClick = { viewModel.openWorkOrder(it) },
            onToggleBlade = { key ->
                if (!expandedBlades.add(key)) expandedBlades.remove(key)
                adapter.submitList(groupDefectsByBlade(lastWorkOrders, expandedBlades))
            }
        )
        binding.rvDefects.layoutManager = LinearLayoutManager(requireContext())
        binding.rvDefects.adapter = adapter

        binding.btnSync.setOnClickListener { viewModel.syncNow() }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { st ->
                        binding.progressBar.isVisible = st.isLoading
                        lastWorkOrders = st.workOrders
                        adapter.submitList(groupDefectsByBlade(st.workOrders, expandedBlades))

                        // Estado de sincronización en el header.
                        when {
                            st.isSyncing -> {
                                binding.tvSyncState.isVisible = true
                                binding.tvSyncState.text = if (st.pendingSync > 0) "Sincronizando… ${st.pendingSync} fotos" else "Sincronizando…"
                                binding.btnSync.isEnabled = false
                                startSyncAnimation()
                            }
                            st.pendingSync > 0 -> {
                                binding.tvSyncState.isVisible = true
                                binding.tvSyncState.text = if (st.pendingSync == 1) "1 foto por sincronizar" else "${st.pendingSync} fotos por sincronizar"
                                binding.btnSync.isEnabled = true
                                stopSyncAnimation()
                            }
                            else -> {
                                binding.tvSyncState.isVisible = true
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
                            is RepairCampaignEvent.OpenRepair -> {
                                val b = Bundle().apply {
                                    putString("repairId", ev.repairId)
                                    putString("workOrderId", ev.workOrderId)
                                    putString("defectName", ev.defectName)
                                    putString("defectSide", ev.defectSide)
                                }
                                findNavController().navigate(R.id.action_campaign_to_repairDetail, b)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun startSyncAnimation() {
        // Guard: no reiniciar el giro en cada emisión del StateFlow mientras sigue sincronizando.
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
        viewModel.loadWorkOrders()
    }

    override fun onDestroyView() {
        super.onDestroyView()
        syncAnimator?.cancel()
        syncAnimator = null
        _binding = null
    }
}
