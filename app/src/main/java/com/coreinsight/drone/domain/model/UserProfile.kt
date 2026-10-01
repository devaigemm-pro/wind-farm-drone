package com.coreinsight.drone.domain.model

data class UserProfile(
    val id: String,
    val email: String,
    val fullName: String?,
    val role: UserRole,
    val avatarUrl: String?
)

enum class UserRole(val value: String) {
    INSPECTOR("inspector"),
    ADMIN("admin"),
    TECHNICIAN("technician"),
    SUPERVISOR("supervisor"),
    VIEWER("viewer");

    val canOperateDrone: Boolean get() = this == INSPECTOR || this == ADMIN || this == SUPERVISOR
    val canRepair: Boolean get() = this == TECHNICIAN || this == ADMIN || this == SUPERVISOR

    companion object {
        fun fromValue(value: String): UserRole =
            entries.firstOrNull { it.value == value } ?: VIEWER
    }
}

data class AuthSession(
    val accessToken: String,
    val refreshToken: String,
    val expiresAt: Long,
    val user: UserProfile
) {
    val isExpired: Boolean get() = System.currentTimeMillis() / 1000 > expiresAt
}
