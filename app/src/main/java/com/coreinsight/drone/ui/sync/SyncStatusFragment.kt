package com.coreinsight.drone.ui.sync

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.coreinsight.drone.databinding.FragmentSyncStatusBinding
import com.coreinsight.drone.sync.UploadManager
import com.coreinsight.drone.sync.UploadState
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import javax.inject.Inject

@AndroidEntryPoint
class SyncStatusFragment : Fragment() {

    private var _binding: FragmentSyncStatusBinding? = null
    private val binding get() = _binding!!

    @Inject lateinit var uploadManager: UploadManager

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        _binding = FragmentSyncStatusBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)

        binding.btnStartSync.setOnClickListener {
            uploadManager.startProcessing(uploadManager.currentCampaignId)
        }
        binding.btnStopSync.setOnClickListener { uploadManager.stopProcessing() }

        observeSync()
    }

    private fun observeSync() {
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    uploadManager.uploadState.collect { state ->
                        binding.tvSyncState.text = when (state) {
                            UploadState.IDLE -> "En espera"
                            UploadState.UPLOADING -> "Subiendo fotos…"
                            UploadState.WAITING_FOR_NETWORK -> "Esperando conexión…"
                            UploadState.COMPLETED -> "¡Sincronización completa!"
                            UploadState.ERROR -> "Error de sincronización"
                        }
                    }
                }

                // Photo-level progress (one register_photo op == one real photo)
                val campaignId = uploadManager.currentCampaignId ?: ""
                launch {
                    combine(
                        uploadManager.totalPhotosFlow(campaignId),
                        uploadManager.uploadedPhotosFlow(campaignId),
                        uploadManager.failedPhotosFlow(campaignId)
                    ) { total, uploaded, failed ->
                        Triple(total, uploaded, failed)
                    }.collect { (total, uploaded, failed) ->
                        val pending = (total - uploaded).coerceAtLeast(0)
                        binding.progressSync.progress =
                            if (total > 0) (uploaded * 100 / total) else 0
                        binding.tvSyncProgress.text = "$uploaded / $total fotos subidas"
                        binding.tvPendingCount.text = pending.toString()
                        binding.tvCompletedCount.text = uploaded.toString()
                        binding.tvFailedCount.text = failed.toString()
                    }
                }

                launch {
                    uploadManager.uploadSpeed.collect { bytesPerSec ->
                        val mbps = bytesPerSec.toDouble() / (1024 * 1024)
                        binding.tvSyncSpeed.text = "${String.format("%.1f", mbps)} MB/s"
                    }
                }
            }
        }
    }

    override fun onDestroyView() {
        super.onDestroyView()
        _binding = null
    }
}
