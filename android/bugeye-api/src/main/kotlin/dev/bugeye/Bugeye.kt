package dev.bugeye

import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import dev.bugeye.api.BuildConfig
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.preferences.PreferenceStore
import dev.bugeye.preferences.SharedPreferencesStore
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.startup.LaunchTimer
import dev.bugeye.webview.NavigationPhase
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Public entry point. Every call is a no-op in a build without the `bugeye` runtime.
 * The runtime starts itself, in the main process of debuggable builds only.
 */
public object Bugeye {

    private val lock = Any()

    @Volatile
    private var runtime: BugeyeRuntime? = null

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
    private val pendingStores = LinkedHashMap<String, PreferenceStore>()
    private val flagRegistrations = CopyOnWriteArrayList<FlagsRegistration>()

    /** The version of this Bugeye build. Exported sessions record it. */
    @JvmStatic
    public val version: String get() = BuildConfig.BUGEYE_VERSION

    /** True once the runtime is attached. */
    @JvmStatic
    public val isInstalled: Boolean get() = runtime != null

    /** Applies [config], replacing any earlier one. Safe to call at any time. */
    @JvmStatic
    public fun configure(config: BugeyeConfig) {
        synchronized(lock) {
            pendingConfig = config
            runtime?.configure(config)
        }
    }

    /** Builds a [BugeyeConfig] with [block] and applies it. Unset options go back to defaults. */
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

    /** Connects the runtime and hands over everything registered so far. */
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
            pendingStores.values.forEach(runtime::registerPreferenceStore)
            flagRegistrations.forEach { it.attach(runtime) }
        }
    }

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

    /** The mock to apply to this call, or null to let it through. [headers] are in sent order. */
    @BugeyeInternalApi
    @JvmStatic
    @JvmOverloads
    public fun resolveMock(
        method: String,
        url: String,
        headers: List<Pair<String, String>> = emptyList(),
    ): MockOutcome? = runtime?.resolveMock(method, url, headers)

    /**
     * Records an event. Unsupported value types are stored as their `toString()`.
     * Containers nest to 4 levels, deeper ones become JSON text.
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

    /** Publishes the properties your SDK adds to every event. Each call replaces the last. */
    @JvmStatic
    public fun setGlobalProperties(properties: Map<String, Any?>) {
        runtime?.setGlobalProperties(properties)
    }

    /** Records a handled error. Uncaught exceptions are recorded for you, so don't pass them. */
    @JvmStatic
    @JvmOverloads
    public fun logError(throwable: Throwable, outcome: ErrorOutcome = ErrorOutcome.REPORTED, message: String? = null) {
        runtime?.logError(throwable, outcome, message)
    }

    /** Records a note that explains what led up to a later crash. */
    @JvmStatic
    public fun leaveBreadcrumb(message: String) {
        runtime?.leaveBreadcrumb(message)
    }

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
     * Whether the flag with this [key] is on, or false if unknown. Callable from any thread.
     * Right after launch it can block up to one second while saved choices load.
     */
    @JvmStatic
    public fun isEnabled(key: String): Boolean {
        val current = runtime
        if (current != null) return current.isEnabled(key)
        return synchronized(lock) { flagDefaults[key] } ?: false
    }

    /** Toggles the flag as if from the Flags screen. No-op in a build without the runtime. */
    @JvmStatic
    public fun setFlag(key: String, enabled: Boolean) {
        if (!runtimePresent) return
        synchronized(lock) {
            val current = runtime
            if (current != null) current.setFlag(key, enabled) else pendingFlagStates[key] = enabled
        }
    }

    /** Calls [listener] on the main thread after each toggle; close the result to stop. */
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

    /** Sets the entries of the link launcher, each opened as an `ACTION_VIEW` intent. */
    @JvmStatic
    public fun setLinks(links: List<DevLink>) {
        if (!runtimePresent) return
        synchronized(lock) {
            pendingLinks = links
            runtime?.setLinks(links)
        }
    }

    /** Lists [store] on the Preferences screen. Without the runtime it returns at once and keeps nothing. */
    @BugeyeInternalApi
    @JvmStatic
    public fun registerPreferenceStore(store: PreferenceStore) {
        if (!runtimePresent) return
        synchronized(lock) {
            pendingStores[store.name] = store
            runtime?.registerPreferenceStore(store)
        }
    }

    /**
     * Lists [prefs] as [name] on the Preferences screen, live and editable. An `EncryptedSharedPreferences`
     * shows decrypted; pass its file name as [name] to hide the raw encrypted entries.
     * Without the runtime it returns at once and keeps nothing.
     */
    @JvmStatic
    public fun registerSharedPreferences(name: String, prefs: SharedPreferences) {
        if (!runtimePresent) return
        registerPreferenceStore(SharedPreferencesStore(name, prefs))
    }

    /** Opens a WebView visit that later storage writes and navigations attach to. */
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

    /** Opens a WebView visit bound to [owner], the web view that will load it. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebVisit(
        title: String,
        requestedUrl: String,
        loadedUrl: String,
        authToken: String,
        payload: String?,
        attributes: Map<String, String>,
        owner: Any?,
    ) {
        runtime?.recordWebVisit(title, requestedUrl, loadedUrl, authToken, payload, attributes, owner)
    }

    /** Records a `localStorage` write against the visit of the WebView [owner]. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebStorage(key: String, value: String, owner: Any?) {
        runtime?.recordWebStorage(key, value, owner)
    }

    /** Records a `localStorage.clear()` against the visit of the WebView [owner]. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebStorageCleared(owner: Any?) {
        runtime?.recordWebStorageCleared(owner)
    }

    /** Records a page navigation against the visit of the WebView [owner]. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordWebNavigation(url: String, phase: NavigationPhase, owner: Any?) {
        runtime?.recordWebNavigation(url, phase, owner)
    }

    /** Marks the screen the user waited for as fully drawn, and tells Play Console on the first call. */
    @JvmStatic
    public fun markFullyDrawn(activity: Activity?) {
        if (!runtimePresent) return
        LaunchTimer.markFullyDrawn(activity)
    }

    /** Records one measured launch. `LaunchTimer` calls this for you. */
    @BugeyeInternalApi
    @JvmStatic
    public fun recordLaunchSample(metric: LaunchMetric, durationMillis: Long) {
        runtime?.recordLaunchSample(metric, durationMillis)
    }

    internal fun resetForTest(runtimePresent: Boolean) {
        synchronized(lock) {
            runtime = null
            runtimePresentCache = runtimePresent
            pendingConfig = null
            flagDefaults.clear()
            pendingFlags.clear()
            pendingFlagStates.clear()
            pendingLinks = null
            pendingStores.clear()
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
