package com.adsilence

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build

/**
 * Android requires a notification from a service that keeps running. From Android 13 on it stays
 * hidden, because the app does not ask for permission to show it; before that it is minimised.
 */
object StatusNotification {
    private const val CHANNEL = "background"
    private const val ID = 1
    private var shown: Protection? = null // main thread only

    fun show(service: Service) {
        createChannel(service)
        val state = currentState(service)
        val notification = build(service, state)
        shown = state
        if (Build.VERSION.SDK_INT >= 34) {
            service.startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            service.startForeground(ID, notification)
        }
    }

    /** Corrects the text when the state changed while the service keeps running. */
    @SuppressLint("NotificationPermission", "MissingPermission") // without it, Android just does not show it
    fun update(context: Context) {
        val active = AdVpnService.running || AdVpnService.pausedUntil != 0L
        val state = currentState(context)
        if (!active || state == shown) return
        shown = state
        context.getSystemService(NotificationManager::class.java).notify(ID, build(context, state))
    }

    /** The service shows its notification just before the VPN is up. */
    private fun currentState(context: Context) =
        Protection.now(context).takeIf { AdVpnService.running || it == Protection.PAUSED } ?: Protection.STARTING

    fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE,
    )

    private fun createChannel(context: Context) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.deleteNotificationChannel("status") // up to 1.4, more prominent
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_name), NotificationManager.IMPORTANCE_MIN),
        )
    }

    private fun build(context: Context, state: Protection): Notification {
        fun action(title: Int, intent: PendingIntent) =
            Notification.Action.Builder(null, context.getString(title), intent).build()
        fun service(id: Int, intent: Intent) = PendingIntent.getService(context, id, intent, PendingIntent.FLAG_IMMUTABLE)
        val paused = state == Protection.PAUSED
        val choosePause = Intent(context, PauseActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(context.getString(if (paused) R.string.notification_paused else state.title))
            .setContentText(context.getString(R.string.notification_text))
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .addAction(
                if (paused) action(R.string.resume, service(2, Intent(context, AdVpnService::class.java)))
                else action(R.string.pause, PendingIntent.getActivity(context, 3, choosePause, PendingIntent.FLAG_IMMUTABLE)),
            )
            .addAction(action(R.string.turn_off, service(1, AdVpnService.stopIntent(context))))
            .build()
    }
}
