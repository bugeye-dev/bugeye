package dev.bugeye.network

import dev.bugeye.core.Bugeye
import dev.bugeye.mocking.MockOutcome

/** What [NetworkCapture] needs from the tools; a seam so the interceptor runs without a `Context`. */
internal interface CaptureHost {
    val isInstalled: Boolean

    fun resolveMock(method: String, url: String): MockOutcome?

    fun record(exchange: HttpExchange)

    /** Replaces the recorded call with [id] by [transform] of it. */
    fun update(id: Long, transform: (HttpExchange) -> HttpExchange)
}

/** The running [Bugeye] instance. */
internal object BugeyeCaptureHost : CaptureHost {
    override val isInstalled: Boolean get() = Bugeye.isInstalled

    override fun resolveMock(method: String, url: String): MockOutcome? =
        Bugeye.resolveMock(method, url)

    override fun record(exchange: HttpExchange) = Bugeye.recordExchange(exchange)

    override fun update(id: Long, transform: (HttpExchange) -> HttpExchange) =
        Bugeye.updateExchange(id, transform)
}
