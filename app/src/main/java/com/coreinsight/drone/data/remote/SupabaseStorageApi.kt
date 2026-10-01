package com.coreinsight.drone.data.remote

import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.*

/**
 * Supabase Storage API for uploading inspection photos and thumbnails.
 */
interface SupabaseStorageApi {

    @POST("storage/v1/object/{bucket}/{path}")
    suspend fun uploadFile(
        @Header("Authorization") token: String,
        @Header("Content-Type") contentType: String,
        @Header("x-upsert") upsert: String = "true",
        @Path("bucket") bucket: String,
        @Path("path", encoded = true) path: String,
        @Body file: RequestBody
    ): Response<UploadResponse>

    @DELETE("storage/v1/object/{bucket}/{path}")
    suspend fun deleteFile(
        @Header("Authorization") token: String,
        @Path("bucket") bucket: String,
        @Path("path", encoded = true) path: String
    ): Response<Unit>
}

data class UploadResponse(
    val Key: String?
)
