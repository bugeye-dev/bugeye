package dev.bugeye

import android.content.Context
import dev.bugeye.crashes.CrashEntry
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchSample
import dev.bugeye.storage.PrefsSource
import dev.bugeye.webview.WebVisit

/**
 * What the `bugeye` runtime artifact provides behind the [Bugeye] facade. Without a runtime
 * attached, every facade call does nothing.
 */
@BugeyeInternalApi
public interface BugeyeRuntime {
    public fun configure(config: BugeyeConfig)
    public fun open(context: Context?)

    public fun recordExchange(exchange: HttpExchange)
    public fun updateExchange(id: Long, transform: (HttpExchange) -> HttpExchange)
    public fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome?

    public fun logEvent(
        name: String,
        properties: Map<String, Any?>,
        category: String?,
        source: String,
        meta: Map<String, Any?>,
        deliveries: List<EventDelivery>,
    )
    public fun setGlobalProperties(properties: Map<String, Any?>)
    public fun logCrash(entry: CrashEntry)

    public fun registerFlags(flags: List<Flag>)
    public fun isEnabled(flag: Flag): Boolean
    public fun isEnabled(key: String): Boolean
    public fun addFlagsListener(listener: FlagsListener): AutoCloseable

    public fun setLinks(links: List<DevLink>)
    public fun setPrefsSource(source: PrefsSource)

    public fun recordWebVisit(visit: WebVisit)
    public fun recordWebStorage(key: String, value: String)
    public fun recordWebNavigation(url: String, phase: WebVisit.Phase)
    public fun recordLaunchSample(sample: LaunchSample)
}
