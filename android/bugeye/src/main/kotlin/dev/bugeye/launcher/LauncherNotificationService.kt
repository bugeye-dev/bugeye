package dev.bugeye.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import dev.bugeye.R
import dev.bugeye.core.BugeyeHub

/**
 * Keeps the Bugeye entry-point notification on screen as a foreground-service notification.
 *
 * A foreground service is what makes it behave the right way: the user cannot swipe it away, and
 * it is torn down when the app task is removed from recents (see [onTaskRemoved]) or the process
 * dies. A plain notification would do neither — it stays swipeable and lingers after the process is
 * gone.
 */
internal class LauncherNotificationService : Service() {

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        LauncherNotification.createChannel(this)
        val notification = LauncherNotification.build(this)
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        val promoted = runCatching {
            ServiceCompat.startForeground(this, LauncherNotification.NOTIFICATION_ID, notification, type)
        }.isSuccess
        if (!promoted) {
            // Foreground promotion was blocked (e.g. a background start). Still surface the entry
            // point as an ordinary notification — just without the sticky guarantee — then stop.
            runCatching {
                NotificationManagerCompat.from(this)
                    .notify(LauncherNotification.NOTIFICATION_ID, notification)
            }
            stopSelf()
        }
        // Nothing to rebuild if the system kills us for memory; the next app launch re-posts it.
        return START_NOT_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // The whole point: vanish when the app is swiped out of recents.
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}

/** Builds the entry-point notification and its channel, shared by the service and its fallback. */
internal object LauncherNotification {

    const val CHANNEL_ID = "bugeye"
    const val NOTIFICATION_ID = 0x0DE7
    private const val REQUEST_CODE = 0x0DE7

    fun createChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Bugeye",
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            description = "Entry point for the in-app developer tools"
            setShowBadge(false)
        }
        context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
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
            .setContentText("Tap to open")
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setVisibility(Notification.VISIBILITY_SECRET)
            .build()
    }
}
