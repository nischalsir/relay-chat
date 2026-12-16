package com.talkora.core.data

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import com.talkora.core.contracts.AppWindow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow

/**
 * Says when a network becomes usable again, so waiting messages and the chat list don't sit out a backoff
 * after the connection returns. Also keeps [AppWindow.online] current.
 */
internal class NetworkWatch(context: Context) {
    private val events = MutableSharedFlow<Unit>(extraBufferCapacity = 1)

    /** A network became available, or it started reaching the internet again. */
    val back: SharedFlow<Unit> = events

    init {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        if (manager != null) {
            AppWindow.online.value = manager.activeNetwork != null
            runCatching {
                manager.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
                    @Volatile private var reaching = false

                    override fun onAvailable(network: Network) {
                        AppWindow.online.value = true
                        events.tryEmit(Unit)
                    }

                    override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
                        val now = capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                        if (now && !reaching) events.tryEmit(Unit)
                        reaching = now
                    }

                    override fun onLost(network: Network) {
                        reaching = false
                        AppWindow.online.value = false
                    }
                })
            }
        }
    }
}
