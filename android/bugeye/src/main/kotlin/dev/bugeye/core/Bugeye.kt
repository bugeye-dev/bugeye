package dev.bugeye.core

import android.content.Context
import androidx.compose.ui.graphics.Color
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.events.EventEntry
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchSample
import dev.bugeye.storage.PrefsSource
import dev.bugeye.theme.BugeyeTheme
import dev.bugeye.webview.WebVisit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Public entry point of the library.
 *
 * Every call is null-safe and cheap before [install] has run, so host code can call these
 * unconditionally. The library installs itself at process start through an `androidx.startup`
 * initializer; call [install] yourself only to pass a [BugeyeConfig], or remove the initializer
 * from your manifest to control exactly when it starts.
 */
object Bugeye {

    @Volatile
    private var hub: BugeyeHub? = null

    /** True once the tools are running in this process. Hot paths can check this before building records. */
    val isInstalled: Boolean get() = hub != null

    /** Accent colour for every screen. Defaults to teal (`#2DD4BF`). */
    var accent: Color
        get() = BugeyeTheme.accent
        set(value) {
            BugeyeTheme.accent = value
        }

    /** Starts the tools. Safe to call more than once; later calls only apply [config]. */
    fun install(context: Context, config: BugeyeConfig = BugeyeConfig()) {
        val current = hub
        if (current != null) {
            current.configure(config)
            return
        }
        synchronized(this) {
            val existing = hub
            if (existing != null) {
                existing.configure(config)
                return
            }
            val created = BugeyeHub(context.applicationContext as android.app.Application)
            hub = created
            created.configure(config)
            created.start()
        }
    }

    /** Applies [config] to an already installed instance. */
    fun configure(config: BugeyeConfig) {
        hub?.configure(config)
    }

    /** Brings the tools UI to the foreground. */
    fun open(context: Context? = null) {
        hub?.open(context)
    }

    // ---- Network ----

    /** Records a completed (or failed) HTTP call. [dev.bugeye.network.NetworkCapture] calls this for you. */
    fun recordExchange(exchange: HttpExchange) {
        hub?.recordExchange(exchange)
    }

    internal fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) {
        hub?.updateExchange(id, transform)
    }

    /** The canned result for this call, or null to let it reach the network. */
    fun resolveMock(method: String, url: String): MockOutcome? = hub?.resolveMock(method, url)

    // ---- Events ----

    /** Records an event with no renaming or filtering. */
    fun logEvent(
        name: String,
        properties: Map<String, Any?> = emptyMap(),
        destinations: List<String> = emptyList(),
    ) {
        hub?.logEvent(EventEntry.plain(name, properties, destinations))
    }

    /** Records an event where the declared and sent forms differ. */
    fun logEvent(entry: EventEntry) {
        hub?.logEvent(entry)
    }

    /**
     * Publishes the full set of properties your SDK merges onto every event after capture. Pass the
     * complete snapshot each time; it replaces the previous one.
     */
    fun setGlobalProperties(properties: Map<String, Any?>) {
        hub?.setGlobalProperties(properties.mapValues { it.value.toString() })
    }

    // ---- Crashes ----

    /** Records a handled error. */
    fun logCrash(throwable: Throwable, outcome: CrashEntry.Outcome = CrashEntry.Outcome.REPORTED) {
        hub?.logCrash(
            CrashEntry(
                kind = CrashEntry.Kind.HANDLED,
                type = throwable::class.java.simpleName,
                message = throwable.message,
                stackTrace = throwable.stackTraceToString(),
                threadName = Thread.currentThread().name,
                outcome = outcome,
            )
        )
    }

    /** Records a prebuilt crash, error or breadcrumb. */
    fun logCrash(entry: CrashEntry) {
        hub?.logCrash(entry)
    }

    /** Records a breadcrumb: a note that explains what led up to a later crash. */
    fun leaveBreadcrumb(message: String) {
        hub?.logCrash(
            CrashEntry(
                kind = CrashEntry.Kind.BREADCRUMB,
                type = "Breadcrumb",
                message = message,
                stackTrace = null,
                threadName = Thread.currentThread().name,
                outcome = CrashEntry.Outcome.NONE,
            )
        )
    }

    // ---- Flags ----

    /** Adds flags to the Flags screen. Registering a key twice replaces the earlier definition. */
    fun registerFlags(vararg flags: Flag) {
        synchronized(this) { pendingFlags += flags }
        hub?.flagBoard?.register(flags.toList())
    }

    /** Keys of the flags currently switched on; always empty before install. Collect it to react to toggles. */
    val enabledFlags: StateFlow<Set<String>>
        get() = hub?.flagBoard?.enabled ?: NO_FLAGS

    fun isEnabled(flag: Flag): Boolean = flag.key in enabledFlags.value

    fun isEnabled(key: String): Boolean = key in enabledFlags.value

    // ---- Links ----

    /** Supplies the list shown by the link launcher. Each entry is opened as an `ACTION_VIEW` intent. */
    fun setLinks(links: List<DevLink>) {
        pendingLinks = links
        hub?.setLinks(links)
    }

    // ---- Storage ----

    /** Supplies the key-value store shown by the preferences editor. */
    fun setPrefsSource(source: PrefsSource) {
        pendingPrefs = source
        hub?.setPrefsSource(source)
    }

    // ---- WebView ----

    /** Opens a WebView visit that later local-storage writes and navigations attach to. */
    fun recordWebVisit(visit: WebVisit) {
        hub?.recordWebVisit(visit)
    }

    fun recordWebStorage(key: String, value: String) {
        hub?.recordWebStorage(key, value)
    }

    fun recordWebNavigation(url: String, phase: WebVisit.Phase) {
        hub?.recordWebNavigation(url, phase)
    }

    // ---- Launch timing ----

    fun recordLaunchSample(sample: dev.bugeye.startup.LaunchSample) {
        hub?.recordLaunchSample(sample)
    }

    // Registrations made before install are replayed when the hub starts.
    internal val pendingFlags = mutableListOf<Flag>()
    internal var pendingLinks: List<DevLink> = emptyList()
    internal var pendingPrefs: PrefsSource? = null

    private val NO_FLAGS: StateFlow<Set<String>> = MutableStateFlow(emptySet())
}
