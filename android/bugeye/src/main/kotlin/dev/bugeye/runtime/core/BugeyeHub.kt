package dev.bugeye.runtime.core

import android.annotation.SuppressLint
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.compose.ui.graphics.Color
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.bugeye.BugeyeConfig
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.events.EventEntry
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.events.EventLog
import dev.bugeye.runtime.events.GlobalProperties
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import dev.bugeye.runtime.launcher.LauncherNotification
import dev.bugeye.runtime.launcher.LauncherNotificationService
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.network.TrafficLog
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.webview.WebTrail
import dev.bugeye.startup.LaunchSample
import dev.bugeye.storage.PrefsSource
import dev.bugeye.webview.WebVisit
import kotlinx.coroutines.flow.StateFlow

/**
 * Owns the tools' lifetime inside the host app: holds every store, posts the entry notification
 * and launches the UI. Built once, after `Application.onCreate`, by [DefaultRuntime].
 */
internal class BugeyeHub(private val state: RuntimeState) {

    private val application = state.application

    val traffic = TrafficLog()
    val mockBook = MockBook(application)
    val eventLog = EventLog()
    val globalProperties = GlobalProperties()
    val launchStats = LaunchStats(application)
    val webTrail = WebTrail(application)

    val crashLog: CrashLog get() = state.crashLog
    val flagBoard: FlagBoard get() = state.flagBoard
    val links: StateFlow<List<DevLink>> get() = state.links
    val prefsSource: StateFlow<PrefsSource?> get() = state.prefsSource
    val config: BugeyeConfig get() = state.config

    @Volatile
    private var lastVisibilityCheckAt = 0L

    private var notificationOn = false

    fun start() {
        instance = this
        LauncherNotification.createChannel(application)
        applyConfig()
    }

    /** Applies the settings that can change while running: the accent and the notification. */
    fun applyConfig() {
        val current = config
        current.accent?.let { BugeyeTheme.accent = Color(it) }
        synchronized(this) {
            if (current.showNotification == notificationOn) return
            notificationOn = current.showNotification
        }
        if (current.showNotification) startEntryNotification() else stopEntryNotification()
    }

    fun open(context: Context?) {
        val host = context ?: application
        host.startActivity(
            Intent(host, BugeyeHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun recordExchange(exchange: HttpExchange) {
        traffic.add(exchange)
        ensureEntryNotificationVisible()
    }

    fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) {
        traffic.update(id, transform)
    }

    fun resolveMock(method: String, url: String): MockOutcome? = mockBook.resolve(method, url)

    fun logEvent(entry: EventEntry) {
        eventLog.add(entry)
    }

    fun setGlobalProperties(properties: Map<String, String>) {
        globalProperties.set(properties)
    }

    fun logCrash(entry: CrashEntry) {
        crashLog.add(entry)
    }

    fun recordLaunchSample(sample: LaunchSample) {
        launchStats.add(sample)
    }

    fun recordWebVisit(visit: WebVisit) {
        webTrail.open(visit)
        ensureEntryNotificationVisible()
    }

    fun recordWebStorage(key: String, value: String) {
        webTrail.addLocalStorage(key, value)
    }

    fun recordWebNavigation(url: String, phase: WebVisit.Phase) {
        webTrail.addNavigation(url, phase)
    }

    @SuppressLint("MissingPermission")
    private fun startEntryNotification() {
        val started = runCatching {
            ContextCompat.startForegroundService(
                application,
                Intent(application, LauncherNotificationService::class.java),
            )
        }.isSuccess
        if (started) return

        runCatching {
            NotificationManagerCompat.from(application)
                .notify(LauncherNotification.NOTIFICATION_ID, LauncherNotification.build(application))
        }.onFailure {
            Log.d(TAG, "notification not posted: ${it.message}")
        }
    }

    private fun stopEntryNotification() {
        runCatching { application.stopService(Intent(application, LauncherNotificationService::class.java)) }
        NotificationManagerCompat.from(application).cancel(LauncherNotification.NOTIFICATION_ID)
    }

    @SuppressLint("MissingPermission")
    private fun ensureEntryNotificationVisible() {
        if (!config.showNotification) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVisibilityCheckAt < VISIBILITY_CHECK_INTERVAL_MS) return
        lastVisibilityCheckAt = now

        // Active notifications can only be listed from API 23; older releases keep what was posted.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val manager = ContextCompat.getSystemService(application, NotificationManager::class.java) ?: return
        val alreadyShown = runCatching {
            manager.activeNotifications.any { it.id == LauncherNotification.NOTIFICATION_ID }
        }.getOrDefault(false)
        if (alreadyShown) return

        runCatching {
            NotificationManagerCompat.from(application)
                .notify(LauncherNotification.NOTIFICATION_ID, LauncherNotification.build(application))
        }.onFailure {
            Log.d(TAG, "notification re-post failed: ${it.message}")
        }
    }

    companion object {
        @Volatile
        var instance: BugeyeHub? = null
            private set

        private const val TAG = "Bugeye"
        private const val VISIBILITY_CHECK_INTERVAL_MS = 2_000L
    }
}
