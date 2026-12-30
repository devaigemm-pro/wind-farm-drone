package com.coreinsight.drone.ui.hoist

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import com.coreinsight.drone.databinding.ActivityHoistCertBinding
import com.coreinsight.drone.sync.NetworkMonitor
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Entry point for the hoist-certification technician workflow.
 */
@AndroidEntryPoint
class HoistCertActivity : AppCompatActivity() {

    private lateinit var binding: ActivityHoistCertBinding

    @Inject lateinit var networkMonitor: NetworkMonitor

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityHoistCertBinding.inflate(layoutInflater)
        setContentView(binding.root)
        networkMonitor.startMonitoring()
    }

    override fun onDestroy() {
        super.onDestroy()
        networkMonitor.stopMonitoring()
    }
}
