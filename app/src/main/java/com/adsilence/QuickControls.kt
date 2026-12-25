package com.adsilence

import android.annotation.SuppressLint
import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import android.widget.Toast

/** Keeps everything that shows the on/off state in step with the VPN. */
object QuickControls {
    private val main = Handler(Looper.getMainLooper())

    /** Set by the main screen while it is visible. */
    var onChange: (() -> Unit)? = null

    fun refresh(context: Context) {
        main.post {
            ShieldTile.listening?.render()
            onChange?.invoke()
        }
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, ShieldWidget::class.java))
        if (ids.isNotEmpty()) manager.updateAppWidget(ids, ShieldWidget.views(context))
    }
}

class ShieldTile : TileService() {
    override fun onStartListening() {
        listening = this
        render()
    }

    override fun onStopListening() {
        listening = null
    }

    override fun onDestroy() {
        if (listening === this) listening = null
        super.onDestroy()
    }

    override fun onClick() {
        when {
            AdVpnService.running -> AdVpnService.stop(this)
            VpnService.prepare(this) == null -> AdVpnService.start(this)
            else -> askForPermission()
        }
    }

    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun askForPermission() {
        val intent = Intent(this, TurnOnActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 3, intent, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION") startActivityAndCollapse(intent)
        }
    }

    fun render() {
        val tile = qsTile ?: return
        val on = AdVpnService.running
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = getString(if (on) R.string.tile_on else R.string.tile_off)
        tile.updateTile()
    }

    companion object {
        /** Set only while the Quick Settings panel is open. */
        @SuppressLint("StaticFieldLeak")
        var listening: ShieldTile? = null
    }
}

class ShieldWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        manager.updateAppWidget(ids, views(context))
        if (Prefs(context).startOnBoot) AdVpnService.recover(context)
    }

    companion object {
        fun views(context: Context): RemoteViews {
            val on = AdVpnService.running
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            val toggle = if (on) {
                PendingIntent.getService(context, 1, AdVpnService.stopIntent(context), flags)
            } else {
                PendingIntent.getActivity(context, 3, Intent(context, TurnOnActivity::class.java), flags)
            }
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), flags)
            val today = formatNumber(Stats.today().blocked)
            return RemoteViews(context.packageName, R.layout.widget).apply {
                setInt(R.id.widget_power, "setBackgroundResource", if (on) R.drawable.widget_on else R.drawable.widget_off)
                setContentDescription(R.id.widget_power, context.getString(if (on) R.string.turn_off else R.string.turn_on))
                setTextViewText(R.id.widget_status, context.getString(if (on) R.string.widget_on else R.string.widget_off))
                setTextViewText(R.id.widget_count, context.getString(R.string.widget_count, today))
                setOnClickPendingIntent(R.id.widget_power, toggle)
                setOnClickPendingIntent(R.id.widget_text, open)
            }
        }
    }
}

/**
 * Invisible screen that turns protection on, asking for VPN permission if needed. The check
 * lives here, not in the widget, because VpnService.prepare() disconnects any other VPN.
 */
class TurnOnActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // still waiting for the permission dialog
        val consent = VpnService.prepare(this)
        if (consent != null) startActivityForResult(consent, 1) else turnOn()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK) turnOn() else {
            Toast.makeText(this, R.string.vpn_denied, Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun turnOn() {
        AdVpnService.start(this)
        finish()
    }
}
