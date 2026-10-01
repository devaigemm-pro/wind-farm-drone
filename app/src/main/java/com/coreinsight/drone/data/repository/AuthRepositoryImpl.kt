package com.coreinsight.drone.data.repository

import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.remote.SupabaseAuthApi
import com.coreinsight.drone.data.remote.SupabaseRestApi
import com.coreinsight.drone.data.remote.dto.LoginRequest
import com.coreinsight.drone.data.remote.dto.RefreshTokenRequest
import com.coreinsight.drone.domain.model.AuthSession
import com.coreinsight.drone.domain.model.UserProfile
import com.coreinsight.drone.domain.model.UserRole
import com.coreinsight.drone.domain.repository.AuthRepository
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepositoryImpl @Inject constructor(
    private val authApi: SupabaseAuthApi,
    private val restApi: SupabaseRestApi,
    private val tokenStorage: TokenStorage
) : AuthRepository {

    override suspend fun login(email: String, password: String): Result<AuthSession> {
        return try {
            val response = authApi.login(
                credentials = LoginRequest(email, password)
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Login failed: ${response.code()} - ${response.errorBody()?.string()}"))
            }

            val authResponse = response.body()
                ?: return Result.failure(Exception("Empty auth response"))

            // Store tokens FIRST so subsequent API calls are authenticated
            tokenStorage.accessToken = authResponse.accessToken
            tokenStorage.refreshToken = authResponse.refreshToken
            tokenStorage.expiresAt = authResponse.expiresAt
            tokenStorage.userId = authResponse.user.id
            tokenStorage.userEmail = email

            // Get user profile to check role
            val profile = getProfile(authResponse.user.id)
            val userProfile = profile.getOrElse {
                // Clear tokens if profile fetch fails
                tokenStorage.clear()
                return Result.failure(Exception("Failed to get user profile: ${it.message}"))
            }

            // Validate role: drone operators (inspector/admin/supervisor) or technicians
            if (!userProfile.role.canOperateDrone && !userProfile.role.canRepair) {
                tokenStorage.clear()
                return Result.failure(Exception("User role '${userProfile.role.value}' cannot access the app."))
            }

            // Store role after validation
            tokenStorage.userRole = userProfile.role.value

            val session = AuthSession(
                accessToken = authResponse.accessToken,
                refreshToken = authResponse.refreshToken,
                expiresAt = authResponse.expiresAt,
                user = userProfile
            )

            Result.success(session)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun refreshToken(): Result<AuthSession> {
        return try {
            val currentRefreshToken = tokenStorage.refreshToken
                ?: return Result.failure(Exception("No refresh token available"))

            val response = authApi.refreshToken(
                request = RefreshTokenRequest(currentRefreshToken)
            )

            if (!response.isSuccessful) {
                // Refresh failed — clear session
                tokenStorage.clear()
                return Result.failure(Exception("Token refresh failed: ${response.code()}"))
            }

            val authResponse = response.body()
                ?: return Result.failure(Exception("Empty refresh response"))

            tokenStorage.accessToken = authResponse.accessToken
            tokenStorage.refreshToken = authResponse.refreshToken
            tokenStorage.expiresAt = authResponse.expiresAt

            val userId = tokenStorage.userId ?: authResponse.user.id
            val profile = getProfile(userId).getOrNull()

            val session = AuthSession(
                accessToken = authResponse.accessToken,
                refreshToken = authResponse.refreshToken,
                expiresAt = authResponse.expiresAt,
                user = profile ?: UserProfile(
                    id = userId,
                    email = tokenStorage.userEmail ?: "",
                    fullName = null,
                    role = UserRole.fromValue(tokenStorage.userRole ?: "viewer"),
                    avatarUrl = null
                )
            )

            Result.success(session)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getProfile(userId: String): Result<UserProfile> {
        return try {
            // Authorization is attached centrally by the OkHttp interceptor; still guard
            // that we have a session before issuing the request.
            if (tokenStorage.getBearerToken() == null) {
                return Result.failure(Exception("Not authenticated"))
            }

            val response = restApi.getProfile(
                idFilter = "eq.$userId"
            )

            if (!response.isSuccessful) {
                return Result.failure(Exception("Profile fetch failed: ${response.code()}"))
            }

            val profiles = response.body()
            val profileDto = profiles?.firstOrNull()
                ?: return Result.failure(Exception("Profile not found"))

            val userProfile = UserProfile(
                id = profileDto.id,
                email = profileDto.email ?: "",
                fullName = profileDto.fullName,
                role = UserRole.fromValue(profileDto.role ?: "viewer"),
                avatarUrl = profileDto.avatarUrl
            )

            Result.success(userProfile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getCurrentSession(): AuthSession? {
        if (!tokenStorage.hasValidToken()) return null

        val userId = tokenStorage.userId ?: return null
        return AuthSession(
            accessToken = tokenStorage.accessToken!!,
            refreshToken = tokenStorage.refreshToken ?: "",
            expiresAt = tokenStorage.expiresAt,
            user = UserProfile(
                id = userId,
                email = tokenStorage.userEmail ?: "",
                fullName = null,
                role = UserRole.fromValue(tokenStorage.userRole ?: "viewer"),
                avatarUrl = null
            )
        )
    }

    override suspend fun logout() {
        try {
            if (tokenStorage.getBearerToken() != null) {
                authApi.logout()
            }
        } catch (_: Exception) {
            // Ignore network errors during logout
        } finally {
            tokenStorage.clear()
        }
    }

    override fun isLoggedIn(): Boolean = tokenStorage.hasValidToken()
}
