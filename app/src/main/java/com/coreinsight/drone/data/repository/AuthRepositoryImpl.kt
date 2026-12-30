package com.coreinsight.drone.data.repository

import com.coreinsight.drone.data.local.OfflineCredentialStore
import com.coreinsight.drone.data.local.TokenStorage
import com.coreinsight.drone.data.remote.SupabaseAuthApi
import com.coreinsight.drone.data.remote.SupabaseRestApi
import com.coreinsight.drone.data.remote.dto.LoginRequest
import com.coreinsight.drone.data.remote.dto.RefreshTokenRequest
import com.coreinsight.drone.domain.model.AuthSession
import com.coreinsight.drone.domain.model.UserProfile
import com.coreinsight.drone.domain.model.UserRole
import com.coreinsight.drone.domain.repository.AuthRepository
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepositoryImpl @Inject constructor(
    private val authApi: SupabaseAuthApi,
    private val restApi: SupabaseRestApi,
    private val tokenStorage: TokenStorage,
    private val offlineCredentials: OfflineCredentialStore
) : AuthRepository {

    /**
     * Password of an OFFLINE login, kept only in memory (never persisted) so the app can
     * open a real online session as soon as signal returns, without asking again.
     */
    @Volatile private var pendingOnlineLogin: Pair<String, String>? = null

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

            // Remember who was logged in before, to tolerate a profile fetch that fails
            // only because of a weak signal.
            val previousUserId = tokenStorage.userId
            val previousRole = tokenStorage.userRole
            // Store tokens FIRST so subsequent API calls are authenticated
            tokenStorage.accessToken = authResponse.accessToken
            tokenStorage.refreshToken = authResponse.refreshToken
            tokenStorage.expiresAt = authResponse.expiresAt
            tokenStorage.userId = authResponse.user.id
            tokenStorage.userEmail = email

            // Get user profile to check role
            val profile = getProfile(authResponse.user.id)
            val userProfile = profile.getOrElse {
                // Network failure for the same user who already logged in on this device:
                // keep the new tokens and reuse the role we already validated.
                if (it is IOException && previousUserId == authResponse.user.id && previousRole != null) {
                    UserProfile(
                        id = authResponse.user.id,
                        email = email,
                        fullName = null,
                        role = UserRole.fromValue(previousRole),
                        avatarUrl = null
                    )
                } else {
                    // Clear tokens if profile fetch fails
                    tokenStorage.clear()
                    return Result.failure(Exception("Failed to get user profile: ${it.message}"))
                }
            }

            // Validate role: drone operators (inspector/admin/supervisor) or technicians
            if (!userProfile.role.canOperateDrone && !userProfile.role.canRepair) {
                tokenStorage.clear()
                return Result.failure(Exception("User role '${userProfile.role.value}' cannot access the app."))
            }

            // Store role after validation
            tokenStorage.userRole = userProfile.role.value
            // Enable future offline logins for this user on this device.
            offlineCredentials.save(email, password, authResponse.user.id, userProfile.role.value)
            pendingOnlineLogin = null

            val session = AuthSession(
                accessToken = authResponse.accessToken,
                refreshToken = authResponse.refreshToken,
                expiresAt = authResponse.expiresAt,
                user = userProfile
            )

            Result.success(session)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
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
                // Only an explicit rejection (400/401/403) means the session is dead.
                // 5xx/429 are transient: keep the session so the user stays logged in.
                if (response.code() in listOf(400, 401, 403)) tokenStorage.clear()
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
        } catch (e: IOException) {
            // Network/transport failure (weak signal, timeout, DNS). This is NOT proof
            // that the session is invalid, so PRESERVE it for offline mode.
            Result.failure(e)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            // Unexpected error during refresh: also do not destroy the session on a hunch.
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
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    override suspend fun getCurrentSession(): AuthSession? {
        if (!tokenStorage.hasValidToken()) return null

        val userId = tokenStorage.userId ?: return null
        val accessToken = tokenStorage.accessToken ?: return null
        return AuthSession(
            accessToken = accessToken,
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

    override suspend fun getOfflineSession(): AuthSession? {
        val userId = tokenStorage.userId ?: return null
        val token = tokenStorage.accessToken ?: return null
        return AuthSession(
            accessToken = token,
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

    override suspend fun loginOffline(email: String, password: String): AuthSession? {
        val id = offlineCredentials.verify(email, password) ?: return null
        // Same user with a still-stored session: just reuse it (tokens may refresh later).
        getOfflineSession()?.takeIf { it.user.id == id.userId }?.let { return it }
        // No tokens (after logout or a cleared session): enter with the verified identity and
        // open the real session when signal returns (see [completePendingOnlineLogin]).
        tokenStorage.clear()
        tokenStorage.userId = id.userId
        tokenStorage.userEmail = id.email
        tokenStorage.userRole = id.role
        pendingOnlineLogin = email to password
        return AuthSession(
            accessToken = "",
            refreshToken = "",
            expiresAt = 0,
            user = UserProfile(
                id = id.userId,
                email = id.email,
                fullName = null,
                role = UserRole.fromValue(id.role),
                avatarUrl = null
            )
        )
    }

    override suspend fun completePendingOnlineLogin() {
        val (email, password) = pendingOnlineLogin ?: return
        if (tokenStorage.accessToken != null) { pendingOnlineLogin = null; return }
        login(email, password).onFailure { e ->
            // Network still flaky → keep trying on the next connectivity change.
            if (e is IOException) return
            // Server rejected the credentials (e.g. password changed): stop retrying.
            pendingOnlineLogin = null
        }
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
            pendingOnlineLogin = null
            // The offline credential is kept on purpose: technicians must be able to log in
            // again without signal. It holds only a password hash, no session tokens.
        }
    }

    override fun isLoggedIn(): Boolean = tokenStorage.hasValidToken()
}
