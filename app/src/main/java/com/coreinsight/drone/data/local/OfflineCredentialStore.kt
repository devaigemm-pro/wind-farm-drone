package com.coreinsight.drone.data.local

import android.content.Context
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import dagger.hilt.android.qualifiers.ApplicationContext
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Lets a user who already logged in ONLINE on this device log in again without network.
 *
 * Stores only a salted PBKDF2 hash of the password (never the password itself), plus the
 * identity needed to enter the app (userId, email, role). Lives in its own encrypted prefs
 * file so it survives [TokenStorage.clear] (logout / expired session). It is overwritten on
 * every successful online login, so a password change is picked up the next time there's signal.
 */
@Singleton
class OfflineCredentialStore @Inject constructor(
    @ApplicationContext context: Context
) {
    private val prefs = EncryptedSharedPreferences.create(
        context,
        "core_insight_offline_cred",
        MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
        EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
        EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
    )

    data class Identity(val userId: String, val email: String, val role: String)

    fun save(email: String, password: String, userId: String, role: String) {
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        prefs.edit()
            .putString(KEY_EMAIL, normalize(email))
            .putString(KEY_SALT, b64(salt))
            .putString(KEY_HASH, b64(PasswordHasher.hash(password, salt)))
            .putString(KEY_USER_ID, userId)
            .putString(KEY_ROLE, role)
            .apply()
    }

    /** Returns the stored identity if [email]/[password] match the last online login, else null. */
    fun verify(email: String, password: String): Identity? {
        val storedEmail = prefs.getString(KEY_EMAIL, null) ?: return null
        if (storedEmail != normalize(email)) return null
        val salt = prefs.getString(KEY_SALT, null)?.let(::unb64) ?: return null
        val hash = prefs.getString(KEY_HASH, null)?.let(::unb64) ?: return null
        if (!MessageDigest.isEqual(hash, PasswordHasher.hash(password, salt))) return null
        val userId = prefs.getString(KEY_USER_ID, null) ?: return null
        val role = prefs.getString(KEY_ROLE, null) ?: return null
        return Identity(userId, storedEmail, role)
    }

    fun hasCredential(): Boolean = prefs.getString(KEY_HASH, null) != null

    private fun normalize(email: String) = email.trim().lowercase()
    private fun b64(b: ByteArray) = Base64.getEncoder().encodeToString(b)
    private fun unb64(s: String) = Base64.getDecoder().decode(s)

    private companion object {
        const val KEY_EMAIL = "email"
        const val KEY_SALT = "salt"
        const val KEY_HASH = "hash"
        const val KEY_USER_ID = "user_id"
        const val KEY_ROLE = "role"
    }
}

/** PBKDF2-HMAC-SHA256 password hashing (pure JVM, unit-testable). */
object PasswordHasher {
    private const val ITERATIONS = 100_000
    private const val KEY_BITS = 256

    fun hash(password: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }
}
