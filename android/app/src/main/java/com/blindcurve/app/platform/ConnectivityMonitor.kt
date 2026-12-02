package com.blindcurve.app.platform

import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.blindcurve.app.domain.InternetStatus
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

fun ConnectivityManager.internetStatus(): Flow<InternetStatus> = callbackFlow {
    fun publish() {
        val status = try {
            val capabilities = activeNetwork?.let(::getNetworkCapabilities)
            if (capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) == true) {
                InternetStatus.ONLINE
            } else {
                InternetStatus.NO_VALIDATED_INTERNET
            }
        } catch (_: SecurityException) {
            InternetStatus.UNAVAILABLE
        }
        trySend(status)
    }

    val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            when {
                network != activeNetwork -> publish()
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ->
                    trySend(InternetStatus.ONLINE)
                else -> trySend(InternetStatus.NO_VALIDATED_INTERNET)
            }
        }

        override fun onLost(network: Network) {
            publish()
        }
    }

    try {
        registerDefaultNetworkCallback(callback)
    } catch (_: SecurityException) {
        trySend(InternetStatus.UNAVAILABLE)
        close()
        return@callbackFlow
    } catch (_: IllegalArgumentException) {
        trySend(InternetStatus.UNAVAILABLE)
        close()
        return@callbackFlow
    }
    publish()
    awaitClose { unregisterNetworkCallback(callback) }
}.distinctUntilChanged()
