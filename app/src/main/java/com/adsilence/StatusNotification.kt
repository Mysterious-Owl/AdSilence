package com.adsilence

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

    fun show(service: Service) {
        createChannel(service)
        val notification = build(service, paused = AdVpnService.pausedUntil != 0L)
        if (Build.VERSION.SDK_INT >= 34) {
            service.startForeground(ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SYSTEM_EXEMPTED)
        } else {
            service.startForeground(ID, notification)
        }
    }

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

    private fun build(context: Context, paused: Boolean): Notification {
        fun action(id: Int, title: Int, intent: Intent) = Notification.Action.Builder(
            null, context.getString(title), PendingIntent.getService(context, id, intent, PendingIntent.FLAG_IMMUTABLE),
        ).build()
        val title = if (paused) R.string.notification_paused else R.string.notification_title
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_logo)
            .setContentTitle(context.getString(title))
            .setContentText(context.getString(R.string.notification_text))
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .addAction(
                if (paused) action(2, R.string.resume, Intent(context, AdVpnService::class.java))
                else action(3, R.string.pause, AdVpnService.pauseIntent(context)),
            )
            .addAction(action(1, R.string.turn_off, AdVpnService.stopIntent(context)))
            .build()
    }
}
