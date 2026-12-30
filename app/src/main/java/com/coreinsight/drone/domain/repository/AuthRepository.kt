package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.AuthSession
import com.coreinsight.drone.domain.model.UserProfile

interface AuthRepository {
    suspend fun login(email: String, password: String): Result<AuthSession>
    suspend fun refreshToken(): Result<AuthSession>
    suspend fun getProfile(userId: String): Result<UserProfile>
    suspend fun getCurrentSession(): AuthSession?
    suspend fun getOfflineSession(): AuthSession?
    /** Login without network for a user who already logged in online on this device. */
    suspend fun loginOffline(email: String, password: String): AuthSession?
    /** Opens the real online session for a pending offline login once there is signal. */
    suspend fun completePendingOnlineLogin()
    suspend fun logout()
    fun isLoggedIn(): Boolean
}
