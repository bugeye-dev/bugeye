package dev.bugeye.runtime.core

import android.app.Application
import android.content.Context
import dev.bugeye.BugeyeConfig
import dev.bugeye.BugeyeRuntime
import dev.bugeye.FlagsListener
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.events.EventEntry
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchSample
import dev.bugeye.storage.PrefsSource
import dev.bugeye.webview.WebVisit

/**
 * The [BugeyeRuntime] the facade talks to. Attaching it is cheap: settings, flags, links and the
 * preferences source are held here, and everything else is buffered until [start] builds the
 * stores. The buffer is bounded; the oldest calls are dropped first.
 */
internal class DefaultRuntime(application: Application) : BugeyeRuntime {

    val state = RuntimeState(application)

    @Volatile
    private var hub: BugeyeHub? = null

    private val lock = Any()
    private val pending = ArrayDeque<(BugeyeHub) -> Unit>()

    /** Builds the stores and entry points, then replays what was buffered, in order. */
    fun start() {
        val created = BugeyeHub(state)
        synchronized(lock) {
            if (hub != null) return
            created.start()
            while (pending.isNotEmpty()) pending.removeFirst()(created)
            hub = created
        }
    }

    /** Records uncaught exceptions on their way to whichever handler was installed first. */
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
                        )
                    )
                }
            }
            previous?.uncaughtException(thread, throwable)
        }
    }

    private fun dispatch(call: (BugeyeHub) -> Unit) {
        hub?.let { return call(it) }
        synchronized(lock) {
            hub?.let { return call(it) }
            pending.addLast(call)
            if (pending.size > MAX_PENDING) pending.removeFirst()
        }
    }

    override fun configure(config: BugeyeConfig) {
        state.config = config
        hub?.applyConfig()
    }

    override fun open(context: Context?) {
        hub?.open(context)
    }

    override fun recordExchange(exchange: HttpExchange) = dispatch { it.recordExchange(exchange) }

    override fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange) =
        dispatch { it.updateExchange(id, transform) }

    override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? =
        state.mockBook.resolve(method, url, headers)

    override fun logEvent(entry: EventEntry) = dispatch { it.logEvent(entry) }

    override fun setGlobalProperties(properties: Map<String, String>) =
        dispatch { it.setGlobalProperties(properties) }

    override fun logCrash(entry: CrashEntry) = dispatch { it.logCrash(entry) }

    override fun registerFlags(flags: List<Flag>) = state.flagBoard.register(flags)

    override fun isEnabled(flag: Flag): Boolean = state.flagBoard.isEnabled(flag)

    override fun isEnabled(key: String): Boolean = state.flagBoard.isEnabled(key)

    override fun addFlagsListener(listener: FlagsListener): AutoCloseable =
        state.flagBoard.addListener(listener)

    override fun setLinks(links: List<DevLink>) {
        state.links.value = links
    }

    override fun setPrefsSource(source: PrefsSource) {
        state.prefsSource.value = source
    }

    override fun recordWebVisit(visit: WebVisit) = dispatch { it.recordWebVisit(visit) }

    override fun recordWebStorage(key: String, value: String) =
        dispatch { it.recordWebStorage(key, value) }

    override fun recordWebNavigation(url: String, phase: WebVisit.Phase) =
        dispatch { it.recordWebNavigation(url, phase) }

    override fun recordLaunchSample(sample: LaunchSample) = dispatch { it.recordLaunchSample(sample) }

    private companion object {
        const val MAX_PENDING = 256
    }
}
