package com.example.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ConnectivityStatus(
    val wifiConnected: Boolean = false,
    val internetConnected: Boolean = false
)

interface NetworkStateProvider {
    val status: StateFlow<ConnectivityStatus>
}

/**
 * Observes real Android ConnectivityManager state to distinguish local Wi-Fi link
 * (used for ESP32 direct REST/WebSocket) from active internet access (used for Firebase Cloud).
 *
 * Scans all active networks rather than only `activeNetwork`, because on physical Android phones
 * connected to an offline ESP32 Wi-Fi AP while mobile data is ON, Android keeps Cellular as
 * `activeNetwork` even though Wi-Fi IS connected locally.
 */
class NetworkMonitor(context: Context) : NetworkStateProvider {

    private val connectivityManager =
        context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager

    private val _status = MutableStateFlow(readCurrentStatus())
    override val status: StateFlow<ConnectivityStatus> = _status.asStateFlow()

    private fun createCallback(): ConnectivityManager.NetworkCallback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                _status.value = readCurrentStatus()
            }

            override fun onLost(network: Network) {
                _status.value = readCurrentStatus()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                _status.value = readCurrentStatus()
            }
        }

    private val wifiCallback = createCallback()
    private val internetCallback = createCallback()
    private val defaultCallback = createCallback()

    init {
        runCatching {
            val wifiRequest = NetworkRequest.Builder()
                .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                .build()
            connectivityManager.registerNetworkCallback(wifiRequest, wifiCallback)
        }
        runCatching {
            val internetRequest = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .build()
            connectivityManager.registerNetworkCallback(internetRequest, internetCallback)
        }
        runCatching {
            connectivityManager.registerDefaultNetworkCallback(defaultCallback)
        }
    }

    @Suppress("DEPRECATION")
    private fun readCurrentStatus(): ConnectivityStatus {
        return runCatching {
            var hasWifi = false
            var hasInternet = false

            val networks = connectivityManager.allNetworks
            if (networks.isNotEmpty()) {
                for (network in networks) {
                    val caps = connectivityManager.getNetworkCapabilities(network) ?: continue
                    if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                        hasWifi = true
                    }
                    if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
                        caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                    ) {
                        hasInternet = true
                    }
                }
            } else {
                val active = connectivityManager.activeNetwork
                val caps = active?.let { connectivityManager.getNetworkCapabilities(it) }
                hasWifi = caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                hasInternet = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }

            ConnectivityStatus(
                wifiConnected = hasWifi,
                internetConnected = hasInternet
            )
        }.getOrDefault(ConnectivityStatus())
    }
}
