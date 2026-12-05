package dev.bugeye.okhttp

import dev.bugeye.Bugeye
import dev.bugeye.mocking.MockOutcome
import dev.bugeye.network.HttpExchange

/** Seam so the interceptor can run without a Context. */
internal interface CaptureHost {
    val isInstalled: Boolean

    fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome?

    fun record(exchange: HttpExchange)

    fun update(id: Long, transform: (HttpExchange) -> HttpExchange)
}

internal object BugeyeCaptureHost : CaptureHost {
    override val isInstalled: Boolean get() = Bugeye.isInstalled

    override fun resolveMock(method: String, url: String, headers: List<Pair<String, String>>): MockOutcome? =
        Bugeye.resolveMock(method, url, headers)

    override fun record(exchange: HttpExchange) = Bugeye.recordExchange(exchange)

    override fun update(id: Long, transform: (HttpExchange) -> HttpExchange) =
        Bugeye.updateExchange(id, transform)
}
