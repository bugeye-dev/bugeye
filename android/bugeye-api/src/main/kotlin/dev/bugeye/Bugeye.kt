package dev.bugeye

import android.app.Activity
import android.content.Context
import dev.bugeye.api.BuildConfig
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.startup.LaunchTimer
import dev.bugeye.webview.NavigationPhase
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Public entry point of the library.
 *
 * Add this artifact with `implementation` and the `bugeye` runtime with `debugImplementation`. In
 * a build without the runtime the tools-facing calls here (events, crashes, network, WebView
 * records, [open]) are cheap no-ops, and [isEnabled] returns each flag's declared default, so host
 * code can call the facade unconditionally. This artifact depends only on `androidx.annotation`
 * and the Kotlin standard library; the launch-timing and WebView helpers it carries do their small
 * jobs in every build.
 *
 * The runtime starts itself at process start through an `androidx.startup` initializer, in the
 * app's main process only (the process named after the package) and only in debuggable builds. In
 * other processes the facade stays a silent no-op. Set options with [configure] from
 * `Application.onCreate`. There is no manual start: removing the runtime's initializer from your
 * manifest turns Bugeye off. To do that, add
 * `<meta-data android:name="dev.bugeye.runtime.launcher.BugeyeStartup" tools:node="remove" />` inside the
 * `androidx.startup.InitializationProvider` entry (or remove the whole provider).
 *
 * Registrations made before the runtime is attached are kept and handed over when it attaches.
 * When no runtime is on the classpath (a release build), flag definitions are kept so their
 * defaults keep working, and everything else (listeners, links) is dropped, so nothing registered
 * here can hold on to an `Activity`.
 *
 * ```kotlin
 * class App : Application() {
 *     override fun onCreate() {
 *         LaunchTimer.install(this, MainActivity::class.java)
 *         super.onCreate()
 *         Bugeye.configure { accent(0xFF2DD4BF.toInt()); badgeText("QA") }
 *         Bugeye.registerFlags(Flag("new_checkout", "New checkout", defaultEnabled = true))
 *         Bugeye.setLinks(listOf(DevLink("Cart", "myapp://cart")))
 *     }
 * }
 *
 * Bugeye.logEvent("purchase", mapOf("amount" to 19.99, "items" to listOf("a", "b")))
 * Bugeye.logError(exception, ErrorOutcome.SUPPRESSED)
 * ```
 */
public object Bugeye {

    private val lock = Any()

    @Volatile
    private var runtime: BugeyeRuntime? = null

    /**
     * Whether a runtime can ever attach, decided once: its startup initializer is on the classpath.
     * Without it nothing but flag defaults is kept.
     */
    private val runtimePresent: Boolean
        get() = runtimePresentCache ?: runCatching { Class.forName(RUNTIME_MARKER_CLASS) }.isSuccess
            .also { runtimePresentCache = it }

    @Volatile
    private var runtimePresentCache: Boolean? = null

    private var pendingConfig: BugeyeConfig? = null
    private val flagDefaults = HashMap<String, Boolean>()
    private val pendingFlags = LinkedHashMap<String, Flag>()
    private val pendingFlagStates = LinkedHashMap<String, Boolean>()
    private var pendingLinks: List<DevLink>? = null
    private val flagRegistrations = CopyOnWriteArrayList<FlagsRegistration>()

    /** The version of this Bugeye build. Exported sessions record it. */
    @JvmStatic
    public val version: String get() = BuildConfig.BUGEYE_VERSION

    /** True once the runtime is attached. Hot paths can check this before building records. */
    @JvmStatic
    public val isInstalled: Boolean get() = runtime != null

    /** Applies [config]. Safe to call at any time; later calls replace earlier ones. */
    @JvmStatic
    public fun configure(config: BugeyeConfig) {
        synchronized(lock) {
            pendingConfig = config
            runtime?.configure(config)
        }
    }

    /**
     * Builds a [BugeyeConfig] with [block] and applies it, as in
     * `Bugeye.configure { accent(color); badgeText("QA") }`. Settings the block leaves out keep their
     * defaults, not what an earlier call set.
     */
    @JvmStatic
    @JvmSynthetic
    public fun configure(block: BugeyeConfig.Builder.() -> Unit) {
        configure(BugeyeConfig.Builder().apply(block).build())
    }

    /** Closes the tools if they are open. Does nothing otherwise. */
    @JvmStatic
    public fun close() {
        runtime?.close()
    }

    /** Brings the tools UI to the foreground. */
    @JvmStatic
    @JvmOverloads
    public fun open(context: Context? = null) {
        runtime?.open(context)
    }

    /** Connects the runtime and hands over everything registered so far. Called by the runtime. */
    @BugeyeInternalApi
    @JvmStatic
    public fun attachRuntime(runtime: BugeyeRuntime) {
        synchronized(lock) {
            this.runtime = runtime
            runtimePresentCache = true
            pendingConfig?.let(runtime::configure)
            if (pendingFlags.isNotEmpty()) runtime.registerFlags(pendingFlags.values.toList())
            pendingFlagStates.forEach { (key, enabled) -> runtime.setFlag(key, enabled) }
            pendingLinks?.let(runtime::setLinks)
            flagRegistrations.forEach { it.attach(runtime) }
        }
    }

    // ---- Network ----

    /** Records a completed (or failed) HTTP call. The OkHttp integration calls this for you. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordExchange(exchange: HttpExchange) {
        runtime?.recordExchange(exchange)
    }

    /** Replaces the recorded call with [id] by [transform] of it. */
    @BugeyeInternalApi
    @JvmStatic
    public fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) {
        runtime?.updateExchange(id, transform)
    }

    /**
     * What to do with this call, or null to let it reach the network untouched. [headers] are the
     * request's headers as sent, in order.
     */
    @BugeyeInternalApi
    @JvmStatic
    @JvmOverloads
    public fun resolveMock(method: String, url: String, headers: List<Pair<String, String>> = emptyList()): MockOutcome? =
        runtime?.resolveMock(method, url, headers)

    // ---- Events ----

    /**
     * Records an event.
     *
     * Values in [properties] and [meta] keep their type: strings, numbers, booleans, null, maps,
     * lists, arrays, `Date` and `Instant`; anything else is recorded as its `toString()`.
     * Containers nest to 4 levels, deeper ones become JSON text.
     *
     * @param category Optional grouping label, such as the event's class.
     * @param source `"app"`, or the name of the analytics SDK adapter that reported it.
     * @param meta SDK data that is not an event property, such as a distinct id.
     * @param deliveries What each destination received, when it differs from the event.
     */
    @JvmStatic
    @JvmOverloads
    public fun logEvent(
        name: String,
        properties: Map<String, Any?> = emptyMap(),
        category: String? = null,
        source: String = "app",
        meta: Map<String, Any?> = emptyMap(),
        deliveries: List<EventDelivery> = emptyList(),
    ) {
        runtime?.logEvent(name, properties, category, source, meta, deliveries)
    }

    /**
     * Publishes the full set of properties your SDK merges onto every event after capture. Pass the
     * complete snapshot each time; it replaces the previous one.
     */
    @JvmStatic
    public fun setGlobalProperties(properties: Map<String, Any?>) {
        runtime?.setGlobalProperties(properties)
    }

    // ---- Crashes ----

    /**
     * Records a handled error: one the app caught and carried on from, or reported elsewhere.
     * [outcome] says which, and shows in the crash log. [message] replaces the throwable's own
     * message when given, for example to add context the exception does not carry. Uncaught
     * exceptions are recorded for you; do not pass them here.
     */
    @JvmStatic
    @JvmOverloads
    public fun logError(
        throwable: Throwable,
        outcome: ErrorOutcome = ErrorOutcome.REPORTED,
        message: String? = null,
    ) {
        runtime?.logError(throwable, outcome, message)
    }

    /** Records a breadcrumb: a note that explains what led up to a later crash. */
    @JvmStatic
    public fun leaveBreadcrumb(message: String) {
        runtime?.leaveBreadcrumb(message)
    }

    // ---- Flags ----

    /** Adds flags to the Flags screen. Registering a key twice replaces the earlier definition. */
    @JvmStatic
    public fun registerFlags(vararg flags: Flag) {
        synchronized(lock) {
            flags.forEach {
                flagDefaults[it.key] = it.defaultEnabled
                if (runtimePresent) pendingFlags[it.key] = it
            }
            runtime?.registerFlags(flags.toList())
        }
    }

    /**
     * Whether the registered flag with this [key] is switched on; false for an unknown key.
     * Callable from any thread. Right after launch it may wait up to one second for the saved choices to load.
     */
    @JvmStatic
    public fun isEnabled(key: String): Boolean {
        val current = runtime
        if (current != null) return current.isEnabled(key)
        return synchronized(lock) { flagDefaults[key] } ?: false
    }

    /**
     * Switches the flag with this [key] from code, as if it was toggled on the Flags screen. The
     * choice is saved and flag listeners are called. Does nothing in a build without the runtime.
     */
    @JvmStatic
    public fun setFlag(key: String, enabled: Boolean) {
        if (!runtimePresent) return
        synchronized(lock) {
            val current = runtime
            if (current != null) current.setFlag(key, enabled) else pendingFlagStates[key] = enabled
        }
    }

    /**
     * Calls [listener] each time a flag is toggled. Close the result to stop listening. Nothing
     * is delivered while no runtime is attached.
     */
    @JvmStatic
    public fun addFlagsListener(listener: FlagsListener): AutoCloseable {
        if (!runtimePresent) return AutoCloseable { }
        val registration = FlagsRegistration(listener)
        synchronized(lock) {
            flagRegistrations += registration
            runtime?.let(registration::attach)
        }
        return registration
    }

    // ---- Links ----

    /** Supplies the list shown by the link launcher. Each entry is opened as an `ACTION_VIEW` intent. */
    @JvmStatic
    public fun setLinks(links: List<DevLink>) {
        if (!runtimePresent) return
        synchronized(lock) {
            pendingLinks = links
            runtime?.setLinks(links)
        }
    }

    // ---- WebView ----

    /** Opens a WebView visit that later local-storage writes and navigations attach to. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebVisit(
        title: String,
        requestedUrl: String,
        loadedUrl: String,
        authToken: String,
        payload: String?,
        attributes: Map<String, String>,
    ) {
        runtime?.recordWebVisit(title, requestedUrl, loadedUrl, authToken, payload, attributes)
    }

    /** Records a `localStorage` write against the newest WebView visit. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebStorage(key: String, value: String) {
        runtime?.recordWebStorage(key, value)
    }

    /** Records a `localStorage.clear()` against the newest WebView visit. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebStorageCleared() {
        runtime?.recordWebStorageCleared()
    }

    /** Records a page navigation against the newest WebView visit. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebNavigation(url: String, phase: NavigationPhase) {
        runtime?.recordWebNavigation(url, phase)
    }

    // ---- Launch timing ----

    /**
     * Marks the screen the user was waiting for as fully drawn, once its content is on screen.
     * Timed on the next drawn frame. Needs `LaunchTimer.install` in `Application.onCreate`.
     */
    @JvmStatic
    public fun markFullyDrawn(activity: Activity?) {
        LaunchTimer.markFullyDrawn(activity)
    }

    /** Records one measured launch. `LaunchTimer` calls this for you. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordLaunchSample(metric: LaunchMetric, durationMillis: Long) {
        runtime?.recordLaunchSample(metric, durationMillis)
    }

    /** Back to the state of a fresh process, with [runtimePresent] decided by the test. */
    internal fun resetForTest(runtimePresent: Boolean) {
        synchronized(lock) {
            runtime = null
            runtimePresentCache = runtimePresent
            pendingConfig = null
            flagDefaults.clear()
            pendingFlags.clear()
            pendingFlagStates.clear()
            pendingLinks = null
            flagRegistrations.clear()
        }
    }

    private const val RUNTIME_MARKER_CLASS = "dev.bugeye.runtime.launcher.BugeyeStartup"

    private class FlagsRegistration(private val listener: FlagsListener) : AutoCloseable {
        private var handle: AutoCloseable? = null

        fun attach(runtime: BugeyeRuntime) {
            handle = runtime.addFlagsListener(listener)
        }

        override fun close() {
            synchronized(lock) {
                flagRegistrations -= this
                handle?.close()
                handle = null
            }
        }
    }
}
