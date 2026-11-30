package com.kachat.app.services

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Counts the times the phone got a connection back: after none (the app opened offline, the
 * signal dropped) or on a new network (Wi-Fi to cellular). What failed while there was none - a
 * `.kachat` identity, a social avatar, the Usernames screen - tries again on each bump instead of
 * waiting for a redraw or a restart. The first network the app starts on is not a return.
 */
object NetworkReturn {
    private val _returns = MutableStateFlow(0L)
    val returns: StateFlow<Long> = _returns.asStateFlow()

    @Volatile private var started = false
    @Volatile private var sawNoNetwork = false
    @Volatile private var lastNetwork: Network? = null

    fun init(context: Context) {
        if (started) return
        started = true
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        sawNoNetwork = try {
            cm.getNetworkCapabilities(cm.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) != true
        } catch (_: Exception) {
            false
        }
        try {
            cm.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                override fun onAvailable(network: Network) {
                    val previous = lastNetwork
                    lastNetwork = network
                    if (sawNoNetwork || (previous != null && previous != network)) {
                        sawNoNetwork = false
                        _returns.value = _returns.value + 1
                    }
                }

                override fun onLost(network: Network) {
                    if (network == lastNetwork) sawNoNetwork = true
                }
            })
        } catch (e: Exception) {
            Log.w("NetworkReturn", "Could not watch the connection: ${e.message}")
        }
    }

    /** Tests: a connection came back. */
    internal fun bumpForTest() {
        _returns.value = _returns.value + 1
    }
}
