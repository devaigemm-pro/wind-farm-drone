package com.coreinsight.drone.domain.repository

import com.coreinsight.drone.domain.model.AuthSession
import com.coreinsight.drone.domain.model.UserProfile

interface AuthRepository {
    suspend fun login(email: String, password: String): Result<AuthSession>
    suspend fun refreshToken(): Result<AuthSession>
    suspend fun getProfile(userId: String): Result<UserProfile>
    suspend fun getCurrentSession(): AuthSession?
    suspend fun logout()
    fun isLoggedIn(): Boolean
}
