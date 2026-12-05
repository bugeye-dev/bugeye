package dev.bugeye.runtime.core

import dev.bugeye.webview.NavigationPhase
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import dev.bugeye.BugeyeConfig
import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.JsonValue
import dev.bugeye.links.DevLink
import dev.bugeye.network.HttpExchange
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.export.ExportLifecycle
import dev.bugeye.runtime.events.EventLog
import dev.bugeye.runtime.events.GlobalProperties
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import dev.bugeye.runtime.launcher.EntryPoints
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.network.TrafficLog
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.webview.WebTrail
import dev.bugeye.runtime.startup.LaunchSample
import dev.bugeye.runtime.storage.PrefsSource
import dev.bugeye.runtime.webview.WebVisit
import kotlinx.coroutines.flow.StateFlow

/**
 * Owns the tools' lifetime inside the host app: holds every store, posts the entry notification
 * and launches the UI. Built once, after `Application.onCreate`, by [DefaultRuntime].
 */
internal class BugeyeHub(private val application: Application, private val state: RuntimeState) : RuntimeHub {

    val traffic = TrafficLog()
    val eventLog = EventLog()
    val globalProperties = GlobalProperties()
    val launchStats = LaunchStats(application)
    val webTrail = WebTrail(application)

    val mockBook: MockBook get() = state.mockBook
    val crashLog: CrashLog get() = state.crashLog
    val flagBoard: FlagBoard get() = state.flagBoard
    val links: StateFlow<List<DevLink>> get() = state.links
    val prefsSource: StateFlow<PrefsSource?> get() = state.prefsSource
    val config: BugeyeConfig get() = state.config

    private val entryPoints = EntryPoints(application, onBackground = ::flushStores)

    /** The app left the foreground: write what the coalescing stores still hold. */
    private fun flushStores() {
        webTrail.flush()
        launchStats.flush()
    }

    override fun start() {
        instance = this
        config.accent?.let { BugeyeTheme.accent = Color(it) }
        entryPoints.start(config)
        ExportLifecycle.onStart(application)
    }

    /** Applies the settings that can change while running: the accent and every entry point. */
    override fun applyConfig() {
        val current = config
        current.accent?.let { BugeyeTheme.accent = Color(it) }
        entryPoints.apply(current)
    }

    /** Posts the entry notification now, for after the user grants the notification permission. */
    fun refreshNotification() = entryPoints.refreshNotification()

    private val mainThread = MainThreadHop.toMainLooper()

    /** Opens the tools. Any thread: the work happens on the main thread, where the activity state lives. */
    override fun open(context: Context?) = mainThread.run { openNow(context) }

    /** Closes the tools. Any thread: the activity is finished on the main thread. */
    override fun close() = mainThread.run { BugeyeHostActivity.current?.finish() }

    private fun openNow(context: Context?) {
        val host = context ?: application
        ExportLifecycle.onToolsOpening(application, host as? Activity ?: entryPoints.hostActivity)
        host.startActivity(
            Intent(host, BugeyeHostActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    override fun recordExchange(exchange: HttpExchange) {
        traffic.add(exchange)
    }

    override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) {
        traffic.update(id, transform)
    }

    override fun logEvent(entry: EventEntry) {
        eventLog.add(entry)
    }

    override fun setGlobalProperties(properties: Map<String, JsonValue>) {
        globalProperties.set(properties)
    }

    override fun logCrash(entry: CrashEntry) {
        crashLog.add(entry)
    }

    override fun recordLaunchSample(sample: LaunchSample) {
        launchStats.add(sample)
    }

    override fun recordWebVisit(visit: WebVisit) {
        webTrail.open(visit)
    }

    override fun recordWebStorage(key: String, value: String) {
        webTrail.addLocalStorage(key, value)
    }

    override fun recordWebNavigation(url: String, phase: NavigationPhase) {
        webTrail.addNavigation(url, phase)
    }

    companion object {
        @Volatile
        var instance: BugeyeHub? = null
            private set
    }
}
