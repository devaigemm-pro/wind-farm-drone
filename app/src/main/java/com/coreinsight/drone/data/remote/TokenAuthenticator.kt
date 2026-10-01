package com.coreinsight.drone.data.remote

import com.coreinsight.drone.BuildConfig
import com.coreinsight.drone.data.local.TokenStorage
import com.google.gson.Gson
import okhttp3.Authenticator
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.Route
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Provider
import javax.inject.Singleton

/**
 * Refreshes the Supabase access token when a request comes back 401.
 *
 * OkHttp calls [authenticate] on a background thread after a 401; this performs a
 * synchronous refresh (blocking is expected here), stores the new tokens, and
 * returns the original request with a fresh Authorization header so OkHttp retries it.
 *
 * Safeguards:
 *  - Retries at most once per original request (see [responseCount]) to avoid loops.
 *  - Serializes concurrent refreshes so a burst of 401s triggers a single refresh.
 *  - Uses a bare [OkHttpClient] (injected via Provider to break the DI cycle) so the
 *    refresh call itself is never intercepted by this authenticator.
 */
@Singleton
class TokenAuthenticator @Inject constructor(
    private val tokenStorage: TokenStorage,
    private val gson: Gson,
    @Named("refresh") private val refreshClient: Provider<OkHttpClient>,
) : Authenticator {

    @Synchronized
    override fun authenticate(route: Route?, response: Response): Request? {
        // Give up after a single retry to prevent infinite 401 loops.
        if (responseCount(response) >= 2) return null

        val failedToken = response.request.header("Authorization")
        val currentToken = tokenStorage.accessToken?.let { "Bearer $it" }

        // Another thread may have already refreshed while we waited on the lock.
        if (currentToken != null && currentToken != failedToken) {
            return response.request.newBuilder()
                .header("Authorization", currentToken)
                .build()
        }

        val refreshToken = tokenStorage.refreshToken ?: return null
        val newAccessToken = refresh(refreshToken) ?: run {
            // Refresh failed → session is dead; clear it so the app can route to login.
            tokenStorage.clear()
            return null
        }

        return response.request.newBuilder()
            .header("Authorization", "Bearer $newAccessToken")
            .build()
    }

    /** Blocking refresh against Supabase auth. Returns the new access token or null. */
    private fun refresh(refreshToken: String): String? {
        return try {
            val url = BuildConfig.SUPABASE_URL.trimEnd('/') +
                "/auth/v1/token?grant_type=refresh_token"
            val bodyJson = gson.toJson(mapOf("refresh_token" to refreshToken))
            val request = Request.Builder()
                .url(url)
                .addHeader("apikey", BuildConfig.SUPABASE_ANON_KEY)
                .addHeader("Content-Type", "application/json")
                .post(bodyJson.toRequestBody("application/json".toMediaType()))
                .build()

            refreshClient.get().newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val parsed = gson.fromJson(resp.body?.string(), RefreshResult::class.java)
                    ?: return null
                if (parsed.accessToken.isNullOrBlank()) return null
                tokenStorage.accessToken = parsed.accessToken
                parsed.refreshToken?.let { tokenStorage.refreshToken = it }
                parsed.expiresAt?.let { tokenStorage.expiresAt = it }
                parsed.accessToken
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun responseCount(response: Response): Int {
        var count = 1
        var prior = response.priorResponse
        while (prior != null) {
            count++
            prior = prior.priorResponse
        }
        return count
    }

    private data class RefreshResult(
        @com.google.gson.annotations.SerializedName("access_token") val accessToken: String?,
        @com.google.gson.annotations.SerializedName("refresh_token") val refreshToken: String?,
        @com.google.gson.annotations.SerializedName("expires_at") val expiresAt: Long?,
    )
}
