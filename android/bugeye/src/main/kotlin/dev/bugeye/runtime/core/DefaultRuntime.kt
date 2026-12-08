package dev.bugeye.runtime.core

import android.app.Application
import android.content.Context
import dev.bugeye.BugeyeConfig
import dev.bugeye.BugeyeIcon
import dev.bugeye.BugeyeRuntime
import dev.bugeye.FlagsListener
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.preferences.PreferenceStore
import dev.bugeye.runtime.crashes.CrashEntry
import dev.bugeye.runtime.events.EventEntry
import dev.bugeye.runtime.events.EventValues
import dev.bugeye.runtime.startup.LaunchSample
import dev.bugeye.runtime.webview.WebVisit
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.tools.CustomTool
import dev.bugeye.webview.NavigationPhase
import kotlinx.coroutines.flow.update

/** Buffers calls until [start] builds the hub, dropping the oldest past a count and size cap. */
internal class DefaultRuntime(
    val state: RuntimeState,
    private val maxPendingWeight: Long = MAX_PENDING_WEIGHT,
    private val hubFactory: (RuntimeState) -> RuntimeHub,
) : BugeyeRuntime {

    constructor(application: Application) : this(
        RuntimeState(application),
        MemoryBudget.forDevice(application, MAX_PENDING_WEIGHT),
        { BugeyeHub(application, it) },
    )

    private class Pending(val weight: Long, val call: (RuntimeHub) -> Unit)

    @Volatile
    private var hub: RuntimeHub? = null

    private val lock = Any()
    private val pending = ArrayDeque<Pending>()
    private var pendingWeight = 0L
    private var started = false

    /** Replays the buffer outside the lock. Calls arriving meanwhile queue for the next round. */
    fun start() {
        synchronized(lock) {
            if (started) return
            started = true
        }
        val created = hubFactory(state)
        val configAtStart = state.config
        created.start()
        while (true) {
            val batch = synchronized(lock) {
                if (pending.isEmpty()) {
                    hub = created
                    // A configure() that landed after the entry points read the config is applied now.
                    if (state.config !== configAtStart) created.applyConfig()
                    return
                }
                pending.toList().also {
                    pending.clear()
                    pendingWeight = 0L
                }
            }
            batch.forEach { it.call(created) }
        }
    }

    /** Chains to the handler that was installed first. */
    fun installCrashHandler() {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            if (state.config.captureUncaughtExceptions) {
                runCatching {
                    state.crashLog.add(
                        synchronous = true,
                        entry = CrashEntry(
                            kind = CrashEntry.Kind.UNCAUGHT,
                            type = throwable::class.java.simpleName,
                            message = throwable.message,
                            stackTrace = throwable.stackTraceToString(),
                            threadName = thread.name,
                            outcome = CrashEntry.Outcome.FATAL,
                        ),
                    )
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun dispatch(weight: Long = 0L, call: (RuntimeHub) -> Unit) {
        hub?.let { return call(it) }
        val ready = synchronized(lock) {
            hub ?: run {
                pending.addLast(Pending(weight, call))
                pendingWeight += weight
                // Keep the newest call even if it alone is over the byte budget.
                while (pending.size > MAX_PENDING || (pendingWeight > maxPendingWeight && pending.size > 1)) {
                    pendingWeight -= pending.removeFirst().weight
                }
                null
            }
        }
        ready?.let(call)
    }

    override fun configure(config: BugeyeConfig) {
        // Under the lock, so a configure racing start() is either seen by the entry points or replayed.
        val current = synchronized(lock) {
            state.config = config
            hub
        }
        current?.applyConfig()
    }

    override fun open(context: Context?) {
        hub?.open(context)
    }

    override fun close() {
        hub?.close()
    }

    override fun recordExchange(exchange: HttpExchange) = dispatch(weightOf(exchange)) { it.recordExchange(exchange) }

    override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) =
        dispatch { it.updateExchange(id, transform) }

    override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? =
        state.mockBook.resolve(method, url, headers)

    // Converted before dispatch: the caller may mutate its maps once this returns.
    override fun logEvent(
        name: String,
        properties: Map<String, Any?>,
        category: String?,
        source: String,
        meta: Map<String, Any?>,
        deliveries: List<EventDelivery>,
    ) {
        val entry = EventEntry.from(name, properties, category, source, meta, deliveries)
        dispatch { it.logEvent(entry) }
    }

    override fun setGlobalProperties(properties: Map<String, Any?>) {
        val values = EventValues.properties(properties)
        dispatch { it.setGlobalProperties(values) }
    }

    // Built here, not at dispatch: the thread name and stack are the caller's.
    override fun logError(throwable: Throwable, outcome: ErrorOutcome, message: String?) {
        val entry = CrashEntry(
            kind = CrashEntry.Kind.HANDLED,
            type = throwable::class.java.simpleName,
            message = message ?: throwable.message,
            stackTrace = throwable.stackTraceToString(),
            threadName = Thread.currentThread().name,
            outcome = when (outcome) {
                ErrorOutcome.REPORTED -> CrashEntry.Outcome.REPORTED
                ErrorOutcome.SUPPRESSED -> CrashEntry.Outcome.SUPPRESSED
            },
        )
        dispatch { it.logCrash(entry) }
    }

    override fun leaveBreadcrumb(message: String) {
        val entry = CrashEntry(
            kind = CrashEntry.Kind.BREADCRUMB,
            type = "Breadcrumb",
            message = message,
            stackTrace = null,
            threadName = Thread.currentThread().name,
            outcome = CrashEntry.Outcome.NONE,
        )
        dispatch { it.logCrash(entry) }
    }

    override fun registerFlags(flags: List<Flag>) = state.flagBoard.register(flags)

    override fun isEnabled(key: String): Boolean = state.flagBoard.isEnabled(key)

    override fun setFlag(key: String, enabled: Boolean) = state.flagBoard.set(key, enabled)

    override fun addFlagsListener(listener: FlagsListener): AutoCloseable = state.flagBoard.addListener(listener)

    override fun setLinks(links: List<DevLink>) {
        state.links.value = links
    }

    // A name registered again replaces its store, so a recreated DataStore never shows twice.
    override fun registerPreferenceStore(store: PreferenceStore) {
        state.preferenceStores.update { stores ->
            if (store in stores) stores else stores.filterNot { it.name == store.name } + store
        }
    }

    override fun registerTool(tool: CustomTool) = state.tools.register(tool)

    override fun unregisterTool(id: String) = state.tools.unregister(id)

    override fun setSectionIcon(title: String, icon: BugeyeIcon?) = state.tools.setSectionIcon(title, icon)

    override fun recordWebVisit(
        title: String,
        requestedUrl: String,
        loadedUrl: String,
        authToken: String,
        payload: String?,
        attributes: Map<String, String>,
    ) = recordWebVisit(title, requestedUrl, loadedUrl, authToken, payload, attributes, null)

    override fun recordWebVisit(
        title: String,
        requestedUrl: String,
        loadedUrl: String,
        authToken: String,
        payload: String?,
        attributes: Map<String, String>,
        owner: Any?,
    ) {
        val visit = WebVisit(title, requestedUrl, loadedUrl, attributes.toMap(), authToken, payload, owner = owner)
        dispatch { it.recordWebVisit(visit) }
    }

    override fun recordWebStorage(key: String, value: String, owner: Any?) =
        dispatch { it.recordWebStorage(key, value, owner) }

    override fun recordWebStorageCleared(owner: Any?) =
        dispatch { it.recordWebStorage(WebVisit.CLEAR_KEY, "cleared", owner) }

    override fun recordWebNavigation(url: String, phase: NavigationPhase, owner: Any?) =
        dispatch { it.recordWebNavigation(url, phase, owner) }

    override fun recordLaunchSample(metric: LaunchMetric, durationMillis: Long) {
        val sample = LaunchSample(metric, durationMillis, System.currentTimeMillis())
        dispatch { it.recordLaunchSample(sample) }
    }

    private companion object {
        const val MAX_PENDING = 256

        /** Caps buffered body characters, about 64 MB at two bytes each. */
        const val MAX_PENDING_WEIGHT = 32L * 1024 * 1024

        fun weightOf(exchange: HttpExchange): Long = bodyChars(exchange.requestBody) + bodyChars(exchange.responseBody)

        fun bodyChars(body: HttpExchange.BodyCapture): Long = when (body) {
            is HttpExchange.BodyCapture.Captured -> body.content.length.toLong()
            is HttpExchange.BodyCapture.Truncated -> body.content.length.toLong()
            is HttpExchange.BodyCapture.Incomplete -> body.content.length.toLong()
            is HttpExchange.BodyCapture.Binary -> body.base64?.length?.toLong() ?: 0L
            else -> 0L
        }
    }
}
