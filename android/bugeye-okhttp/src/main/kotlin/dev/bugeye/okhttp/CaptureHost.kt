package dev.bugeye.okhttp

import dev.bugeye.Bugeye
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange

/** What [BugeyeInterceptor] needs from the tools; a seam so the interceptor runs without a `Context`. */
internal interface CaptureHost {
    val isInstalled: Boolean

    fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome?

    fun record(exchange: HttpExchange)

    /** Replaces the recorded call with [id] by [transform] of it. */
    fun update(id: Long, transform: (HttpExchange) -> HttpExchange)
}

/** The [Bugeye] facade, which is a no-op until a runtime is attached. */
internal object BugeyeCaptureHost : CaptureHost {
    override val isInstalled: Boolean get() = Bugeye.isInstalled

    override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? =
        Bugeye.resolveMock(method, url, headers)

    override fun record(exchange: HttpExchange) = Bugeye.recordExchange(exchange)

    override fun update(id: Long, transform: (HttpExchange) -> HttpExchange) =
        Bugeye.updateExchange(id, transform)
}
