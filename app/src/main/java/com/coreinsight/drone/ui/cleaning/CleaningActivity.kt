package com.coreinsight.drone.ui.cleaning

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.coreinsight.drone.databinding.ActivityCleaningBinding
import com.coreinsight.drone.sync.NetworkMonitor
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Entry point for the cleaning technician workflow.
 */
@AndroidEntryPoint
class CleaningActivity : AppCompatActivity() {

    private lateinit var binding: ActivityCleaningBinding

    @Inject lateinit var networkMonitor: NetworkMonitor

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCleaningBinding.inflate(layoutInflater)
        setContentView(binding.root)
        networkMonitor.startMonitoring()
    }

    override fun onDestroy() {
        super.onDestroy()
        networkMonitor.stopMonitoring()
    }
}
