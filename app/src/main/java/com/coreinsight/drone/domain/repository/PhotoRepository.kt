package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.*

interface PhotoRepository {
    suspend fun uploadPhoto(
        filePath: String,
        storagePath: String
    ): Result<String>

    suspend fun uploadThumbnail(
        filePath: String,
        storagePath: String
    ): Result<String>

    suspend fun registerPhoto(payload: DroneUploadPayload): Result<InspectionPhoto>

    suspend fun registerPhotoBatch(payloads: List<DroneUploadPayload>): Result<List<InspectionPhoto>>

    suspend fun getUploadProgress(campaignId: String): Result<List<BladeUploadProgress>>

    suspend fun getPhotoCount(campaignId: String): Result<Int>

    suspend fun verifyIntegrity(campaignId: String, localCount: Int): Result<Boolean>
}
