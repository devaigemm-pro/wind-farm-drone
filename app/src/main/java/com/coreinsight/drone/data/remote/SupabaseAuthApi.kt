package com.coreinsight.drone.data.remote

import com.coreinsight.drone.data.remote.dto.*
import retrofit2.Response
import retrofit2.http.*

/**
 * Supabase Auth API endpoints.
 */
interface SupabaseAuthApi {

    @POST("auth/v1/token")
    suspend fun login(
        @Query("grant_type") grantType: String = "password",
        @Body credentials: LoginRequest
    ): Response<AuthResponse>

    @POST("auth/v1/token")
    suspend fun refreshToken(
        @Query("grant_type") grantType: String = "refresh_token",
        @Body request: RefreshTokenRequest
    ): Response<AuthResponse>

    @POST("auth/v1/logout")
    suspend fun logout(
        @Header("Authorization") token: String
    ): Response<Unit>
}
