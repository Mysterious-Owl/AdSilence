package com.adsilence

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.os.Handler
import android.os.Looper

/** Keeps everything that shows the on/off state in step with the VPN. */
object QuickControls {
    private val main = Handler(Looper.getMainLooper())

    /** Set by the main screen while it is visible. */
    var onChange: (() -> Unit)? = null

    fun refresh(context: Context) {
        main.post {
            ShieldTile.listening?.render()
            onChange?.invoke()
            StatusNotification.update(context)
        }
        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = manager.getAppWidgetIds(ComponentName(context, ShieldWidget::class.java))
        ids.forEach { ShieldWidget.show(context, manager, it) }
    }
}
