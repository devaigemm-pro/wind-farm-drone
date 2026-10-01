package com.coreinsight.drone.ui.repair

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.coreinsight.drone.databinding.ActivityRepairBinding
import com.coreinsight.drone.sync.NetworkMonitor
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Entry point for the repair technician workflow.
 */
@AndroidEntryPoint
class RepairActivity : AppCompatActivity() {

    private lateinit var binding: ActivityRepairBinding

    @Inject lateinit var networkMonitor: NetworkMonitor

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRepairBinding.inflate(layoutInflater)
        setContentView(binding.root)
        networkMonitor.startMonitoring()
    }

    override fun onDestroy() {
        super.onDestroy()
        networkMonitor.stopMonitoring()
    }
}
