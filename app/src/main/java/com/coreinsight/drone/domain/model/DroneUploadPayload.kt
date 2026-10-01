package com.coreinsight.drone.domain.model

/**
 * Payload sent to Supabase for each captured photo.
 * Matches the TypeScript DroneUploadPayload interface from the web platform.
 */
data class DroneUploadPayload(
    val campaignId: String,
    val inspectionId: String? = null,
    val bladeId: String,
    val face: BladeFace,
    val radialPosition: Double,       // 0.0 (root) to 1.0 (tip)
    val flightPlanOrder: Int,         // Global sequential order within mission
    val filename: String,
    val capturedAt: String?,          // ISO 8601 timestamp
    val metadata: PhotoMetadata?
)

/**
 * Flight/capture metadata stored with each photo record.
 */
data class PhotoMetadata(
    val gimbalPitch: Double,
    val gimbalYaw: Double,
    val gimbalRoll: Double,
    val altitudeAgl: Double,          // Height above ground level (m)
    val altitudeMsl: Double,          // Height above sea level (m)
    val distanceToBlade: Double,      // Distance to target via rangefinder (m)
    val rtkAccuracyH: Double,        // Horizontal RTK accuracy (m)
    val rtkAccuracyV: Double,        // Vertical RTK accuracy (m)
    val latitude: Double,
    val longitude: Double,
    val windSpeedMs: Double,          // Estimated wind speed (m/s)
    val sharpnessScore: Double,       // 0-100
    val batteryPercent: Int,
    val cameraFocalMm: Int,
    val iso: Int,
    val shutterSpeed: String          // e.g., "1/1000"
)

/**
 * Record returned from Supabase after successful photo upload + registration.
 */
data class InspectionPhoto(
    val id: String,
    val campaignId: String,
    val inspectionId: String?,
    val bladeId: String,
    val face: BladeFace,
    val radialPosition: Double,
    val flightPlanOrder: Int,
    val storagePath: String,
    val filename: String,
    val thumbnailPath: String?,
    val widthPx: Int?,
    val heightPx: Int?,
    val capturedAt: String?,
    val uploadedAt: String,
    val analyzed: Boolean,
    val metadata: Map<String, Any?>?
)

/**
 * Upload progress per blade/face.
 */
data class BladeUploadProgress(
    val bladeId: String,
    val bladePosition: Int,   // 1=A, 2=B, 3=C
    val face: BladeFace,
    val photoCount: Int,
    val analyzedCount: Int
)
