package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.PowerManager
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import java.net.Inet4Address
import java.util.concurrent.ConcurrentHashMap

data class WifiNetworkStatus(
    val isConnectedToWifi: Boolean = false,
    val gatewayIp: String? = null,
    val isCaptivePortal: Boolean = false
)

object WifiNetworkHelper {

    private data class TrackedWifi(
        val gatewayIp: String? = null,
        val isCaptivePortal: Boolean = false
    )

    fun parseGatewayTargets(input: String): List<String> {
        return input.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    fun normalizeGatewayIp(input: String): String {
        return parseGatewayTargets(input).joinToString(", ")
    }

    fun getGatewayIp(linkProperties: LinkProperties?): String? {
        val routes = linkProperties?.routes ?: return null
        val ipv4Gateway = routes.firstOrNull { route ->
            route.isDefaultRoute && route.gateway is Inet4Address && !route.gateway!!.isAnyLocalAddress
        }?.gateway?.hostAddress
        if (!ipv4Gateway.isNullOrBlank()) return ipv4Gateway

        return routes.firstOrNull { route ->
            route.isDefaultRoute && route.gateway != null && !route.gateway!!.isAnyLocalAddress
        }?.gateway?.hostAddress
    }

    fun isCaptivePortal(capabilities: NetworkCapabilities?): Boolean {
        return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL) == true
    }

    fun isValidated(capabilities: NetworkCapabilities?): Boolean {
        return capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true
    }

    fun isGatewayMatch(currentGatewayIp: String?, targetGatewayInput: String): Boolean {
        val targets = parseGatewayTargets(targetGatewayInput)
        if (targets.isEmpty()) return true
        if (currentGatewayIp.isNullOrBlank()) return false

        val normalizedCurrent = currentGatewayIp.trim()
        return targets.any { target ->
            if (target.endsWith(".")) {
                normalizedCurrent.startsWith(target, ignoreCase = true)
            } else {
                normalizedCurrent.equals(target, ignoreCase = true)
            }
        }
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    @Suppress("DEPRECATION")
    fun findWifiNetwork(context: Context): Network? {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null

        val candidates = linkedSetOf<Network>()
        connectivityManager.activeNetwork?.let { candidates.add(it) }
        connectivityManager.allNetworks.forEach { candidates.add(it) }

        val wifiNetworks = candidates.filter { network ->
            val caps = connectivityManager.getNetworkCapabilities(network)
            caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        if (wifiNetworks.isEmpty()) return null

        // Prefer a Wi-Fi network that already has a gateway IP or captive portal capability
        return wifiNetworks.firstOrNull { network ->
            val links = connectivityManager.getLinkProperties(network)
            getGatewayIp(links) != null
        } ?: wifiNetworks.first()
    }

    fun snapshotStatus(context: Context): WifiNetworkStatus {
        val connectivityManager = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return WifiNetworkStatus()
        val wifiNetwork = findWifiNetwork(context) ?: return WifiNetworkStatus(isConnectedToWifi = false)
        val capabilities = connectivityManager.getNetworkCapabilities(wifiNetwork)
        val linkProperties = connectivityManager.getLinkProperties(wifiNetwork)

        return WifiNetworkStatus(
            isConnectedToWifi = true,
            gatewayIp = getGatewayIp(linkProperties),
            isCaptivePortal = isCaptivePortal(capabilities)
        )
    }

    @Suppress("DEPRECATION")
    fun observeWifiState(context: Context): Flow<WifiNetworkStatus> = callbackFlow {
        val appContext = context.applicationContext
        val connectivityManager = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

        if (connectivityManager == null) {
            trySend(WifiNetworkStatus())
            awaitClose { }
            return@callbackFlow
        }

        val trackedNetworks = ConcurrentHashMap<Long, TrackedWifi>()

        fun emitBestStatus() {
            if (trackedNetworks.isEmpty()) {
                trySend(WifiNetworkStatus(isConnectedToWifi = false))
                return
            }
            val best = trackedNetworks.values.firstOrNull { it.gatewayIp != null }
                ?: trackedNetworks.values.first()
            trySend(
                WifiNetworkStatus(
                    isConnectedToWifi = true,
                    gatewayIp = best.gatewayIp,
                    isCaptivePortal = best.isCaptivePortal
                )
            )
        }

        // Seed existing Wi-Fi networks across allNetworks (even if LTE is activeNetwork)
        connectivityManager.allNetworks.forEach { network ->
            val caps = connectivityManager.getNetworkCapabilities(network)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true) {
                val links = connectivityManager.getLinkProperties(network)
                trackedNetworks[network.networkHandle] = TrackedWifi(
                    gatewayIp = getGatewayIp(links),
                    isCaptivePortal = isCaptivePortal(caps)
                )
            }
        }
        emitBestStatus()

        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val key = network.networkHandle
                val caps = connectivityManager.getNetworkCapabilities(network)
                val links = connectivityManager.getLinkProperties(network)
                trackedNetworks[key] = TrackedWifi(
                    gatewayIp = getGatewayIp(links),
                    isCaptivePortal = isCaptivePortal(caps)
                )
                emitBestStatus()
            }

            override fun onCapabilitiesChanged(network: Network, networkCapabilities: NetworkCapabilities) {
                val key = network.networkHandle
                val prev = trackedNetworks[key]
                val gateway = prev?.gatewayIp ?: getGatewayIp(connectivityManager.getLinkProperties(network))
                trackedNetworks[key] = TrackedWifi(
                    gatewayIp = gateway,
                    isCaptivePortal = isCaptivePortal(networkCapabilities)
                )
                emitBestStatus()
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                val key = network.networkHandle
                val prev = trackedNetworks[key]
                val portal = prev?.isCaptivePortal ?: isCaptivePortal(connectivityManager.getNetworkCapabilities(network))
                trackedNetworks[key] = TrackedWifi(
                    gatewayIp = getGatewayIp(linkProperties),
                    isCaptivePortal = portal
                )
                emitBestStatus()
            }

            override fun onLost(network: Network) {
                trackedNetworks.remove(network.networkHandle)
                emitBestStatus()
            }
        }

        var registered = false
        try {
            connectivityManager.registerNetworkCallback(request, callback)
            registered = true
        } catch (_: Exception) {
            trySend(snapshotStatus(appContext))
        }

        awaitClose {
            if (registered) {
                try {
                    connectivityManager.unregisterNetworkCallback(callback)
                } catch (_: Exception) {
                }
            }
            trackedNetworks.clear()
        }
    }
}
