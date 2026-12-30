package com.coreinsight.drone.sync

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import com.coreinsight.drone.BuildConfig
import com.coreinsight.drone.domain.model.ConnectionState
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Monitors network connectivity state.
 * Provides real-time connection status for the UI indicator (RF-004)
 * and triggers sync when connectivity is restored (RF-062).
 */
@Singleton
class NetworkMonitor @Inject constructor(
    @ApplicationContext private val context: Context
) {

    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _connectionState = MutableStateFlow(getCurrentState())
    val connectionState: StateFlow<ConnectionState> = _connectionState.asStateFlow()

    private val _isOnline = MutableStateFlow(isCurrentlyOnline())
    val isOnline: StateFlow<Boolean> = _isOnline.asStateFlow()

    /**
     * "Usable" network: there is a validated connection AND it actually responds fast
     * enough to operate. Distinguishes "no data" (isOnline=false) from "connected but the
     * network is too weak/intermittent/behind a captive portal" (isOnline=true, isUsable=false).
     * Updated by [probeUsable]. Defaults to the current isOnline value.
     */
    private val _isUsable = MutableStateFlow(isCurrentlyOnline())
    val isUsable: StateFlow<Boolean> = _isUsable.asStateFlow()

    /** Own scope for the lightweight connectivity probe (independent of any caller lifecycle). */
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    /**
     * Lightweight, short-timeout client used ONLY for the reachability probe. Kept separate
     * from the app's OkHttpClient (20s callTimeout) so a weak network fails the probe fast
     * instead of hanging.
     */
    private val probeClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(3, TimeUnit.SECONDS)
            .readTimeout(3, TimeUnit.SECONDS)
            .callTimeout(3, TimeUnit.SECONDS)
            .build()
    }

    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * Start monitoring network changes.
     */
    fun startMonitoring() {
        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                // Don't flip online here — wait for VALIDATED via onCapabilitiesChanged.
                // (onAvailable alone caused isOnline to bounce true→false→true.)
            }

            override fun onLost(network: Network) {
                validatedNetworks.remove(network)
                recomputeOnline()
            }

            override fun onCapabilitiesChanged(
                network: Network,
                capabilities: NetworkCapabilities
            ) {
                val ok = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                    capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                if (ok) validatedNetworks.add(network) else validatedNetworks.remove(network)
                recomputeOnline()
            }
        }

        networkCallback = callback
        connectivityManager.registerNetworkCallback(request, callback)
        recomputeOnline()
    }

    /** Set of currently-validated networks; isOnline is derived from this to avoid bouncing. */
    private val validatedNetworks = mutableSetOf<Network>()

    private fun recomputeOnline() {
        val online = validatedNetworks.isNotEmpty() || isCurrentlyOnline()
        _isOnline.value = online
        if (_connectionState.value != ConnectionState.SYNCING) {
            _connectionState.value = if (online) ConnectionState.ONLINE else ConnectionState.OFFLINE
        }
        // Reachability changed → refresh the "usable" signal. If there's no validated
        // network, short-circuit isUsable to false without a network round-trip.
        if (!online) {
            _isUsable.value = false
        } else {
            scope.launch { probeUsable() }
        }
    }

    /**
     * Active reachability check: distinguishes "no data" from "connected but the network is
     * too weak/intermittent to actually operate". Hits a cheap Supabase endpoint with a short
     * timeout. Any 2xx/3xx → usable; timeout, non-success, or error → not usable.
     * Never throws: any exception is treated as "not usable".
     *
     * @return true when the network responded fast enough to operate.
     */
    suspend fun probeUsable(): Boolean {
        // No validated network → definitely not usable, skip the round-trip.
        if (!_isOnline.value) {
            _isUsable.value = false
            return false
        }
        val usable = withContext(Dispatchers.IO) {
            try {
                val request = Request.Builder()
                    .url(BuildConfig.SUPABASE_URL + "/auth/v1/health")
                    .header("apikey", BuildConfig.SUPABASE_ANON_KEY)
                    .head()
                    .build()
                probeClient.newCall(request).execute().use { response ->
                    // 2xx/3xx counts as reachable; captive portals / errors do not.
                    response.code in 200..399
                }
            } catch (e: Exception) {
                // Timeout or any network error → treat the network as unusable.
                false
            }
        }
        _isUsable.value = usable
        return usable
    }

    /**
     * Stop monitoring network changes.
     */
    fun stopMonitoring() {
        networkCallback?.let {
            connectivityManager.unregisterNetworkCallback(it)
        }
        networkCallback = null
    }

    /**
     * Set connection state to syncing (called by UploadManager during upload).
     */
    fun setSyncing() {
        if (_isOnline.value) {
            _connectionState.value = ConnectionState.SYNCING
        }
    }

    /**
     * Clear syncing state (called when upload batch completes).
     */
    fun clearSyncing() {
        _connectionState.value = if (_isOnline.value) ConnectionState.ONLINE else ConnectionState.OFFLINE
    }

    /**
     * Check current network availability.
     */
    private fun isCurrentlyOnline(): Boolean {
        val network = connectivityManager.activeNetwork ?: return false
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

    private fun getCurrentState(): ConnectionState =
        if (isCurrentlyOnline()) ConnectionState.ONLINE else ConnectionState.OFFLINE

    /**
     * Best-effort immediate connectivity check. Consulta el ConnectivityManager en el momento
     * (no el StateFlow cacheado, que puede quedar pegado tras volver de modo avión). Se usa para
     * decidir el cortocircuito offline sin falsos negativos.
     */
    fun isOnlineNow(): Boolean = _isOnline.value || isCurrentlyOnline()

    /**
     * Estimate upload bandwidth in Mbps (approximate).
     */
    fun estimateBandwidth(): Int {
        val network = connectivityManager.activeNetwork ?: return 0
        val capabilities = connectivityManager.getNetworkCapabilities(network) ?: return 0
        return capabilities.linkDownstreamBandwidthKbps / 1000
    }
}
