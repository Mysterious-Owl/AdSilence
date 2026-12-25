package com.adsilence

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.system.OsConstants
import android.util.Log
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * A VPN that never leaves the phone. Only the address of a made-up DNS server is routed into
 * it, so ordinary traffic keeps its normal path and only name lookups are inspected.
 */
class AdVpnService : VpnService() {
    private val mainThread = Handler(Looper.getMainLooper())
    private var tunnel: DnsTunnel? = null
    private val saver = Executors.newSingleThreadScheduledExecutor()
    private val savePending = AtomicBoolean()
    private val resume = Runnable { start(this) }
    private var callback: ConnectivityManager.NetworkCallback? = null

    @Volatile private var upstream: List<InetAddress> = emptyList()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Prefs(this).enabled = false
            shutDown(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PAUSE) {
            pause()
            return START_STICKY
        }
        if (intent?.action == ACTION_RESTART && tunnel != null) {
            restart()
            return START_STICKY
        }
        // Everything else means "run": the app, a restart by Android, or always-on VPN.
        try {
            endPause()
            showNotification()
            watchNetwork() // first, as establish() depends on what it finds
            val fd = establish() ?: throw IllegalStateException("VPN permission is missing")
            val old = tunnel
            val resolver = newResolver()
            tunnel = DnsTunnel(
                fd, resolver, ::appAsking,
                onFailure = { mainThread.post { shutDown() } },
            ).also { it.start() }
            old?.stop()
            activeResolver = resolver
            running = true
            Prefs(this).enabled = true
            Stats.onRecord = ::scheduleSave
            QuickControls.refresh(this)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the VPN", e)
            shutDown(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun newResolver(): Resolver {
        val plain = PlainDns({ upstream.ifEmpty { FALLBACK_DNS } }, { protect(it) }, { protect(it) })
        val prefs = Prefs(this)
        return Resolver(plain::ask, prefs.dnsProvider.client(this), prefs.strictDns)
    }

    private fun appAsking(udp: IpPacket.Udp): String {
        if (Build.VERSION.SDK_INT < 29) return Stats.UNKNOWN_APP
        val uid = try {
            getSystemService(ConnectivityManager::class.java).getConnectionOwnerUid(
                OsConstants.IPPROTO_UDP, InetSocketAddress(TUNNEL_ADDRESS, udp.srcPort),
                InetSocketAddress(InetAddress.getByAddress(udp.dstAddress), 53),
            )
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not identify an app", e)
            -1
        }
        return Stats.appFor(this, uid)
    }

    /**
     * Saves counters a while after a request. Nothing is scheduled while the phone is quiet, and
     * the widget is left alone when nobody can see it.
     */
    private fun scheduleSave() {
        if (!savePending.compareAndSet(false, true)) return
        val delay = if (screenOn()) 30L else 120L
        try {
            saver.schedule({
                savePending.set(false)
                Stats.save(this)
                if (screenOn()) QuickControls.refresh(this)
            }, delay, TimeUnit.SECONDS)
        } catch (_: RejectedExecutionException) {
            // Shutting down, which saves as well.
        }
    }

    private fun screenOn() = getSystemService(PowerManager::class.java).isInteractive

    /** Takes the VPN down for a few minutes but keeps the service, which brings it back. */
    private fun pause() {
        if (tunnel == null) return
        closeTunnel()
        pausedUntil = System.currentTimeMillis() + PAUSE_MS
        mainThread.postDelayed(resume, PAUSE_MS)
        showNotification()
        QuickControls.refresh(this)
    }

    /**
     * Replacing a VPN directly lets Android keep the old one's cached answers, so close it and
     * give Android a moment to notice before opening the new one.
     */
    private fun restart() {
        tunnel?.stop()
        tunnel = null
        mainThread.removeCallbacks(resume)
        mainThread.postDelayed(resume, RESTART_MS)
    }

    private fun closeTunnel() {
        running = false
        activeResolver = null
        tunnel?.stop()
        tunnel = null
    }

    /** Also cancels the reopening that a restart has scheduled. */
    private fun endPause() {
        pausedUntil = 0
        mainThread.removeCallbacks(resume)
    }

    private fun establish(): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .addAddress(TUNNEL_ADDRESS, 32)
            .addRoute(DNS_ADDRESS, 32)
            .allowFamily(OsConstants.AF_INET)
            .allowFamily(OsConstants.AF_INET6) // otherwise Android would cut off IPv6
            .setMtu(MTU)
            .setConfigureIntent(openAppIntent())
        if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false)
        // Android insists on the user's Private DNS server, but could not reach it through this VPN
        // and nothing would load. Without a DNS server here, it uses the one of the real network.
        if (privateDnsServer == null) {
            builder.addDnsServer(DNS_ADDRESS)
            // Lookups sent straight to these servers are filtered too, and encrypted ones refused.
            if (Prefs(this).blockDnsBypass) PUBLIC_DNS.forEach { builder.addRoute(it, 32) }
        }
        // Our own upstream lookups and list downloads must not loop back into the tunnel.
        for (app in Prefs(this).excludedApps + packageName) {
            try {
                builder.addDisallowedApplication(app)
            } catch (_: PackageManager.NameNotFoundException) {
                // Uninstalled since it was excluded.
            }
        }
        return builder.establish()
    }

    /** Keeps [upstream] pointing at the DNS servers of the current Wi-Fi or mobile network. */
    private fun watchNetwork() {
        if (callback != null) return
        val cm = getSystemService(ConnectivityManager::class.java)
        cm.activeNetwork?.let { cm.getLinkProperties(it) }?.let(::useDnsOf)
        callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                activeResolver?.onNetworkChanged()
            }

            override fun onLinkPropertiesChanged(network: Network, lp: LinkProperties) = useDnsOf(lp)
        }.also {
            // The "default network" would be our own VPN, which hides changes of the real one.
            val real = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            when {
                Build.VERSION.SDK_INT >= 31 -> cm.registerBestMatchingNetworkCallback(real, it, mainThread)
                Build.VERSION.SDK_INT >= 28 -> cm.requestNetwork(real, it, mainThread)
                else -> cm.registerDefaultNetworkCallback(it)
            }
        }
    }

    private fun useDnsOf(lp: LinkProperties) {
        // Our own VPN, which older Android versions may report.
        if (lp.linkAddresses.any { it.address.hostAddress == TUNNEL_ADDRESS }) return
        upstream = lp.dnsServers
        if (Build.VERSION.SDK_INT < 28 || lp.privateDnsServerName == privateDnsServer) return
        privateDnsServer = lp.privateDnsServerName
        mainThread.post { restartIfRunning(this) } // see establish()
    }

    /**
     * Android requires a notification from a service that keeps running. From Android 13 on it stays
     * hidden, because the app does not ask for permission to show it; before that it is minimised.
     */
    private fun showNotification() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel("status") // up to 1.4, more prominent
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN),
        )
        val stop = PendingIntent.getService(
            this, 1, stopIntent(this),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val paused = pausedUntil != 0L
        val other = if (paused) {
            PendingIntent.getService(this, 2, Intent(this, AdVpnService::class.java), PendingIntent.FLAG_IMMUTABLE)
        } else {
            PendingIntent.getService(this, 3, pauseIntent(this), PendingIntent.FLAG_IMMUTABLE)
        }
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(getString(if (paused) R.string.notification_paused else R.string.notification_title))
            .setContentText(getString(R.string.notification_text))
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(null, getString(if (paused) R.string.resume else R.string.pause), other).build(),
            )
            .addAction(Notification.Action.Builder(null, getString(R.string.turn_off), stop).build())
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            startForeground(1, notification)
        }
    }

    private fun openAppIntent() = PendingIntent.getActivity(
        this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    /** The user started another VPN or removed our permission in system settings. */
    override fun onRevoke() {
        Prefs(this).enabled = false
        shutDown()
    }

    override fun onDestroy() {
        release()
        saver.shutdownNow()
        super.onDestroy()
    }

    /** With a [startId], a newer start request that is already queued keeps the service alive. */
    private fun shutDown(startId: Int = -1) {
        release()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf(startId)
    }

    private fun release() {
        Stats.onRecord = null
        endPause()
        closeTunnel()
        callback?.let { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) }
        callback = null
        Stats.save(this)
        QuickControls.refresh(this)
    }

    companion object {
        private const val ACTION_STOP = "com.adsilence.STOP"
        private const val ACTION_PAUSE = "com.adsilence.PAUSE"
        private const val ACTION_RESTART = "com.adsilence.RESTART"
        private const val RESTART_MS = 500L
        private const val PAUSE_MS = 5 * 60_000L
        private const val CHANNEL = "background"
        private const val TUNNEL_ADDRESS = "10.111.222.1"
        private const val DNS_ADDRESS = "10.111.222.2"
        private const val MTU = 8192

        // Used only when the network does not advertise a DNS server: Quad9 and Cloudflare.
        private val FALLBACK_DNS = listOf(
            InetAddress.getByAddress(byteArrayOf(9, 9, 9, 9)),
            InetAddress.getByAddress(byteArrayOf(1, 1, 1, 1)),
        )

        // Google, Cloudflare, Quad9, OpenDNS and AdGuard: the ones apps have built in.
        private val PUBLIC_DNS = listOf(
            "8.8.8.8", "8.8.4.4", "1.1.1.1", "1.0.0.1", "9.9.9.9", "149.112.112.112",
            "208.67.222.222", "208.67.220.220", "94.140.14.14", "94.140.15.15",
        )

        @Volatile var running = false
            private set

        @Volatile private var activeResolver: Resolver? = null

        /** Encrypted DNS was chosen but this network does not let it through. */
        val encryptionUnavailable get() = activeResolver?.encryptionFailed == true

        /** The Private DNS server set on the phone, as last seen by the VPN. */
        @Volatile var privateDnsServer: String? = null
            private set

        /** When protection comes back by itself, or 0 when it is not paused. */
        @Volatile var pausedUntil = 0L
            private set

        /** Starts protection, or re-applies settings if already running. */
        fun start(context: Context) {
            context.startForegroundService(Intent(context, AdVpnService::class.java))
        }

        /** Applies changed settings. A new VPN also makes Android forget cached answers. */
        fun restartIfRunning(context: Context) {
            if (running) context.startService(Intent(context, AdVpnService::class.java).setAction(ACTION_RESTART))
        }

        /**
         * Starts again if protection should be on but is not, which happens when Android stops
         * the app without telling it. Leaves any other VPN alone.
         */
        fun recover(context: Context) {
            if (running || pausedUntil != 0L || !Prefs(context).enabled) return
            val cm = context.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            val vpnActive = cm.allNetworks.any {
                cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
            if (vpnActive || prepare(context) != null) return
            try {
                start(context)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Android does not allow starting from the background now", e)
            }
        }

        fun pause(context: Context) {
            context.startService(pauseIntent(context))
        }

        fun pauseIntent(context: Context) =
            Intent(context, AdVpnService::class.java).setAction(ACTION_PAUSE)

        fun stop(context: Context) {
            context.startService(stopIntent(context))
        }

        fun stopIntent(context: Context): Intent =
            Intent(context, AdVpnService::class.java).setAction(ACTION_STOP)
    }
}
