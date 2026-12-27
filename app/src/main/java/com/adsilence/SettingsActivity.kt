package com.adsilence

import android.app.Activity
import android.app.AlertDialog
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.format.DateUtils
import android.view.View
import android.widget.Switch

/** Everything that is set once and then left alone. */
class SettingsActivity : Activity() {
    private val handler = Handler(Looper.getMainLooper())
    private val refresher = object : Runnable {
        override fun run() {
            refresh()
            handler.postDelayed(this, 1000)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.settings)
        onClick(R.id.back) { finish() }
        onClick(R.id.app_update) { Updates.tap(this) }
        Updates.checkDaily(this)
        onClick(R.id.dns) { chooseDns() }
        onClick(R.id.update) {
            ListUpdater.updateInBackground(this)
            refresh()
        }
        onClick(R.id.open_sources) { open(SourcesActivity::class.java) }
        onClick(R.id.add_tile) { addTile() }
        onClick(R.id.add_widget) { addWidget() }
        onSwitch(R.id.boot, Prefs(this).startOnBoot) { Prefs(this).startOnBoot = it }
        onSwitch(R.id.strict_dns, Prefs(this).strictDns) {
            Prefs(this).strictDns = it
            AdVpnService.restartIfRunning(this)
        }
        onSwitch(R.id.block_bypass, Prefs(this).blockDnsBypass) {
            Prefs(this).blockDnsBypass = it
            ListUpdater.updateInBackground(this) // also restarts the VPN
            refresh()
        }
        onClick(R.id.strength_info) { explain(R.string.strength, R.string.strength_info) }
        onClick(R.id.dns_info) { explain(R.string.dns_name, R.string.dns_info) }
        onClick(R.id.strict_dns_info) { explain(R.string.strict_dns, R.string.strict_dns_info) }
        onClick(R.id.block_bypass_info) { explain(R.string.block_bypass, R.string.block_bypass_info) }
    }

    private fun onSwitch(id: Int, initially: Boolean, action: (Boolean) -> Unit) = findViewById<Switch>(id).run {
        isChecked = initially
        setOnCheckedChangeListener { _, on -> action(on) }
    }

    override fun onResume() {
        super.onResume()
        QuickControls.onChange = ::refresh
        handler.post(refresher)
    }

    override fun onPause() {
        QuickControls.onChange = null
        handler.removeCallbacks(refresher)
        super.onPause()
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

    private fun refresh() {
        setText(R.id.app_update_status, Updates.status(this))
        val provider = Prefs(this).dnsProvider
        setText(
            R.id.dns,
            when {
                provider == DnsProvider.NETWORK -> getString(R.string.dns_off)
                AdVpnService.encryptionUnavailable -> dnsProblem(this)
                else -> getString(R.string.dns_on, getString(provider.title))
            },
        )
        findViewById<View>(R.id.strict_dns).isEnabled = provider != DnsProvider.NETWORK
        setText(R.id.lists, listStatus())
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

    companion object {
        /** For when [AdVpnService.encryptionUnavailable]. */
        fun dnsProblem(context: Context) =
            context.getString(if (Prefs(context).strictDns) R.string.dns_strict_failed else R.string.dns_fell_back)
    }
}
