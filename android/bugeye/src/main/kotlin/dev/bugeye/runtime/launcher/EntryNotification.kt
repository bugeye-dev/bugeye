package dev.bugeye.runtime.launcher

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.bugeye.runtime.R
import dev.bugeye.runtime.core.BugeyeHub

/**
 * The ongoing "Bugeye" notification that opens the tools. A plain notification: no foreground
 * service, so adopters need no Play Console declaration. Android 14 lets users swipe ongoing
 * notifications away, so [repostIfMissing] puts it back when the app returns to the foreground.
 */
internal object LauncherNotification {

    const val CHANNEL_ID = "bugeye"
    const val NOTIFICATION_ID = 0x0DE7
    private const val REQUEST_CODE = 0x0DE7
    private const val TAG = "Bugeye"

    /** True when posting can work: below Android 13 always, from 13 only once the permission is granted. */
    fun hasPermission(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED

    /** Posts the notification, silently doing nothing if the permission or the user's settings forbid it. */
    @SuppressLint("MissingPermission")
    fun post(context: Context) {
        if (!hasPermission(context)) return
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return
        createChannel(context)
        runCatching { manager.notify(NOTIFICATION_ID, build(context)) }
            .onFailure { Log.d(TAG, "notification not posted: ${it.message}") }
    }

    fun cancel(context: Context) {
        NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
    }

    /** Re-posts the notification if the user dismissed it while the app was in the background. */
    fun repostIfMissing(context: Context) {
        if (!hasPermission(context)) return
        // Active notifications can only be listed from API 23; older releases keep what was posted.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val manager = ContextCompat.getSystemService(context, NotificationManager::class.java) ?: return
        val shown = runCatching {
            manager.activeNotifications.any { it.id == NOTIFICATION_ID }
        }.getOrDefault(false)
        if (!shown) post(context)
    }

    fun createChannel(context: Context) {
        val channel = NotificationChannelCompat.Builder(CHANNEL_ID, NotificationManagerCompat.IMPORTANCE_LOW)
            .setName("Bugeye")
            .setDescription("Entry point for the in-app developer tools")
            .setShowBadge(false)
            .build()
        NotificationManagerCompat.from(context).createNotificationChannel(channel)
    }

    fun build(context: Context): Notification {
        val label = BugeyeHub.instance?.config?.buildLabel
        val title = if (label.isNullOrBlank()) "Bugeye" else "Bugeye · $label"
        val contentIntent = PendingIntent.getActivity(
            context,
            REQUEST_CODE,
            Intent(context, BugeyeHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_bugeye_status)
            .setContentTitle(title)
            .setContentText("Tap to open the debug tools")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_SECRET)
            .build()
    }
}
