package com.coreinsight.drone.di

import android.content.Context
import com.coreinsight.drone.dji.*
import com.coreinsight.drone.flightplan.FlightPlanGenerator
import com.coreinsight.drone.flightplan.KmzGenerator
import com.coreinsight.drone.sync.NetworkMonitor
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {

    // TokenStorage is provided by its own @Inject @Singleton constructor; no @Provides needed.

    @Provides
    @Singleton
    fun provideNetworkMonitor(@ApplicationContext context: Context): NetworkMonitor {
        return NetworkMonitor(context)
    }

    @Provides
    @Singleton
    fun provideDroneConnectionManager(): DroneConnectionManager {
        return DroneConnectionManager()
    }

    @Provides
    @Singleton
    fun provideTelemetryManager(): TelemetryManager {
        return TelemetryManager()
    }

    @Provides
    @Singleton
    fun provideFlightController(): FlightController {
        return FlightController()
    }

    @Provides
    @Singleton
    fun provideCameraController(): CameraController {
        return CameraController()
    }

    @Provides
    @Singleton
    fun provideGimbalController(): GimbalController {
        return GimbalController()
    }

    @Provides
    @Singleton
    fun provideFlightPlanGenerator(): FlightPlanGenerator {
        return FlightPlanGenerator()
    }

    @Provides
    @Singleton
    fun provideKmzGenerator(@ApplicationContext context: Context): KmzGenerator {
        return KmzGenerator(context)
    }

    @Provides
    @Singleton
    fun provideWaypointMissionManager(kmzGenerator: KmzGenerator): WaypointMissionManager {
        return WaypointMissionManager(kmzGenerator)
    }

    @Provides
    @Singleton
    fun provideSimulatorMode(): SimulatorMode {
        return SimulatorMode()
    }

    @Provides
    @Singleton
    fun provideCameraXCaptureManager(): CameraXCaptureManager {
        return CameraXCaptureManager()
    }

    @Provides
    @Singleton
    fun provideRepairPhotoCapture(
        @ApplicationContext context: Context,
        cameraXCaptureManager: CameraXCaptureManager,
        cameraController: CameraController,
        repairUploadManager: com.coreinsight.drone.sync.RepairUploadManager
    ): com.coreinsight.drone.repair.RepairPhotoCapture {
        return com.coreinsight.drone.repair.RepairPhotoCapture(
            context, cameraXCaptureManager, cameraController, repairUploadManager
        )
    }

    @Provides
    @Singleton
    fun provideCleaningPhotoCapture(
        @ApplicationContext context: Context,
        cameraXCaptureManager: CameraXCaptureManager,
        cameraController: CameraController,
        cleaningUploadManager: com.coreinsight.drone.sync.CleaningUploadManager
    ): com.coreinsight.drone.cleaning.CleaningPhotoCapture {
        return com.coreinsight.drone.cleaning.CleaningPhotoCapture(
            context, cameraXCaptureManager, cameraController, cleaningUploadManager
        )
    }

    @Provides
    @Singleton
    fun provideHoistCertPhotoCapture(
        @ApplicationContext context: Context,
        cameraXCaptureManager: CameraXCaptureManager,
        cameraController: CameraController,
        hoistUploadManager: com.coreinsight.drone.sync.HoistCertUploadManager
    ): com.coreinsight.drone.hoist.HoistCertPhotoCapture {
        return com.coreinsight.drone.hoist.HoistCertPhotoCapture(
            context, cameraXCaptureManager, cameraController, hoistUploadManager
        )
    }
}
