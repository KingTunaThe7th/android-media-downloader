package dev.mediagrab.work

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.mediagrab.MainActivity
import dev.mediagrab.R

/** Notification channels, foreground-service notifications and completion alerts. */
class Notifications(private val context: Context) {

    fun ensureChannels() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return

        val downloads = NotificationChannel(
            CHANNEL_DOWNLOADS,
            context.getString(R.string.channel_downloads),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = context.getString(R.string.channel_downloads_desc)
            setShowBadge(false)
        }

        val overlay = NotificationChannel(
            CHANNEL_OVERLAY,
            context.getString(R.string.channel_overlay),
            NotificationManager.IMPORTANCE_MIN,
        ).apply {
            description = context.getString(R.string.channel_overlay_desc)
            setShowBadge(false)
        }

        manager.createNotificationChannels(listOf(downloads, overlay))
    }

    fun canPostNotifications(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
    }

    fun progressNotification(
        notificationId: Int,
        title: String,
        text: String,
        percent: Int?,
        indeterminate: Boolean = false,
        ongoing: Boolean = true,
    ): Notification {
        val builder = NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(ongoing)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(contentIntent())

        if (indeterminate) {
            builder.setProgress(0, 0, true)
        } else if (percent != null) {
            builder.setProgress(100, percent.coerceIn(0, 100), false)
        }

        return builder.build()
    }

    fun completionNotification(notificationId: Int, title: String, text: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_DOWNLOADS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(contentIntent())
            .build()

    fun overlayNotification(text: String): Notification =
        NotificationCompat.Builder(context, CHANNEL_OVERLAY)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(context.getString(R.string.app_name))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setContentIntent(contentIntent())
            .build()

    @SuppressLint("MissingPermission") // canPostNotifications() is checked immediately above
    fun notify(notificationId: Int, notification: Notification) {
        if (!canPostNotifications()) return
        runCatching { NotificationManagerCompat.from(context).notify(notificationId, notification) }
    }

    fun cancel(notificationId: Int) {
        runCatching { NotificationManagerCompat.from(context).cancel(notificationId) }
    }

    private fun contentIntent(): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    companion object {
        const val CHANNEL_DOWNLOADS = "downloads"
        const val CHANNEL_OVERLAY = "overlay"

        /** Notification ids for downloads start here to stay clear of the overlay notification. */
        const val DOWNLOAD_NOTIFICATION_BASE = 1000
        const val OVERLAY_NOTIFICATION_ID = 42

        fun idFor(downloadId: Long): Int = DOWNLOAD_NOTIFICATION_BASE + (downloadId % 100_000).toInt()
    }
}
