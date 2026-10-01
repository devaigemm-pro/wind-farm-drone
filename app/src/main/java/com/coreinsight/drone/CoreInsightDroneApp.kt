package com.coreinsight.drone

import android.app.Application
import android.util.Log
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.coreinsight.drone.dji.DroneConnectionManager
import com.coreinsight.drone.dji.SimulatorMode
import com.coreinsight.drone.sync.RepairSyncWorker
import com.coreinsight.drone.sync.SyncPurgeOnUpgrade
import com.coreinsight.drone.sync.SyncWorker
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class CoreInsightDroneApp : Application(), Configuration.Provider {

    @Inject lateinit var workerFactory: HiltWorkerFactory
    @Inject lateinit var droneConnectionManager: DroneConnectionManager
    @Inject lateinit var syncPurgeOnUpgrade: SyncPurgeOnUpgrade

    override fun onCreate() {
        super.onCreate()

        // Enable simulator mode based on build type
        SimulatorMode.enabled = BuildConfig.SIMULATOR_MODE
        Log.i("CoreInsightDrone", "Simulator mode: ${SimulatorMode.enabled}")

        // Initialize DJI SDK only if not in simulator mode
        if (!SimulatorMode.enabled) {
            droneConnectionManager.initialize()
        } else {
            Log.i("CoreInsightDrone", "Running in SIMULATOR mode — no DJI hardware required")
        }

        // On a NEW app version, stop and clear all pending syncs (cancels both
        // workers + empties both Room queues). Runs once per versionCode.
        // Must happen BEFORE re-scheduling so the workers come back clean.
        syncPurgeOnUpgrade.purgeIfUpgraded()

        // Schedule periodic background sync (inspection + repair queues)
        SyncWorker.schedulePeriodicSync(this)
        RepairSyncWorker.schedulePeriodicSync(this)
    }

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder()
            .setWorkerFactory(workerFactory)
            .setMinimumLoggingLevel(android.util.Log.INFO)
            .build()
}
