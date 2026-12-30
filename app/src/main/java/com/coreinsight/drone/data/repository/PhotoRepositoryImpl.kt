package com.coreinsight.drone.data.repository

import com.coreinsight.drone.data.remote.SupabaseRestApi
import com.coreinsight.drone.data.remote.SupabaseStorageApi
import com.coreinsight.drone.data.remote.dto.*
import com.coreinsight.drone.domain.model.*
import com.coreinsight.drone.domain.repository.PhotoRepository
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PhotoRepositoryImpl @Inject constructor(
    private val restApi: SupabaseRestApi,
    private val storageApi: SupabaseStorageApi,
) : PhotoRepository {

    override suspend fun uploadPhoto(filePath: String, storagePath: String): Result<String> {
        return try {
            val file = File(filePath)
            if (!file.exists()) {
                return Result.failure(Exception("File not found: $filePath"))
            }

            val requestBody = file.asRequestBody("image/jpeg".toMediaType())
            val response = storageApi.uploadFile(
                contentType = "image/jpeg",
                bucket = BUCKET_NAME,
                path = storagePath,
                file = requestBody
            )

            if (!response.isSuccessful) {
                val errBody = response.errorBody()?.string()
                // Only "already exists" is acceptable (upsert semantics): 409, or 400 whose
                // body says duplicate. Any other error must fail so the file is retried.
                val alreadyExists = response.code() == 409 ||
                    (response.code() == 400 && errBody != null &&
                        (errBody.contains("Duplicate", ignoreCase = true) ||
                            errBody.contains("already exists", ignoreCase = true)))
                if (alreadyExists) {
                    return Result.success("$BUCKET_NAME/$storagePath")
                }
                return Result.failure(Exception("Upload failed: ${response.code()} - $errBody"))
            }

            val key = response.body()?.Key ?: "$BUCKET_NAME/$storagePath"
            Result.success(key)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun uploadThumbnail(filePath: String, storagePath: String): Result<String> {
        return uploadPhoto(filePath, storagePath) // Same mechanism
    }

    override suspend fun registerPhoto(payload: DroneUploadPayload): Result<InspectionPhoto> {
        return try {
            val request = payload.toRegisterRequest()
            val response = restApi.registerPhoto(
                photo = request
            )

            if (!response.isSuccessful) {
                // Duplicate (unique constraint) is fine with merge-duplicates upsert.
                if (response.code() == 409) {
                    return Result.success(
                        InspectionPhoto(
                            id = "", campaignId = payload.campaignId, inspectionId = null,
                            bladeId = payload.bladeId, face = payload.face,
                            radialPosition = payload.radialPosition,
                            flightPlanOrder = payload.flightPlanOrder,
                            storagePath = "", filename = payload.filename,
                            thumbnailPath = null, widthPx = null, heightPx = null,
                            capturedAt = payload.capturedAt, uploadedAt = "",
                            analyzed = false, metadata = null
                        )
                    )
                }
                return Result.failure(Exception("Photo registration failed: ${response.code()}"))
            }

            val photo = response.body()?.firstOrNull()?.toDomain()
                ?: return Result.failure(Exception("Empty response from photo registration"))

            Result.success(photo)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun registerPhotoBatch(payloads: List<DroneUploadPayload>): Result<List<InspectionPhoto>> {
        return try {
            // Process in batches of 50 (max batch size per requirements)
            val allPhotos = mutableListOf<InspectionPhoto>()

            payloads.chunked(MAX_BATCH_SIZE).forEach { batch ->
                val requests = batch.map { it.toRegisterRequest() }
                val response = restApi.registerPhotoBatch(
                    photos = requests
                )

                if (!response.isSuccessful) {
                    return Result.failure(Exception("Batch registration failed: ${response.code()}"))
                }

                val photos = response.body()?.map { it.toDomain() } ?: emptyList()
                allPhotos.addAll(photos)
            }

            Result.success(allPhotos)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getUploadProgress(campaignId: String): Result<List<BladeUploadProgress>> {
        return try {
            val response = restApi.getCampaignUploadProgress(
                request = UploadProgressRequest(campaignIdParam = campaignId)
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to get upload progress: ${response.code()}"))
            }

            val progress = response.body()?.map { it.toDomain() } ?: emptyList()
            Result.success(progress)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getPhotoCount(campaignId: String): Result<Int> {
        return try {
            val response = restApi.getPhotoCount(
                campaignFilter = "eq.$campaignId"
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Failed to get photo count: ${response.code()}"))
            }

            // The count comes from the "content-range" header when using Prefer: count=exact
            val contentRange = response.headers()["content-range"]
            val count = contentRange?.substringAfter("/")?.toIntOrNull()
                ?: response.body()?.size
                ?: 0

            Result.success(count)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun verifyIntegrity(campaignId: String, localCount: Int): Result<Boolean> {
        return try {
            val remoteCount = getPhotoCount(campaignId).getOrElse {
                return Result.failure(it)
            }
            Result.success(remoteCount == localCount)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    // ─── Mappers ─────────────────────────────────────────────────

    private fun DroneUploadPayload.toRegisterRequest(): RegisterPhotoRequest {
        // filename already contains the order; must match the storage upload path exactly.
        val storagePath = "${campaignId}/${bladeId}/${face.value}/${filename}"
        return RegisterPhotoRequest(
            campaignId = campaignId,
            inspectionId = inspectionId,
            bladeId = bladeId,
            face = face.value,
            radialPosition = radialPosition,
            flightPlanOrder = flightPlanOrder,
            storagePath = storagePath,
            filename = filename,
            thumbnailPath = null, // Set separately after thumbnail upload
            capturedAt = capturedAt,
            metadata = metadata?.toMap()
        )
    }

    private fun PhotoMetadata.toMap(): Map<String, Any?> = mapOf(
        "gimbal_pitch" to gimbalPitch,
        "gimbal_yaw" to gimbalYaw,
        "gimbal_roll" to gimbalRoll,
        "altitude_agl" to altitudeAgl,
        "altitude_msl" to altitudeMsl,
        "distance_to_blade" to distanceToBlade,
        "rtk_accuracy_h" to rtkAccuracyH,
        "rtk_accuracy_v" to rtkAccuracyV,
        "latitude" to latitude,
        "longitude" to longitude,
        "wind_speed_ms" to windSpeedMs,
        "sharpness_score" to sharpnessScore,
        "battery_percent" to batteryPercent,
        "camera_focal_mm" to cameraFocalMm,
        "iso" to iso,
        "shutter_speed" to shutterSpeed
    )

    private fun InspectionPhotoDto.toDomain() = InspectionPhoto(
        id = id,
        campaignId = campaignId ?: "",
        inspectionId = inspectionId,
        bladeId = bladeId ?: "",
        face = BladeFace.fromValue(face ?: "leading_edge"),
        radialPosition = radialPosition ?: 0.0,
        flightPlanOrder = flightPlanOrder ?: 0,
        storagePath = storagePath ?: "",
        filename = filename ?: "",
        thumbnailPath = thumbnailPath,
        widthPx = widthPx,
        heightPx = heightPx,
        capturedAt = capturedAt,
        uploadedAt = uploadedAt ?: "",
        analyzed = analyzed ?: false,
        metadata = metadata
    )

    private fun BladeUploadProgressDto.toDomain() = BladeUploadProgress(
        bladeId = bladeId,
        bladePosition = bladePosition ?: 1,
        face = BladeFace.fromValue(face ?: "leading_edge"),
        photoCount = photoCount ?: 0,
        analyzedCount = analyzedCount ?: 0
    )

    companion object {
        private const val BUCKET_NAME = "inspection-photos"
        private const val MAX_BATCH_SIZE = 50
    }
}
