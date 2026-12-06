package dev.bugeye.runtime.connectivity

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Runs one probe pass at a time, on [io], and only when [start] is called. */
internal class ProbeRunner(
    private val dialer: Dialer,
    private val scope: CoroutineScope,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutable = MutableStateFlow(ProbeState())
    val state: StateFlow<ProbeState> = mutable

    private var job: Job? = null

    /** Ignored while a pass is running. */
    fun start(host: String, attemptsPerKind: Int) {
        if (mutable.value.running) return
        mutable.value = ProbeState(host = host, running = true, status = "Resolving $host…", startedAtMillis = clock())
        // Lazy, so cancel() can reach the job even when the dispatcher runs it inline.
        val pass = scope.launch(start = CoroutineStart.LAZY) { run(host, attemptsPerKind.coerceAtLeast(1)) }
        job = pass
        pass.start()
    }

    /** Stops after the dial in flight; each dial has its own timeout. */
    fun cancel() {
        if (!mutable.value.running) return
        job?.cancel()
        mutable.update { it.copy(running = false, status = "Cancelled") }
    }

    private suspend fun run(host: String, attemptsPerKind: Int) {
        try {
            val ips = withContext(io) { runCatching { dialer.resolve(host) } }
            ips.onFailure { error ->
                val failure = DialDescriber.describe(error)
                add(ProbeAttempt(0, ProbeKind.APP, host, null, false, DialDescriber.technical(error), failure.text, 0))
            }
            val resolved = ips.getOrDefault(emptyList())
            mutable.update { it.copy(resolvedIps = resolved) }
            // Without addresses there is nothing to dial; the failed lookup is the answer.
            if (resolved.isNotEmpty()) {
                dialRounds(host, resolved, attemptsPerKind)
            }
            finish()
        } finally {
            mutable.update { if (it.running) it.copy(running = false) else it }
        }
    }

    private suspend fun dialRounds(host: String, ips: List<String>, attemptsPerKind: Int) {
        for (tls12 in listOf(false, true)) {
            val kind = if (tls12) ProbeKind.APP_TLS12 else ProbeKind.APP
            repeat(attemptsPerKind) { i ->
                status("${kind.label} ${i + 1}/$attemptsPerKind")
                add(withContext(io) { dialer.dialApp(host, tls12) })
            }
        }
        for (ip in ips.take(MAX_IPS)) {
            repeat(IP_ROUNDS) { i ->
                for (tls12 in listOf(false, true)) {
                    status("$ip ${i + 1}/$IP_ROUNDS")
                    add(withContext(io) { dialer.dialIp(ip, host, tls12) })
                }
            }
        }
    }

    private fun status(text: String) = mutable.update { it.copy(status = text) }

    private fun add(attempt: ProbeAttempt) = mutable.update {
        it.copy(attempts = it.attempts + attempt.copy(index = it.attempts.size + 1))
    }

    private fun finish() = mutable.update {
        val ok = it.attempts.count { a -> a.ok }
        it.copy(running = false, status = "Done — $ok/${it.attempts.size} ok")
    }

    private companion object {
        const val MAX_IPS = 12
        const val IP_ROUNDS = 2
    }
}
