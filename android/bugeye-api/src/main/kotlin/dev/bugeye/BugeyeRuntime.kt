package dev.bugeye

import android.content.Context
import dev.bugeye.crashes.ErrorOutcome
import dev.bugeye.events.EventDelivery
import dev.bugeye.flags.Flag
import dev.bugeye.links.DevLink
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange
import dev.bugeye.startup.LaunchMetric
import dev.bugeye.webview.NavigationPhase

/**
 * What the `bugeye` runtime artifact provides behind the [Bugeye] facade. Without a runtime
 * attached, every facade call does nothing.
 */
@BugeyeInternalApi
public interface BugeyeRuntime {
    public fun configure(config: BugeyeConfig)
    public fun open(context: Context?)
    public fun close()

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
    public fun logError(throwable: Throwable, outcome: ErrorOutcome, message: String?)
    public fun leaveBreadcrumb(message: String)

    public fun registerFlags(flags: List<Flag>)
    public fun isEnabled(key: String): Boolean
    public fun setFlag(key: String, enabled: Boolean)
    public fun addFlagsListener(listener: FlagsListener): AutoCloseable

    public fun setLinks(links: List<DevLink>)

    public fun recordWebVisit(
        title: String,
        requestedUrl: String,
        loadedUrl: String,
        authToken: String,
        payload: String?,
        attributes: Map<String, String>,
    )
    public fun recordWebStorage(key: String, value: String)
    public fun recordWebStorageCleared()
    public fun recordWebNavigation(url: String, phase: NavigationPhase)
    public fun recordLaunchSample(metric: LaunchMetric, durationMillis: Long)
}
