package com.adsilence

import android.annotation.SuppressLint
import android.app.Activity
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.widget.TextView
import java.text.NumberFormat

class MainActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }
    private val today = Counter { blocked, total ->
        setText(R.id.detail, getString(if (AdVpnService.running) R.string.today_count else R.string.today_count_off, formatNumber(blocked), formatNumber(total)))
    }
    private lateinit var power: PowerView
    private lateinit var strength: StrengthControl

    /** What tapping the warning does; depends on what it says. */
    private var solveWarning: () -> Unit = {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.main)
        power = findViewById(R.id.power)
        onClick(R.id.power) { toggle() }
        onClick(R.id.fix) { Protection.now(this).fix?.let(::solve) }
        onClick(R.id.leave_off) { AdVpnService.leaveOff(this) }
        onClick(R.id.pause) { open(PauseActivity::class.java) }
        onClick(R.id.setup_on) { turnOn() }
        onClick(R.id.setup_battery) { askToRunFreely() }
        onClick(R.id.setup_banks) { open(AppsActivity::class.java) }
        onClick(R.id.warning) { solveWarning() }
        onClick(R.id.open_settings) { open(SettingsActivity::class.java) }
        // Before Android 10 the app behind a lookup is not known, so go straight to the full list.
        onClick(R.id.open_fix) { open(if (Build.VERSION.SDK_INT >= 29) FixActivity::class.java else LogActivity::class.java) }
        onClick(R.id.open_analytics) { open(AnalyticsActivity::class.java) }
        onClick(R.id.open_exceptions) { open(ExceptionsActivity::class.java) }
        Updates.checkDaily(this)
        strength = StrengthControl(this, ::refresh)
        if (Filter.size == 0 && !ListUpdater.updating) ListUpdater.updateInBackground(this)
    }

    override fun onResume() {
        super.onResume()
        QuickControls.onChange = ::refresh
        AdVpnService.recover(this)
        strength.sync()
        handler.post(refresher)
    }

    override fun onPause() {
        QuickControls.onChange = null
        handler.removeCallbacks(refresher)
        strength.applyNow()
        super.onPause()
    }

    private fun toggle() = if (AdVpnService.running) AdVpnService.stop(this) else turnOn()

    private fun turnOn() {
        val consent = VpnService.prepare(this)
        if (consent != null) startActivityForResult(consent, VPN_CONSENT) else AdVpnService.start(this)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (requestCode != VPN_CONSENT) return
        if (resultCode == RESULT_OK) AdVpnService.start(this) else toast(R.string.vpn_denied)
    }

    private fun solve(fix: Fix) = when (fix) {
        Fix.TURN_ON -> turnOn()
        Fix.PRIVATE_DNS -> openNetworkSettings()
        Fix.UPDATE_LISTS -> updateLists()
        Fix.CHOOSE_LISTS -> open(SourcesActivity::class.java)
    }

    private fun openNetworkSettings() = startActivity(Intent(Settings.ACTION_WIRELESS_SETTINGS))

    private fun updateLists() {
        ListUpdater.updateInBackground(this)
        refresh()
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

    private fun refresh() {
        val state = Protection.now(this)
        showPower(state)
        setText(R.id.status, getString(state.title))
        if (state == Protection.PAUSED || state.needsAttention) {
            today.stop()
            setText(R.id.detail, if (state == Protection.PAUSED) Pause.backOnAt(this) else reason(state))
        } else {
            val count = Stats.today()
            today.show(count.blocked, count.total)
        }
        state.fix?.let { setText(R.id.fix, getString(it.label)) }
        setShown(R.id.fix, state.fix != null)
        setShown(R.id.leave_off, state == Protection.STOPPED)
        // Pausing makes no sense while nothing is blocked. Otherwise it keeps its place, so nothing jumps.
        findViewById<View>(R.id.pause).visibility = when {
            state.needsAttention -> View.GONE
            state == Protection.BLOCKING -> View.VISIBLE
            else -> View.INVISIBLE
        }
        // A problem is written larger, with more room.
        val room = if (state.needsAttention) (6 * resources.displayMetrics.density).toInt() else 0
        findViewById<TextView>(R.id.status).run {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (state.needsAttention) 21f else 19f)
            setPadding(0, room, 0, 0)
        }
        findViewById<TextView>(R.id.detail).run {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, if (state.needsAttention) 16f else 14f)
            setPadding(0, room, 0, 0)
        }

        showWarning(state)
        showSetup(state)
        val prefs = Prefs(this)
        setText(
            R.id.exceptions_count,
            (prefs.excludedApps.size + prefs.allowedDomains.size).let { if (it == 0) "" else formatNumber(it.toLong()) },
        )
    }

    /**
     * What is left of the setup. Only the background permission is worth a place here while all is
     * well: without it, blocking may stop.
     */
    private fun showSetup(state: Protection) {
        val runsFreely = runsFreely()
        val banksChecked = Prefs(this).banksChecked
        setShown(R.id.setup, !runsFreely || state.needsAttention && !banksChecked)
        showStep(R.id.setup_on, AdVpnService.running)
        showStep(R.id.setup_battery, runsFreely)
        showStep(R.id.setup_banks, banksChecked)
    }

    private fun showStep(id: Int, done: Boolean) = findViewById<TextView>(id).run {
        if (tag == done) return
        tag = done
        setCompoundDrawablesRelativeWithIntrinsicBounds(if (done) R.drawable.ic_done else R.drawable.ic_todo, 0, 0, 0)
        contentDescription = if (done) "$text, ${getString(R.string.setup_done)}" else null
        isClickable = !done
    }

    private fun showPower(state: Protection) {
        val look = when {
            state.needsAttention -> PowerView.Look.WARNING
            state == Protection.BLOCKING -> PowerView.Look.ON
            else -> PowerView.Look.OFF
        }
        val label = when {
            state == Protection.PAUSED -> R.string.resume_short
            AdVpnService.running -> R.string.turn_off
            else -> R.string.turn_on
        }
        val countdown = if (state != Protection.PAUSED) null
        else getString(R.string.back_on_in, Pause.countdown(Pause.left(AdVpnService.pausedUntil)))
        power.show(look, getString(label), countdown)
    }

    private fun reason(state: Protection): String = when {
        state == Protection.PRIVATE_DNS -> getString(state.reason, AdVpnService.privateDnsServer ?: "")
        state == Protection.STOPPED && AdVpnService.otherVpnActive(this) -> getString(R.string.reason_other_vpn)
        else -> getString(state.reason)
    }

    /** Problems that do not stop the blocking, or that will as soon as it is turned on. */
    private fun showWarning(state: Protection) {
        val privateDns = if (state == Protection.PRIVATE_DNS) null else privateDnsServer()
        val listError = if (state.fix == Fix.UPDATE_LISTS || ListUpdater.updating) null else ListUpdater.lastError
        val warning: Pair<String, () -> Unit>? = when {
            privateDns != null -> getString(R.string.private_dns_warning, privateDns) to ::openNetworkSettings
            listError != null -> getString(R.string.tap_to_retry, listError) to ::updateLists
            AdVpnService.encryptionUnavailable ->
                getString(R.string.tap_for_settings, SettingsActivity.dnsProblem(this)) to { open(SettingsActivity::class.java) }
            else -> null
        }
        warning?.let { (text, solve) ->
            setText(R.id.warning, text)
            solveWarning = solve
        }
        setShown(R.id.warning, warning != null)
    }

    /** A manually chosen Private DNS server is used instead of ours, which defeats blocking. */
    private fun privateDnsServer(): String? {
        if (Build.VERSION.SDK_INT < 28) return null
        if (AdVpnService.running) return AdVpnService.privateDnsServer
        val cm = getSystemService(ConnectivityManager::class.java)
        return cm.activeNetwork?.let { cm.getLinkProperties(it) }?.privateDnsServerName
    }

    private companion object {
        const val VPN_CONSENT = 1
    }
}

fun formatNumber(n: Long): String = NumberFormat.getIntegerInstance().format(n)
