package com.example.spotifylyricsproxy.util

import android.content.Context
import android.net.ConnectivityManager
import android.net.ConnectivityManager.NetworkCallback
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/** Whether the current default network is metered (mobile data / hotspot). */
enum class MeteredState {
    /** Connection is unmetered (typical WiFi, ethernet). Online sources are okay. */
    UNMETERED,
    /** Connection is metered (mobile data, WiFi hotspot). Conserve data. */
    METERED,
    /** No active network at all. */
    NONE
}

object ConnectivityObserver {

    private fun stateFromCaps(caps: NetworkCapabilities?): MeteredState {
        if (caps == null) return MeteredState.NONE
        return if (caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)) {
            MeteredState.UNMETERED
        } else {
            MeteredState.METERED
        }
    }

    /** Synchronous snapshot of current network state. */
    fun currentState(context: Context): MeteredState {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val activeNetwork = cm.activeNetwork ?: return MeteredState.NONE
        return stateFromCaps(cm.getNetworkCapabilities(activeNetwork))
    }

    /**
     * Emits [MeteredState] whenever the default network's metered status changes.
     *
     * Uses [ConnectivityManager.registerDefaultNetworkCallback] (the official
     * recommended approach) and checks [NetworkCapabilities.NET_CAPABILITY_NOT_METERED].
     */
    fun observe(context: Context): Flow<MeteredState> = callbackFlow {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        var activeDefaultNetwork: Network? = cm.activeNetwork

        // Emit the initial state immediately
        trySend(currentState(context))

        val callback = object : NetworkCallback() {
            override fun onAvailable(network: Network) {
                activeDefaultNetwork = network
                trySend(stateFromCaps(cm.getNetworkCapabilities(network)))
            }

            override fun onLost(network: Network) {
                if (activeDefaultNetwork == null || activeDefaultNetwork == network) {
                    activeDefaultNetwork = null
                    trySend(MeteredState.NONE)
                }
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                activeDefaultNetwork = network
                trySend(stateFromCaps(caps))
            }
        }

        val registered = runCatching {
            cm.registerDefaultNetworkCallback(callback)
        }.isSuccess

        awaitClose {
            if (registered) {
                runCatching { cm.unregisterNetworkCallback(callback) }
            }
        }
    }.distinctUntilChanged()
}
