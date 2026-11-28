package com.tripwire.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.tripwire.app.MainActivity
import com.tripwire.app.R
import com.tripwire.app.system.Permissions

object WatchNotifications {

    private const val CHANNEL_WATCHER = "watcher"
    private const val CHANNEL_ALERTS = "alerts"
    const val ID_WATCHER = 1
    private const val ID_RESTORE = 2

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java) ?: return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_WATCHER, "Protection status", NotificationManager.IMPORTANCE_MIN).apply {
                description = "Shown while Tripwire is guarding your apps."
                setShowBadge(false)
            },
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Protection alerts", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Tells you when protection stopped and needs your attention."
            },
        )
    }

    /** The persistent notification. Tapping opens Status. No pause action. */
    fun watcher(context: Context, text: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_WATCHER)
            .setSmallIcon(R.drawable.ic_stat_tripwire)
            .setContentTitle(text)
            .setContentIntent(openApp(context))
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()

    fun update(context: Context, text: String) {
        if (!Permissions.hasNotifications(context)) return
        context.getSystemService(NotificationManager::class.java)?.notify(ID_WATCHER, watcher(context, text))
    }

    /** Shown when the watcher stopped (permission revoked, or a restart was refused). */
    fun showRestore(context: Context) {
        if (!Permissions.hasNotifications(context)) return
        val n = NotificationCompat.Builder(context, CHANNEL_ALERTS)
            .setSmallIcon(R.drawable.ic_stat_tripwire)
            .setContentTitle("Protection is off")
            .setContentText("Tap to restore protection")
            .setContentIntent(openApp(context))
            .setAutoCancel(true)
            .build()
        context.getSystemService(NotificationManager::class.java)?.notify(ID_RESTORE, n)
    }

    fun clearRestore(context: Context) {
        context.getSystemService(NotificationManager::class.java)?.cancel(ID_RESTORE)
    }

    private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}
