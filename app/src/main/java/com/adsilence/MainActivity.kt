package com.adsilence

import android.Manifest
import android.annotation.SuppressLint
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.ConnectivityManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.format.DateUtils
import android.view.View
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import java.text.NumberFormat

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }
    private lateinit var power: PowerView
    private lateinit var blockedToday: Counter
    private lateinit var requestsToday: Counter

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        power = findViewById(R.id.power)
        blockedToday = Counter(findViewById(R.id.blocked_today))
        requestsToday = Counter(findViewById(R.id.requests_today))

        onClick(R.id.power) { toggle() }
        onClick(R.id.pause) { AdVpnService.pause(this) }
        onClick(R.id.dns) { chooseDns() }
        onClick(R.id.battery) { askToRunFreely() }
        onClick(R.id.update) {
            ListUpdater.updateInBackground(this)
            refresh()
        }
        onClick(R.id.warning) { startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS)) }
        onClick(R.id.stats) { open(AnalyticsActivity::class.java) }
        onClick(R.id.open_analytics) { open(AnalyticsActivity::class.java) }
        onClick(R.id.open_log) { open(LogActivity::class.java) }
        onClick(R.id.open_allowed) { open(AllowedActivity::class.java) }
        onClick(R.id.open_apps) { open(AppsActivity::class.java) }
        onClick(R.id.open_sources) { open(SourcesActivity::class.java) }
        onClick(R.id.add_tile) { addTile() }
        onClick(R.id.add_widget) { addWidget() }
        findViewById<Switch>(R.id.boot).apply {
            isChecked = Prefs(context).startOnBoot
            setOnCheckedChangeListener { _, on -> Prefs(context).startOnBoot = on }
        }
        findViewById<Switch>(R.id.strict_dns).apply {
            isChecked = Prefs(context).strictDns
            setOnCheckedChangeListener { _, on ->
                Prefs(context).strictDns = on
                AdVpnService.restartIfRunning(context)
            }
        }
        findViewById<Switch>(R.id.block_bypass).apply {
            isChecked = Prefs(context).blockDnsBypass
            setOnCheckedChangeListener { _, on ->
                Prefs(context).blockDnsBypass = on
                ListUpdater.updateInBackground(context) // also restarts the VPN
                refresh()
            }
        }
        setUpStrength()
        onClick(R.id.strength_info) { explain(R.string.strength, R.string.strength_info) }
        onClick(R.id.dns_info) { explain(R.string.dns_name, R.string.dns_info) }
        onClick(R.id.strict_dns_info) { explain(R.string.strict_dns, R.string.strict_dns_info) }
        onClick(R.id.block_bypass_info) { explain(R.string.block_bypass, R.string.block_bypass_info) }
        if (Filter.size == 0 && !ListUpdater.updating) ListUpdater.updateInBackground(this)
    }

    private fun setUpStrength() {
        val slider = findViewById<SeekBar>(R.id.strength)
        slider.max = Strength.entries.size - 1
        slider.progress = Prefs(this).strength.ordinal
        showStrength(Prefs(this).strength)
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(bar: SeekBar, value: Int, fromUser: Boolean) {
                showStrength(Strength.entries[value])
                if (!fromUser) return
                // Wait for the slider to settle: each change may download a list.
                handler.removeCallbacks(applyStrength)
                handler.postDelayed(applyStrength, 800)
            }

            override fun onStartTrackingTouch(bar: SeekBar) = Unit
            override fun onStopTrackingTouch(bar: SeekBar) = Unit
        })
    }

    private val applyStrength = Runnable {
        val chosen = Strength.entries[findViewById<SeekBar>(R.id.strength).progress]
        if (chosen != Prefs(this).strength) {
            Prefs(this).strength = chosen
            ListUpdater.updateInBackground(this)
            refresh()
        }
    }

    private fun showStrength(strength: Strength) {
        val name = getString(strength.title)
        text(R.id.strength_title, getString(R.string.strength_is, name))
        text(R.id.strength_detail, getString(strength.detail))
        if (Build.VERSION.SDK_INT >= 30) findViewById<View>(R.id.strength).stateDescription = name
    }

    private fun explain(title: Int, message: Int) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton(R.string.ok, null).show()
    }

    private fun onClick(id: Int, action: () -> Unit) = findViewById<View>(id).setOnClickListener { action() }

    private fun open(screen: Class<out Activity>) = startActivity(Intent(this, screen))

    override fun onResume() {
        super.onResume()
        QuickControls.onChange = ::refresh
        AdVpnService.recover(this)
        handler.post(refresher)
    }

    override fun onPause() {
        QuickControls.onChange = null
        handler.removeCallbacks(refresher)
        handler.removeCallbacks(applyStrength)
        applyStrength.run() // in case the slider was moved just now
        super.onPause()
    }

    private fun toggle() {
        if (AdVpnService.running) {
            AdVpnService.stop(this)
            return
        }
        val consent = VpnService.prepare(this)
        if (consent != null) startActivityForResult(consent, VPN_CONSENT) else turnOn()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != VPN_CONSENT) return
        if (resultCode == RESULT_OK) turnOn() else toast(R.string.vpn_denied)
    }

    private fun turnOn() {
        AdVpnService.start(this)
        // Protection works without this; it only makes the status notification visible.
        if (Build.VERSION.SDK_INT >= 33) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 0)
        }
    }

    private fun addTile() {
        if (Build.VERSION.SDK_INT < 33) return toast(R.string.tile_manual)
        getSystemService(StatusBarManager::class.java).requestAddTileService(
            ComponentName(this, ShieldTile::class.java), getString(R.string.app_name),
            Icon.createWithResource(this, R.drawable.ic_logo), mainExecutor,
        ) { result ->
            when {
                result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED -> toast(R.string.tile_exists)
                result >= StatusBarManager.TILE_ADD_REQUEST_ERROR_MISMATCHED_PACKAGE -> toast(R.string.tile_manual)
            }
        }
    }

    private fun addWidget() {
        val manager = AppWidgetManager.getInstance(this)
        val asked = manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(ComponentName(this, ShieldWidget::class.java), null, null)
        if (!asked) toast(R.string.widget_manual)
    }

    private fun chooseDns() {
        val providers = DnsProvider.available
        AlertDialog.Builder(this)
            .setTitle(R.string.dns_title)
            .setSingleChoiceItems(
                providers.map { getString(it.title) }.toTypedArray(), providers.indexOf(Prefs(this).dnsProvider),
            ) { dialog, index ->
                dialog.dismiss()
                if (providers[index] != Prefs(this).dnsProvider) {
                    Prefs(this).dnsProvider = providers[index]
                    AdVpnService.restartIfRunning(this)
                    refresh()
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun dnsStatus(): String {
        val provider = Prefs(this).dnsProvider
        return when {
            provider == DnsProvider.NETWORK -> getString(R.string.dns_off)
            AdVpnService.encryptionUnavailable ->
                getString(if (Prefs(this).strictDns) R.string.dns_strict_failed else R.string.dns_fell_back)
            else -> getString(R.string.dns_on, getString(provider.title))
        }
    }

    private fun runsFreely() =
        getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(packageName)

    /** Without this, some phones put the app to sleep and ads come back unnoticed. */
    @SuppressLint("BatteryLife") // a VPN is one of the accepted uses
    private fun askToRunFreely() {
        startActivity(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.fromParts("package", packageName, null)),
        )
    }

    private fun toast(text: Int) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()

    private fun refresh() {
        val on = AdVpnService.running
        val privateDns = privateDnsServer()
        power.setOn(on)
        text(
            R.id.status,
            getString(
                when {
                    AdVpnService.pausedUntil != 0L -> R.string.status_paused
                    !on -> R.string.status_off
                    privateDns != null -> R.string.status_bypassed
                    Filter.size == 0 -> R.string.status_no_lists
                    else -> R.string.status_on
                },
            ),
        )
        text(R.id.blocked, getString(R.string.blocked_total, formatNumber(Stats.blockedTotal)))
        findViewById<View>(R.id.pause).visibility = if (on) View.VISIBLE else View.INVISIBLE
        findViewById<View>(R.id.battery).visibility = if (runsFreely()) View.GONE else View.VISIBLE
        val today = Stats.today()
        blockedToday.show(today.blocked)
        requestsToday.show(today.total)

        findViewById<View>(R.id.warning).visibility = if (privateDns == null) View.GONE else View.VISIBLE
        if (privateDns != null) text(R.id.warning, getString(R.string.private_dns_warning, privateDns))

        text(R.id.dns, dnsStatus())
        findViewById<View>(R.id.strict_dns).isEnabled = Prefs(this).dnsProvider != DnsProvider.NETWORK
        text(R.id.lists, listStatus())
        findViewById<View>(R.id.update).isEnabled = !ListUpdater.updating
    }

    private fun listStatus(): CharSequence {
        if (ListUpdater.updating) return getString(R.string.updating)
        ListUpdater.lastError?.let { return it }
        if (Filter.size == 0) return getString(R.string.lists_none)
        val size = formatNumber(Filter.size.toLong())
        val updated = Prefs(this).lastUpdate
        return if (updated == 0L) getString(R.string.lists_ready_undated, size)
        else getString(R.string.lists_ready, size, DateUtils.getRelativeTimeSpanString(updated))
    }

    private fun text(id: Int, value: CharSequence) {
        val view = findViewById<TextView>(id)
        if (view.text.toString() != value.toString()) view.text = value
    }

    /** A manually chosen Private DNS server is used instead of ours, which defeats blocking. */
    private fun privateDnsServer(): String? {
        if (Build.VERSION.SDK_INT < 28) return null
        if (AdVpnService.running) return AdVpnService.privateDnsServer
        val cm = getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork?.let { cm.getLinkProperties(it) }?.privateDnsServerName
    }

    /** Rolls a number up to its new value. */
    private class Counter(private val view: TextView) {
        private var target = -1L
        private var animator: ValueAnimator? = null

        fun show(value: Long) {
            if (value == target) return
            val from = target.coerceAtLeast(0)
            target = value
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 600
                addUpdateListener {
                    // Finish on the exact value, which a float could not represent.
                    val f = it.animatedFraction
                    view.text = formatNumber(if (f >= 1f) value else from + ((value - from) * f).toLong())
                }
                start()
            }
        }
    }

    private companion object {
        const val VPN_CONSENT = 1
    }
}

fun formatNumber(n: Long): String = NumberFormat.getIntegerInstance().format(n)
