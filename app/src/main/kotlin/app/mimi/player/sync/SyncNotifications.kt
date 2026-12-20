package app.mimi.player.sync

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import app.mimi.player.MainActivity

internal class SyncNotifications(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)!!
    private val channelBlocked: Boolean get() =
        manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE

    val enabled: Boolean get() =
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
            manager.areNotificationsEnabled() && !channelBlocked

    fun openSettings() {
        val channel = manager.areNotificationsEnabled() && channelBlocked
        context.startActivity(Intent(if (channel) Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS
            else Settings.ACTION_APP_NOTIFICATION_SETTINGS)
            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            .putExtra(Settings.EXTRA_CHANNEL_ID, CHANNEL)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun prepare() {
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "资料库同步", NotificationManager.IMPORTANCE_LOW))
        manager.cancel(RESULT)
    }

    fun build(p: SyncProgress): Notification {
        val open = Intent(context, MainActivity::class.java).setAction(SyncForegroundService.SHOW)
        return Notification.Builder(context, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync)
            .setContentTitle(if (p.running) "${p.phase.title} · ${p.overall}%" else p.phase.title)
            .setContentText(when (p.phase) {
                Phase.COMPLETE -> p.summary
                Phase.FAILED -> p.reason
                else -> p.count
            })
            .setCategory(if (p.running) Notification.CATEGORY_PROGRESS else Notification.CATEGORY_STATUS)
            .setShowWhen(false)
            .apply { if (p.running) setProgress(100, p.overall, p.phase == Phase.QUEUED) }
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE))
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE)
            .setOngoing(p.running).setAutoCancel(!p.running).setOnlyAlertOnce(true).build()
    }

    fun publish(progress: SyncProgress) {
        if (!progress.running) manager.cancel(ID)
        if (enabled) manager.notify(if (progress.running) ID else RESULT, build(progress))
    }

    companion object {
        const val ID = 27877
        private const val RESULT = 27878
        private const val CHANNEL = "library-sync"
    }
}
