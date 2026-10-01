package com.coreinsight.drone.ui.main

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.navigation.NavController
import androidx.navigation.fragment.NavHostFragment
import com.coreinsight.drone.R
import com.coreinsight.drone.databinding.ActivityMainBinding
import com.coreinsight.drone.dji.DroneConnectionManager
import com.coreinsight.drone.dji.TelemetryManager
import com.coreinsight.drone.sync.NetworkMonitor
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var navController: NavController

    @Inject lateinit var droneConnection: DroneConnectionManager
    @Inject lateinit var telemetryManager: TelemetryManager
    @Inject lateinit var networkMonitor: NetworkMonitor

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setupNavigation()
        startServices()
    }

    private fun setupNavigation() {
        val navHostFragment = supportFragmentManager
            .findFragmentById(R.id.nav_host_fragment) as NavHostFragment
        navController = navHostFragment.navController
    }

    private fun startServices() {
        networkMonitor.startMonitoring()
        telemetryManager.startListening()
    }

    override fun onDestroy() {
        super.onDestroy()
        networkMonitor.stopMonitoring()
        telemetryManager.stopListening()
    }

    override fun onSupportNavigateUp(): Boolean {
        return navController.navigateUp() || super.onSupportNavigateUp()
    }
}
