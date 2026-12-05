package dev.bugeye.core

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.crashes.CrashLog
import dev.bugeye.events.EventEntry
import dev.bugeye.events.EventLog
import dev.bugeye.events.GlobalProperties
import dev.bugeye.flags.FlagBoard
import dev.bugeye.launcher.BugeyeHostActivity
import dev.bugeye.launcher.LauncherNotification
import dev.bugeye.launcher.LauncherNotificationService
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockBook
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.TrafficLog
import dev.bugeye.startup.LaunchSample
import dev.bugeye.startup.LaunchStats
import dev.bugeye.storage.PrefsSource
import dev.bugeye.theme.BugeyeTheme
import dev.bugeye.webview.WebTrail
import dev.bugeye.webview.WebVisit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Owns the tools' lifetime inside the host app: holds every store, posts the entry notification
 * and launches the UI. Reached from the outside only through [Bugeye].
 */
internal class BugeyeHub(private val application: Application) {

    val traffic = TrafficLog()
    val mockBook = MockBook(application)
    val eventLog = EventLog()
    val globalProperties = GlobalProperties()
    val crashLog = CrashLog(application)
    val launchStats = LaunchStats(application)
    val webTrail = WebTrail(application)
    val flagBoard = FlagBoard(application)

    private val _links = MutableStateFlow<List<DevLink>>(Bugeye.pendingLinks)
    val links: StateFlow<List<DevLink>> = _links.asStateFlow()

    private val _prefsSource = MutableStateFlow(Bugeye.pendingPrefs)
    val prefsSource: StateFlow<PrefsSource?> = _prefsSource.asStateFlow()

    @Volatile
    var config: BugeyeConfig = BugeyeConfig()
        private set

    @Volatile
    private var lastVisibilityCheckAt = 0L

    @Volatile
    private var crashHandlerInstalled = false

    fun start() {
        instance = this
        synchronized(Bugeye) { flagBoard.register(Bugeye.pendingFlags.toList()) }
        LauncherNotification.createChannel(application)
        if (config.showNotification) startEntryNotification()
    }

    fun configure(newConfig: BugeyeConfig) {
        config = newConfig
        newConfig.accent?.let { BugeyeTheme.accent = it }
        if (newConfig.captureUncaughtExceptions) installCrashHandler()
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

    fun setLinks(links: List<DevLink>) {
        _links.value = links
    }

    fun setPrefsSource(source: PrefsSource) {
        _prefsSource.value = source
    }

    /** Chains the previously installed uncaught-exception handler after recording the crash. */
    private fun installCrashHandler() {
        if (crashHandlerInstalled) return
        crashHandlerInstalled = true
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching {
                crashLog.add(
                    CrashEntry(
                        kind = CrashEntry.Kind.UNCAUGHT,
                        type = throwable::class.java.simpleName,
                        message = throwable.message,
                        stackTrace = throwable.stackTraceToString(),
                        threadName = thread.name,
                        outcome = CrashEntry.Outcome.FATAL,
                    )
                )
            }
            previous?.uncaughtException(thread, throwable)
        }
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

    @SuppressLint("MissingPermission")
    private fun ensureEntryNotificationVisible() {
        if (!config.showNotification) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVisibilityCheckAt < VISIBILITY_CHECK_INTERVAL_MS) return
        lastVisibilityCheckAt = now

        val manager = application.getSystemService(NotificationManager::class.java) ?: return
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
        internal var instance: BugeyeHub? = null
            private set

        private const val TAG = "Bugeye"
        private const val VISIBILITY_CHECK_INTERVAL_MS = 2_000L
    }
}
