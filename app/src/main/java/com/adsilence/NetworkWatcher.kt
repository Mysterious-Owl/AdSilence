package com.adsilence

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import java.net.InetAddress

/**
 * Follows the Wi-Fi or mobile network underneath the VPN. Callbacks arrive on [handler], except on
 * Android 8, and the first [onPrivateDns] may come during [start].
 */
class NetworkWatcher(
    private val context: Context,
    private val ownAddress: String,
    private val handler: Handler,
    private val onSwitch: () -> Unit,
    private val onPrivateDns: (server: String?) -> Unit,
) {
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var privateDnsServer: String? = null

    /** Those of the current network; empty when it does not name any. */
    @Volatile var dnsServers: List<InetAddress> = emptyList()
        private set

    fun start() {
        if (callback != null) return
        val cm = context.getSystemService(ConnectivityManager::class.java)
        cm.activeNetwork?.let { cm.getLinkProperties(it) }?.let(::read)
        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = onSwitch()
            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = read(lp)
        }.also {
            // The "default network" would be our own VPN, which hides changes of the real one.
            val real = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            when {
                Build.VERSION.SDK_INT >= 31 -> cm.registerBestMatchingNetworkCallback(real, it, handler)
                Build.VERSION.SDK_INT >= 28 -> cm.requestNetwork(real, it, handler)
                else -> cm.registerDefaultNetworkCallback(it)
            }
        }
    }

    fun stop() {
        callback?.let { context.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        callback = null
        privateDnsServer = null
    }

    private fun read(lp: LinkProperties) {
        // Our own VPN, which older Android versions may report.
        if (lp.linkAddresses.any { it.address.hostAddress == ownAddress }) return
        dnsServers = lp.dnsServers
        if (Build.VERSION.SDK_INT < 28 || lp.privateDnsServerName == privateDnsServer) return
        privateDnsServer = lp.privateDnsServerName
        onPrivateDns(privateDnsServer)
    }
}
