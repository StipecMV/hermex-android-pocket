package com.uzairansar.hermex.data.transport

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.uzairansar.hermex.transport.HermesNetworkPath
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * The device's network path as `:core:hermes-transport` wants it (iOS `NWPathMonitor`, #1372).
 *
 * `ConnectivityManager`'s default-network callback is the Android half the F4 row named: Wi-Fi ↔
 * cellular handovers and reachability flips wake the open host socket, whose driver
 * ([ChatHostLiveness]) probes it instead of waiting out the 45 s silence limit.
 *
 * The flow is cold: the callback is registered when a chat's host session starts collecting and
 * unregistered when that session closes, so an app with no socket open has no callback at all.
 * Repeated identical paths are dropped here as well as by
 * [HermesNetworkPath.publishesChangeFrom], because Android reports a capabilities change for
 * every Wi-Fi band it hears.
 */
class AndroidNetworkPaths(context: Context) {

    private val connectivity: ConnectivityManager? =
        context.applicationContext.getSystemService(ConnectivityManager::class.java)

    fun paths(): Flow<HermesNetworkPath> {
        val manager = connectivity ?: return kotlinx.coroutines.flow.emptyFlow()
        return callbackFlow {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    trySend(currentPath(manager))
                }

                override fun onLost(network: Network) {
                    trySend(currentPath(manager))
                }

                override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                    trySend(currentPath(manager))
                }
            }
            manager.registerDefaultNetworkCallback(callback)
            // The first read is the path the app starts on, so an offline start is news at once.
            trySend(currentPath(manager))
            awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
        }.conflate().distinctUntilChanged()
    }

    private fun currentPath(manager: ConnectivityManager): HermesNetworkPath {
        val active = manager.activeNetwork
        val capabilities = active?.let { manager.getNetworkCapabilities(it) }
        // A path that still negotiates (an on-demand VPN) counts as satisfied: iOS does the same.
        val satisfied = capabilities != null &&
            (capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED))
        return HermesNetworkPath(satisfied = satisfied, interfaces = interfacesOf(capabilities))
    }

    /** Carriers in preference order, the order iOS reports `NWInterface.InterfaceType`s in. */
    private fun interfacesOf(capabilities: NetworkCapabilities?): List<String> {
        if (capabilities == null) return emptyList()
        return when {
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> listOf(ETHERNET)
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> listOf(WIFI)
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> listOf(CELLULAR)
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> listOf(OTHER)
            capabilities.hasTransport(NetworkCapabilities.TRANSPORT_BLUETOOTH) -> listOf(OTHER)
            else -> listOf(OTHER)
        }
    }

    private companion object {
        const val WIFI = "wifi"
        const val CELLULAR = "cellular"
        const val ETHERNET = "wiredEthernet"
        const val OTHER = "other"
    }
}
