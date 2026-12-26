package com.adsilence

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.RemoteViews

/** On/off, pause and blocking strength. Widgets cannot hold a slider, so each strength is a button. */
class ShieldWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        if (Prefs(context).startOnBoot) AdVpnService.recover(context)
        ids.forEach { show(context, manager, it) }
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
            val state = Protection.now(context)
            val on = AdVpnService.running
            val paused = state == Protection.PAUSED
            val toggle = if (on) {
                PendingIntent.getService(context, 1, AdVpnService.stopIntent(context), FLAGS)
            } else {
                PendingIntent.getActivity(context, 3, Intent(context, TurnOnActivity::class.java), FLAGS)
            }
            val pause = if (paused) {
                PendingIntent.getForegroundService(context, 4, Intent(context, AdVpnService::class.java), FLAGS)
            } else {
                PendingIntent.getActivity(context, 5, Intent(context, PauseActivity::class.java), FLAGS)
            }
            val open = PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), FLAGS)
            val today = formatNumber(Stats.today().blocked)
            val status = when {
                state == Protection.BLOCKING -> R.string.widget_on
                paused -> R.string.widget_paused
                state.needsAttention -> R.string.widget_not_blocking
                else -> R.string.widget_off
            }
            val detail = when {
                paused -> Pause.backOnAt(context)
                state.needsAttention -> context.getString(state.short)
                else -> context.getString(R.string.widget_count, today)
            }
            val background = when {
                state == Protection.BLOCKING -> R.drawable.widget_on
                state.needsAttention -> R.drawable.widget_warning
                else -> R.drawable.widget_off
            }
            return RemoteViews(context.packageName, R.layout.widget).apply {
                setInt(R.id.widget_power, "setBackgroundResource", background)
                setContentDescription(R.id.widget_power, context.getString(if (on) R.string.turn_off else R.string.turn_on))
                setTextViewText(R.id.widget_status, context.getString(status))
                setTextViewText(R.id.widget_count, detail)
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
