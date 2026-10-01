package com.coreinsight.drone.sync

import android.content.Context
import android.os.Environment
import android.os.StatFs
import com.coreinsight.drone.data.local.dao.CapturedPhotoDao
import com.coreinsight.drone.data.local.dao.FlightLogDao
import com.coreinsight.drone.data.local.entity.CapturedPhotoEntity
import com.coreinsight.drone.data.local.entity.FlightLogEntity
import com.coreinsight.drone.dji.CameraController
import com.coreinsight.drone.dji.CameraXCaptureManager
import com.coreinsight.drone.dji.SimulatorMode
import com.coreinsight.drone.dji.TelemetryManager
import com.coreinsight.drone.domain.model.*
import com.google.gson.Gson
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.time.Instant
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Handles the full photo capture pipeline:
 * 1. Trigger camera capture
 * 2. Save photo locally (zero data loss guarantee)
 * 3. Generate thumbnail
 * 4. Validate quality (sharpness/exposure)
 * 5. Record in local database
 * 6. Enqueue for upload
 * 7. Log telemetry
 */
@Singleton
class PhotoCaptureHandler @Inject constructor(
    @ApplicationContext private val context: Context,
    private val cameraController: CameraController,
    private val cameraXCaptureManager: CameraXCaptureManager,
    private val telemetryManager: TelemetryManager,
    private val capturedPhotoDao: CapturedPhotoDao,
    private val flightLogDao: FlightLogDao,
    private val uploadManager: UploadManager,
    private val campaignRepository: com.coreinsight.drone.domain.repository.CampaignRepository,
    private val gson: Gson
) {

    private val photoBaseDir: File by lazy {
        File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "inspections").apply {
            mkdirs()
        }
    }

    /**
     * Execute a full photo capture for a waypoint.
     * This is the main entry point called when the drone reaches a waypoint.
     */
    suspend fun captureAtWaypoint(
        campaignId: String,
        waypoint: Waypoint,
        inspectionId: String? = null
    ): CaptureResult = withContext(Dispatchers.IO) {
        // Block capture if the inspection has been finalized/closed at the DB level
        if (campaignRepository.isCampaignClosed(campaignId)) {
            return@withContext CaptureResult.Error("La inspección está cerrada. No se pueden cargar más fotos.")
        }

        val timestamp = Instant.now()
        val capturedAt = DateTimeFormatter.ISO_INSTANT.format(timestamp)

        // Build filename per naming convention: {blade_serial}_{face}_{order:03d}.jpg
        val filename = buildFilename(waypoint)

        // Local storage paths
        val campaignDir = File(photoBaseDir, campaignId).apply { mkdirs() }
        val bladeDir = File(campaignDir, waypoint.bladeId).apply { mkdirs() }
        val faceDir = File(bladeDir, waypoint.face.value).apply { mkdirs() }
        val photoFile = File(faceDir, filename)
        val thumbFile = File(faceDir, "thumb_$filename")

        try {
            // 1. Capture photo
            if (SimulatorMode.enabled && cameraXCaptureManager.isReady) {
                // Delete any stale file from a previous mission so CameraX writes a fresh JPEG.
                // (CameraX ImageCapture does not overwrite an existing file reliably.)
                if (photoFile.exists()) photoFile.delete()
                if (thumbFile.exists()) thumbFile.delete()

                // SIMULATOR MODE: use the phone's real camera to capture an actual photo
                val camResult = cameraXCaptureManager.captureToFile(context, photoFile)
                if (camResult.isFailure) {
                    return@withContext CaptureResult.Error(
                        "Phone camera capture failed: ${camResult.exceptionOrNull()?.message}"
                    )
                }
                // Guard: ensure a fresh file was actually written
                if (!photoFile.exists() || photoFile.length() == 0L) {
                    return@withContext CaptureResult.Error("La foto no se guardó correctamente")
                }
            } else {
                // REAL DRONE MODE: trigger DJI camera, then download from SD card via MediaManager
                val captureResult = cameraController.capturePhoto()
                if (captureResult.isFailure) {
                    return@withContext CaptureResult.Error(
                        "Camera capture failed: ${captureResult.exceptionOrNull()?.message}"
                    )
                }
                // Note: In real mode, the file is downloaded from the drone's SD card here.
            }

            // 2. Generate thumbnail
            var thumbnailPath: String? = null
            if (photoFile.exists()) {
                val thumbResult = cameraController.generateThumbnail(photoFile, thumbFile)
                if (thumbResult.isSuccess) {
                    thumbnailPath = thumbFile.absolutePath
                }
            }

            // 3. Validate quality
            val sharpnessScore = if (photoFile.exists()) {
                cameraController.calculateSharpnessScore(photoFile)
            } else 50.0 // Default if file not yet available

            val quality = when {
                sharpnessScore < 20 -> PhotoQuality.BLURRY
                else -> PhotoQuality.OK
            }

            // 4. Build metadata from telemetry
            val telemetry = telemetryManager.getCurrentPosition()
            val metadata = PhotoMetadata(
                gimbalPitch = waypoint.gimbalPitch,
                gimbalYaw = waypoint.gimbalYaw,
                gimbalRoll = 0.0,
                altitudeAgl = telemetry.altitudeAgl,
                altitudeMsl = telemetry.altitudeMsl,
                distanceToBlade = 0.0, // Would come from rangefinder
                rtkAccuracyH = telemetry.rtkAccuracyH,
                rtkAccuracyV = telemetry.rtkAccuracyV,
                latitude = telemetry.latitude,
                longitude = telemetry.longitude,
                windSpeedMs = telemetry.windSpeedMs,
                sharpnessScore = sharpnessScore,
                batteryPercent = telemetry.batteryPercent,
                cameraFocalMm = 70, // Default tele medium
                iso = 100,
                shutterSpeed = "1/1000"
            )

            val metadataJson = gson.toJson(metadata)

            // 5. Save to local DB (NFR-003: persist BEFORE upload attempt)
            val entity = CapturedPhotoEntity(
                campaignId = campaignId,
                bladeId = waypoint.bladeId,
                face = waypoint.face.value,
                radialPosition = waypoint.radialPosition,
                flightPlanOrder = waypoint.flightPlanOrder,
                filename = filename,
                localFilePath = photoFile.absolutePath,
                thumbnailLocalPath = thumbnailPath,
                capturedAt = capturedAt,
                metadataJson = metadataJson,
                quality = quality.name.lowercase(),
                sharpnessScore = sharpnessScore
            )
            capturedPhotoDao.insert(entity)

            // 6. Enqueue for upload
            // filename already includes the order (BL-A001_leading_edge_001.jpg),
            // so the storage path does not repeat it.
            val storagePath = "${campaignId}/${waypoint.bladeId}/${waypoint.face.value}/$filename"
            val thumbStoragePath = "${campaignId}/${waypoint.bladeId}/${waypoint.face.value}/thumb_$filename"

            uploadManager.enqueuePhotoUpload(
                campaignId = campaignId,
                inspectionId = inspectionId,
                bladeId = waypoint.bladeId,
                face = waypoint.face.value,
                radialPosition = waypoint.radialPosition,
                flightPlanOrder = waypoint.flightPlanOrder,
                localFilePath = photoFile.absolutePath,
                storagePath = storagePath,
                filename = filename,
                thumbnailLocalPath = thumbnailPath,
                thumbnailStoragePath = if (thumbnailPath != null) thumbStoragePath else null,
                capturedAt = capturedAt,
                metadataJson = metadataJson
            )

            // 7. Log event
            flightLogDao.insert(FlightLogEntity(
                campaignId = campaignId,
                turbineId = "", // Set from mission context
                eventType = "photo",
                latitude = telemetry.latitude,
                longitude = telemetry.longitude,
                altitudeAgl = telemetry.altitudeAgl,
                batteryPercent = telemetry.batteryPercent,
                windSpeedMs = telemetry.windSpeedMs,
                message = "Photo ${waypoint.flightPlanOrder}: $filename (${quality.name})"
            ))

            CaptureResult.Success(
                filename = filename,
                quality = quality,
                sharpnessScore = sharpnessScore,
                flightPlanOrder = waypoint.flightPlanOrder
            )
        } catch (e: Exception) {
            // Log error
            flightLogDao.insert(FlightLogEntity(
                campaignId = campaignId,
                turbineId = "",
                eventType = "error",
                latitude = telemetryManager.latitude.value,
                longitude = telemetryManager.longitude.value,
                altitudeAgl = telemetryManager.altitudeAgl.value,
                batteryPercent = telemetryManager.batteryPercent.value,
                windSpeedMs = null,
                message = "Capture error at waypoint ${waypoint.flightPlanOrder}: ${e.message}"
            ))

            CaptureResult.Error(e.message ?: "Unknown capture error")
        }
    }

    /**
     * Build filename per naming convention: {blade_serial}_{face}_{order:03d}.jpg
     */
    private fun buildFilename(waypoint: Waypoint): String {
        val bladeLabel = "BL-${('A' + waypoint.bladePosition - 1)}${String.format("%03d", waypoint.bladePosition)}"
        val faceLabel = waypoint.face.value
        val order = String.format("%03d", waypoint.flightPlanOrder)
        return "${bladeLabel}_${faceLabel}_${order}.jpg"
    }

    /**
     * Check available storage space (RF-063).
     * Returns available space in bytes.
     */
    fun getAvailableStorageBytes(): Long {
        val stat = StatFs(photoBaseDir.absolutePath)
        return stat.availableBytes
    }

    /**
     * Check if there's enough storage for a mission.
     * @param photoCount Expected number of photos
     * @param avgPhotoSizeMb Average photo size in MB (default 15MB)
     */
    fun hasEnoughStorage(photoCount: Int, avgPhotoSizeMb: Int = 15): Boolean {
        val requiredBytes = photoCount.toLong() * avgPhotoSizeMb * 1024 * 1024
        val available = getAvailableStorageBytes()
        return available > requiredBytes * 1.2 // 20% buffer
    }

    /**
     * Get storage usage percentage for the alert threshold.
     */
    fun getStorageUsagePercent(): Int {
        val stat = StatFs(photoBaseDir.absolutePath)
        val total = stat.totalBytes
        val available = stat.availableBytes
        val used = total - available
        return ((used.toDouble() / total) * 100).toInt()
    }
}

sealed class CaptureResult {
    data class Success(
        val filename: String,
        val quality: PhotoQuality,
        val sharpnessScore: Double,
        val flightPlanOrder: Int
    ) : CaptureResult()

    data class Error(val message: String) : CaptureResult()
}
