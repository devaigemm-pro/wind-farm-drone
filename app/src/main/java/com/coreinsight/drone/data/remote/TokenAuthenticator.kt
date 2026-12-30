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
import java.io.IOException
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
        return when (val result = refresh(refreshToken)) {
            is RefreshOutcome.Success ->
                response.request.newBuilder()
                    .header("Authorization", "Bearer ${result.accessToken}")
                    .build()

            // The server explicitly rejected the refresh token → the session is truly
            // dead. Clear it so the app routes to login.
            is RefreshOutcome.InvalidToken -> {
                tokenStorage.clear()
                null
            }

            // Could not reach / complete the refresh (weak signal, timeout, DNS, etc.)
            // or an unexpected error. This is NOT a proof that the session is invalid,
            // so we PRESERVE it for offline mode and just stop retrying this request.
            is RefreshOutcome.NetworkError -> null
        }
    }

    /**
     * Blocking refresh against Supabase auth. Distinguishes three outcomes so the
     * caller can preserve the session on transient/network failures and only clear
     * it when the server actually rejects the refresh token.
     */
    private fun refresh(refreshToken: String): RefreshOutcome {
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
                // Server responded but rejected the refresh token (e.g. 400/401).
                // Only 400/401/403 prove the refresh token is dead. 5xx/429 etc. are
                // transient server problems → keep the session.
                if (resp.code in REJECTED_CODES) return RefreshOutcome.InvalidToken
                if (!resp.isSuccessful) return RefreshOutcome.NetworkError
                val parsed = gson.fromJson(resp.body?.string(), RefreshResult::class.java)
                    ?: return RefreshOutcome.InvalidToken
                if (parsed.accessToken.isNullOrBlank()) return RefreshOutcome.InvalidToken
                tokenStorage.accessToken = parsed.accessToken
                parsed.refreshToken?.let { tokenStorage.refreshToken = it }
                parsed.expiresAt?.let { tokenStorage.expiresAt = it }
                RefreshOutcome.Success(parsed.accessToken)
            }
        } catch (_: IOException) {
            // Transport failure (SocketTimeoutException, UnknownHostException,
            // ConnectException, ...) → inconclusive, keep the session.
            RefreshOutcome.NetworkError
        } catch (_: Exception) {
            // Any other unexpected error: do NOT destroy the session on a hunch.
            RefreshOutcome.NetworkError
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

    private companion object {
        val REJECTED_CODES = setOf(400, 401, 403)
    }
    /** Three-state outcome of a token refresh attempt. */
    private sealed interface RefreshOutcome {
        /** Server issued a new access token. */
        data class Success(val accessToken: String) : RefreshOutcome
        /** Server responded but rejected the refresh token → session is dead. */
        data object InvalidToken : RefreshOutcome
        /** Refresh could not complete (network/transport/unexpected) → session preserved. */
        data object NetworkError : RefreshOutcome
    }

    private data class RefreshResult(
        @com.google.gson.annotations.SerializedName("access_token") val accessToken: String?,
        @com.google.gson.annotations.SerializedName("refresh_token") val refreshToken: String?,
        @com.google.gson.annotations.SerializedName("expires_at") val expiresAt: Long?,
    )
}
