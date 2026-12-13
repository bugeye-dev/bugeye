package dev.bugeye.runtime.core

import android.app.Activity
import android.app.ActivityOptions
import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.View
import dev.bugeye.BugeyeAppearance
import dev.bugeye.BugeyeConfig
import dev.bugeye.links.DevLink
import dev.bugeye.network.HttpExchange
import dev.bugeye.preferences.PreferenceStore
import dev.bugeye.runtime.bridge.BridgeController
import dev.bugeye.runtime.bridge.BridgeIdentity
import dev.bugeye.runtime.bridge.BridgeSources
import dev.bugeye.runtime.bridge.SharedBridgeSwitch
import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.EventLog
import dev.bugeye.runtime.events.GlobalProperties
import dev.bugeye.runtime.events.JsonValue
import dev.bugeye.runtime.export.BugeyeBuild
import dev.bugeye.runtime.export.ExportFiles
import dev.bugeye.runtime.export.ExportLifecycle
import dev.bugeye.runtime.export.SessionManifest
import dev.bugeye.runtime.export.SessionSnapshot
import dev.bugeye.runtime.flags.FlagBoard
import dev.bugeye.runtime.launcher.BubbleOrigin
import dev.bugeye.runtime.launcher.BubblePosition
import dev.bugeye.runtime.launcher.BugeyeHostActivity
import dev.bugeye.runtime.launcher.EarlyLifecycle
import dev.bugeye.runtime.launcher.EntryIo
import dev.bugeye.runtime.launcher.EntryPoints
import dev.bugeye.runtime.launcher.PanelRequest
import dev.bugeye.runtime.mocking.MockBook
import dev.bugeye.runtime.network.TrafficLog
import dev.bugeye.runtime.perf.ExitRecorder
import dev.bugeye.runtime.perf.FreezeWatchdog
import dev.bugeye.runtime.perf.HostFrameRate
import dev.bugeye.runtime.perf.PerfAttention
import dev.bugeye.runtime.perf.PerfMonitor
import dev.bugeye.runtime.persist.BugeyeStorage
import dev.bugeye.runtime.startup.LaunchSample
import dev.bugeye.runtime.startup.LaunchStats
import dev.bugeye.runtime.storage.PrefsSource
import dev.bugeye.runtime.theme.AppearanceStore
import dev.bugeye.runtime.theme.BugeyeMotion
import dev.bugeye.runtime.theme.BugeyeTheme
import dev.bugeye.runtime.theme.HostAccent
import dev.bugeye.runtime.tools.ToolRegistry
import dev.bugeye.runtime.tools.ToolRunner
import dev.bugeye.runtime.webview.WebTrail
import dev.bugeye.runtime.webview.WebVisit
import dev.bugeye.webview.NavigationPhase
import kotlinx.coroutines.flow.StateFlow

internal class BugeyeHub(private val application: Application, private val state: RuntimeState) : RuntimeHub {

    val traffic = TrafficLog(byteBudget = MemoryBudget.forDevice(application, TrafficLog.DEFAULT_BYTE_BUDGET))
    val eventLog = EventLog()
    val globalProperties = GlobalProperties()
    val launchStats = LaunchStats(application)
    val webTrail = WebTrail(application)
    val perf by lazy { PerfMonitor() }
    val hostFrames = HostFrameRate()
    val perfAttention by lazy { PerfAttention.of(application) }

    val mockBook: MockBook get() = state.mockBook
    val crashLog: CrashLog get() = state.crashLog
    val flagBoard: FlagBoard get() = state.flagBoard
    val links: StateFlow<List<DevLink>> get() = state.links
    val prefsSource: StateFlow<PrefsSource?> get() = state.prefsSource
    val preferenceStores: StateFlow<List<PreferenceStore>> get() = state.preferenceStores
    val config: BugeyeConfig get() = state.config
    val tools: ToolRegistry get() = state.tools
    val toolRunner = ToolRunner()

    val bridge = BridgeController(
        directory = BugeyeStorage.directory(application),
        switch = SharedBridgeSwitch(BugeyeStorage.uiPreferences(application)),
        configDefault = { config.aiBridge },
        onApprovalNeeded = { open(null) },
        sources = BridgeSources(
            traffic = traffic,
            events = eventLog,
            crashes = crashLog,
            flags = flagBoard,
            mocks = mockBook,
            snapshot = { SessionSnapshot.current(this) },
            app = { SessionManifest.App.current(application) },
            device = { SessionManifest.Device.current() },
            exportDir = { ExportFiles.directory(application) },
            identity = {
                BridgeIdentity(
                    platform = "android",
                    appId = application.packageName,
                    appVersion = SessionManifest.App.current(application).version ?: "unknown",
                    bugeyeVersion = BugeyeBuild.VERSION,
                    device = Build.MODEL.orEmpty().ifEmpty { "unknown" },
                )
            },
        ),
    )

    private val entryPoints = EntryPoints(application, onBackground = ::flushStores)
    private val appearance = AppearanceStore(BugeyeStorage.uiPreferences(application))
    private var appearanceChosen = false

    /** Flushes the coalescing stores, since the process may be killed in the background. */
    private fun flushStores() {
        webTrail.flush()
        launchStats.flush()
    }

    override fun start() {
        instance = this
        refreshAccent(entryPoints.hostActivity)
        // Read off the main thread, like the rest of start; a choice made in the meantime wins.
        EntryIo.run {
            val saved = appearance.chosen
            mainThread.run { if (!appearanceChosen) BugeyeTheme.choose(saved) }
        }
        entryPoints.start(config)
        FreezeWatchdog.install(application, crashLog, EarlyLifecycle.snapshot(), hostFrames)
        ExitRecorder.start(application, crashLog)
        ExportLifecycle.onStart(application)
        PanelWarmup.schedule(application)
        bridge.refresh()
    }

    /** Any thread: the host activity set is main-only, so the work hops. */
    override fun applyConfig() = mainThread.run {
        val current = config
        refreshAccent(entryPoints.hostActivity)
        entryPoints.apply(current)
        bridge.refresh()
    }

    /** Resolves the accent for the screen about to show; the tools' own activity has no host theme. */
    fun refreshAccent(front: Activity?) {
        val host = if (config.accent ==
            null
        ) {
            HostAccent.read(front?.takeUnless { it is BugeyeHostActivity }, application)
        } else {
            null
        }
        BugeyeTheme.resolveAccent(config.accent, host)
        BugeyeTheme.resolveNight(front?.takeUnless { it is BugeyeHostActivity } ?: application, config.appearance)
    }

    /** Saves the toggle's [choice] and applies it at once. */
    fun chooseAppearance(choice: BugeyeAppearance) {
        appearanceChosen = true
        appearance.chosen = choice
        BugeyeTheme.choose(choice)
    }

    fun refreshNotification() = entryPoints.refreshNotification()

    private val mainThread = MainThreadHop.toMainLooper()

    /** Any thread. The work hops to the main thread, where the activity state lives. */
    override fun open(context: Context?) = mainThread.run {
        BubbleOrigin.clear()
        PanelRequest.pending = null
        openNow(context)
    }

    override fun close() = mainThread.run { BugeyeHostActivity.current?.finish() }

    private fun openNow(context: Context?, options: Bundle? = null) {
        val host = context ?: application
        refreshAccent(host as? Activity ?: entryPoints.hostActivity)
        ExportLifecycle.onToolsOpening(application, host as? Activity ?: entryPoints.hostActivity)
        host.startActivity(
            Intent(host, BugeyeHostActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(BugeyeHostActivity.EXTRA_CAPTURED, true),
            options,
        )
    }

    /** Opens the panel growing out of [bubble], which sits at [position]; the panel closes back into it. */
    fun openFromBubble(host: Activity, bubble: View, position: BubblePosition) {
        if (BugeyeMotion.reduced(host)) {
            BubbleOrigin.clear()
            openNow(host)
            return
        }
        BubbleOrigin.open(position)
        val grow = ActivityOptions.makeScaleUpAnimation(bubble, 0, 0, bubble.width, bubble.height)
        openNow(host, grow.toBundle())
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

    override fun recordWebStorage(key: String, value: String, owner: Any?) {
        webTrail.addLocalStorage(key, value, owner)
    }

    override fun recordWebNavigation(url: String, phase: NavigationPhase, owner: Any?) {
        webTrail.addNavigation(url, phase, owner)
    }

    companion object {
        @Volatile
        var instance: BugeyeHub? = null
            private set
    }
}
