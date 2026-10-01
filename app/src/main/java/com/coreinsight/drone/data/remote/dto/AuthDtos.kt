package com.coreinsight.drone.data.remote.dto

import com.google.gson.annotations.SerializedName

data class LoginRequest(
    val email: String,
    val password: String
)

data class RefreshTokenRequest(
    @SerializedName("refresh_token")
    val refreshToken: String
)

data class AuthResponse(
    @SerializedName("access_token")
    val accessToken: String,
    @SerializedName("refresh_token")
    val refreshToken: String,
    @SerializedName("expires_in")
    val expiresIn: Long,
    @SerializedName("expires_at")
    val expiresAt: Long,
    @SerializedName("token_type")
    val tokenType: String,
    val user: AuthUserDto
)

data class AuthUserDto(
    val id: String,
    val email: String?,
    @SerializedName("user_metadata")
    val userMetadata: Map<String, Any?>?
)
