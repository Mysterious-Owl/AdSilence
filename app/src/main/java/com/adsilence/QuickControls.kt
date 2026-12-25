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
import android.view.View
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
        ids.forEach { ShieldWidget.show(context, manager, it) }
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

/** On/off, pause and blocking strength. Widgets cannot hold a slider, so each strength is a button. */
class ShieldWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        ids.forEach { show(context, manager, it) }
        if (Prefs(context).startOnBoot) AdVpnService.recover(context)
    }

    override fun onAppWidgetOptionsChanged(context: Context, manager: AppWidgetManager, id: Int, options: Bundle) =
        show(context, manager, id)

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_STRENGTH) return super.onReceive(context, intent)
        val chosen = Strength.entries.getOrNull(intent.getIntExtra(EXTRA_STRENGTH, -1)) ?: return
        val prefs = Prefs(context)
        if (chosen == prefs.strength) return
        prefs.strength = chosen
        QuickControls.refresh(context)
        // Without the VPN nothing keeps the app alive long enough, so leave the work to a job.
        if (AdVpnService.running) ListUpdater.updateInBackground(context) else UpdateJob.fetchMissing(context)
    }

    companion object {
        private const val ACTION_STRENGTH = "com.adsilence.STRENGTH"
        private const val EXTRA_STRENGTH = "strength"
        private const val TWO_ROWS_DP = 110
        private const val FLAGS = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        private val STEPS = listOf(R.id.step_relaxed, R.id.step_balanced, R.id.step_strong, R.id.step_maximum)

        fun show(context: Context, manager: AppWidgetManager, id: Int) {
            // In portrait. Unknown for a moment after the widget was added.
            val height = manager.getAppWidgetOptions(id).getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)
            manager.updateAppWidget(id, views(context, tall = height == 0 || height >= TWO_ROWS_DP))
        }

        private fun views(context: Context, tall: Boolean): RemoteViews {
            val on = AdVpnService.running
            val paused = AdVpnService.pausedUntil != 0L
            val toggle = if (on) {
                PendingIntent.getService(context, 1, AdVpnService.stopIntent(context), FLAGS)
            } else {
                PendingIntent.getActivity(context, 3, Intent(context, TurnOnActivity::class.java), FLAGS)
            }
            val pause = if (paused) {
                PendingIntent.getForegroundService(context, 4, Intent(context, AdVpnService::class.java), FLAGS)
            } else {
                PendingIntent.getService(context, 5, AdVpnService.pauseIntent(context), FLAGS)
            }
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), FLAGS)
            val today = formatNumber(Stats.today().blocked)
            val status = if (on) R.string.widget_on else if (paused) R.string.widget_paused else R.string.widget_off
            return RemoteViews(context.packageName, R.layout.widget).apply {
                setInt(R.id.widget_power, "setBackgroundResource", if (on) R.drawable.widget_on else R.drawable.widget_off)
                setContentDescription(R.id.widget_power, context.getString(if (on) R.string.turn_off else R.string.turn_on))
                setTextViewText(R.id.widget_status, context.getString(status))
                setTextViewText(R.id.widget_count, context.getString(R.string.widget_count, today))
                setOnClickPendingIntent(R.id.widget_power, toggle)
                setOnClickPendingIntent(R.id.widget_text, open)

                setViewVisibility(R.id.widget_pause, if (on || paused) View.VISIBLE else View.GONE)
                setImageViewResource(R.id.widget_pause, if (paused) R.drawable.ic_resume else R.drawable.ic_pause)
                setContentDescription(R.id.widget_pause, context.getString(if (paused) R.string.resume else R.string.pause))
                setOnClickPendingIntent(R.id.widget_pause, pause)

                setViewVisibility(R.id.widget_steps, if (tall) View.VISIBLE else View.GONE)
                val current = Prefs(context).strength.ordinal
                STEPS.forEachIndexed { i, step ->
                    val selected = i == current
                    setInt(step, "setBackgroundResource", if (selected) R.drawable.step_on else 0)
                    setTextColor(step, context.getColor(if (selected) R.color.on_accent else R.color.text))
                    val choose = Intent(context, ShieldWidget::class.java)
                        .setAction(ACTION_STRENGTH).putExtra(EXTRA_STRENGTH, i)
                    setOnClickPendingIntent(step, PendingIntent.getBroadcast(context, 10 + i, choose, FLAGS))
                }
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
