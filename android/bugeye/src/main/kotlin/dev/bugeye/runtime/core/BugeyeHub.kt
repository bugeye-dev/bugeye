package dev.bugeye.runtime.core

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import androidx.compose.ui.graphics.Color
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
import dev.bugeye.runtime.launcher.EntryPoints
import dev.bugeye.runtime.launcher.LauncherNotification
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

    private val entryPoints = EntryPoints(application)

    fun start() {
        instance = this
        LauncherNotification.createChannel(application)
        config.accent?.let { BugeyeTheme.accent = Color(it) }
        entryPoints.start(config)
    }

    /** Applies the settings that can change while running: the accent and every entry point. */
    fun applyConfig() {
        val current = config
        current.accent?.let { BugeyeTheme.accent = Color(it) }
        entryPoints.apply(current)
    }

    /** Posts the entry notification now, for after the user grants the notification permission. */
    fun refreshNotification() = entryPoints.refreshNotification()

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

    private fun ensureEntryNotificationVisible() {
        if (!config.showNotification) return
        val now = SystemClock.elapsedRealtime()
        if (now - lastVisibilityCheckAt < VISIBILITY_CHECK_INTERVAL_MS) return
        lastVisibilityCheckAt = now
        LauncherNotification.repostIfMissing(application)
    }

    companion object {
        @Volatile
        var instance: BugeyeHub? = null
            private set

        private const val VISIBILITY_CHECK_INTERVAL_MS = 2_000L
    }
}
