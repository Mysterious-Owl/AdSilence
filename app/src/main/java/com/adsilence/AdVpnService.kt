package com.adsilence

import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.PowerManager
import android.os.SystemClock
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
    private val pauseOver = AlarmManager.OnAlarmListener { start(this) }
    private val network = NetworkWatcher(
        this, TUNNEL_ADDRESS, mainThread,
        onSwitch = { activeResolver?.onNetworkChanged() },
        onPrivateDns = {
            privateDnsServer = it
            if (tunnel != null) restart() // see establish()
        },
    )

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        starting = false
        if (intent?.action == ACTION_STOP) {
            Prefs(this).enabled = false
            Prefs(this).interrupted = false
            shutDown(startId)
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_PAUSE) {
            if (running || pausedUntil != 0L) pause(intent.getLongExtra(EXTRA_LENGTH, PauseLength.SHORT.millis))
            else shutDown(startId) // nothing to pause
            return START_STICKY
        }
        if (intent?.action == ACTION_RESTART && tunnel != null) {
            restart()
            return START_STICKY
        }
        // Everything else means "run": the app, a restart by Android, or always-on VPN.
        try {
            // Android stopped the app during a pause: carry on with what is left of it.
            val pauseLeft = if (intent == null || intent.action == ACTION_RECOVER) Pause.left(Prefs(this).pausedUntil) else 0
            if (pauseLeft > 0 && !running) {
                pause(pauseLeft)
                return START_STICKY
            }
            endPause()
            Prefs(this).pausedUntil = 0
            StatusNotification.show(this)
            network.start() // first, as establish() depends on what it finds
            val fd = establish() ?: throw IllegalStateException("VPN permission is missing")
            val old = tunnel
            val resolver = newResolver()
            tunnel = DnsTunnel(
                fd, resolver, ::appAsking,
                onFailure = { mainThread.post { giveUp() } },
            ).also { it.start() }
            old?.stop()
            activeResolver = resolver
            running = true
            Prefs(this).enabled = true
            Prefs(this).interrupted = false
            Stats.onRecord = ::scheduleSave
            QuickControls.refresh(this)
        } catch (e: Exception) {
            Log.e(TAG, "Could not start the VPN", e)
            giveUp(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun newResolver(): Resolver {
        val plain = PlainDns({ network.dnsServers.ifEmpty { FALLBACK_DNS } }, { protect(it) }, { protect(it) })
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

    /**
     * Takes the VPN down for a while but keeps the service, which brings it back. An alarm, because
     * a plain timer stands still while the phone sleeps. This kind needs no permission.
     */
    private fun pause(length: Long) {
        closeTunnel()
        endPause()
        pausedUntil = System.currentTimeMillis() + length
        Prefs(this).pausedUntil = pausedUntil
        getSystemService(AlarmManager::class.java).setExact(
            AlarmManager.ELAPSED_REALTIME_WAKEUP, SystemClock.elapsedRealtime() + length, TAG, pauseOver, mainThread,
        )
        StatusNotification.show(this)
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
        getSystemService(AlarmManager::class.java).cancel(pauseOver)
    }

    private fun establish(): ParcelFileDescriptor? {
        val builder = Builder()
            .setSession(getString(R.string.app_name))
            .addAddress(TUNNEL_ADDRESS, 32)
            .addRoute(DNS_ADDRESS, 32)
            .allowFamily(OsConstants.AF_INET)
            .allowFamily(OsConstants.AF_INET6) // otherwise Android would cut off IPv6
            .setMtu(MTU)
            .setConfigureIntent(StatusNotification.openApp(this))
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

    /** The user started another VPN or removed our permission in system settings. */
    override fun onRevoke() {
        Prefs(this).enabled = false
        giveUp()
    }

    override fun onDestroy() {
        release()
        saver.shutdownNow()
        super.onDestroy()
    }

    /** Stops without having been asked to, which the user should hear about. */
    private fun giveUp(startId: Int = -1) {
        Prefs(this).interrupted = true
        shutDown(startId)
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
        network.stop()
        privateDnsServer = null
        Stats.save(this)
        QuickControls.refresh(this)
    }

    companion object {
        private const val ACTION_STOP = "com.adsilence.STOP"
        private const val ACTION_PAUSE = "com.adsilence.PAUSE"
        private const val ACTION_RESTART = "com.adsilence.RESTART"
        private const val ACTION_RECOVER = "com.adsilence.RECOVER"
        private const val EXTRA_LENGTH = "length"
        private const val RESTART_MS = 500L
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

        /** Between asking Android to start the service and the service running. */
        @Volatile var starting = false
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
        fun start(context: Context) = start(context, null)

        /** Starts protection after Android stopped it, or carries on with a pause that is not over yet. */
        fun startAgain(context: Context) = start(context, ACTION_RECOVER)

        private fun start(context: Context, action: String?) {
            context.startForegroundService(Intent(context, AdVpnService::class.java).setAction(action))
            starting = !running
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
            if (running || starting || pausedUntil != 0L || !Prefs(context).enabled) return
            if (otherVpnActive(context) || prepare(context) != null) return
            try {
                startAgain(context)
            } catch (e: IllegalStateException) {
                Log.w(TAG, "Android does not allow starting from the background now", e)
            }
        }

        /** Only meaningful while AdSilence itself is not running, as it is a VPN too. */
        fun otherVpnActive(context: Context): Boolean {
            val cm = context.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            return cm.allNetworks.any {
                cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_VPN) == true
            }
        }

        /** Protection was stopped by something else, and the user is fine with that. */
        fun leaveOff(context: Context) {
            Prefs(context).enabled = false
            Prefs(context).interrupted = false
            QuickControls.refresh(context)
        }

        /** Pauses, or changes the length of a pause. */
        fun pause(context: Context, length: PauseLength) {
            context.startService(
                Intent(context, AdVpnService::class.java).setAction(ACTION_PAUSE).putExtra(EXTRA_LENGTH, length.millis),
            )
        }

        fun stop(context: Context) {
            context.startService(stopIntent(context))
        }

        fun stopIntent(context: Context): Intent =
            Intent(context, AdVpnService::class.java).setAction(ACTION_STOP)
    }
}
