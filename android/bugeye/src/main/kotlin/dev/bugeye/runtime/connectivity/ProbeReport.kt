package dev.bugeye.runtime.connectivity

import dev.bugeye.runtime.core.counted
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class Tally(val label: String, val ok: Int, val total: Int) {
    val text: String get() = "$ok/$total"
    val allGood: Boolean get() = ok == total
}

internal class AddressRow(val address: String, val default: Tally, val tls12: Tally)

/** One row of the attempts list: a single attempt, or identical failures folded together. */
internal sealed interface AttemptItem {
    val key: String

    class Single(val attempt: ProbeAttempt) : AttemptItem {
        override val key get() = "a${attempt.index}"
    }

    class FailureGroup(val error: String, val family: String?, val attempts: List<ProbeAttempt>) : AttemptItem {
        override val key get() = "g${attempts.first().index}"

        val addresses: Int get() = attempts.map { it.remoteIp ?: it.target }.distinct().size

        /** "This network has no route to the server · IPv6 · 3 addresses · 12 attempts". */
        val title: String
            get() = listOfNotNull(
                error.trimEnd('.'),
                family,
                family?.let { counted(addresses, "address", "addresses") },
                counted(attempts.size, "attempt"),
            ).joinToString(" · ")
    }
}

/** Pure summaries of a finished or running pass. */
internal object ProbeReport {

    fun tallyByKind(attempts: List<ProbeAttempt>): List<Tally> = ProbeKind.entries.mapNotNull { kind ->
        val rows = attempts.filter { it.kind == kind }
        if (rows.isEmpty()) null else Tally(kind.label, rows.count { it.ok }, rows.size)
    }

    /** Direct dials grouped by address, default TLS beside the 1.2 cap. */
    fun byAddress(attempts: List<ProbeAttempt>): List<AddressRow> {
        val direct = attempts.filter { it.kind == ProbeKind.IP || it.kind == ProbeKind.IP_TLS12 }
        return direct.map { it.target }.distinct().map { ip ->
            fun tally(kind: ProbeKind): Tally {
                val rows = direct.filter { it.target == ip && it.kind == kind }
                return Tally(ip, rows.count { it.ok }, rows.size)
            }
            AddressRow(ip, tally(ProbeKind.IP), tally(ProbeKind.IP_TLS12))
        }
    }

    /** Failures with the same message and address family fold into one item, placed where the first one was. */
    fun items(attempts: List<ProbeAttempt>): List<AttemptItem> {
        val failed = attempts.filter { !it.ok && it.error != null }.groupBy { it.error to familyOf(it) }
        val shown = mutableSetOf<Pair<String?, String?>>()
        return attempts.mapNotNull { attempt ->
            val group = failed[attempt.error to familyOf(attempt)]
            when {
                attempt.ok || group == null || group.size < 2 -> AttemptItem.Single(attempt)

                shown.add(
                    attempt.error to familyOf(attempt),
                ) -> AttemptItem.FailureGroup(attempt.error!!, familyOf(attempt), group)

                else -> null
            }
        }
    }

    private fun familyOf(attempt: ProbeAttempt): String? {
        val address = attempt.remoteIp ?: attempt.target
        return when {
            ':' in address -> "IPv6"
            address.isNotEmpty() && address.all { it.isDigit() || it == '.' } -> "IPv4"
            else -> null
        }
    }

    fun text(state: ProbeState, environment: List<String>): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(state.startedAtMillis))
        val lines = mutableListOf("Connection test — $stamp", "Host: ${state.host}")
        lines += environment
        lines += "Resolved IPs (${state.resolvedIps.size}): ${state.resolvedIps.joinToString(", ")}"
        lines += ""
        lines += "SUMMARY"
        tallyByKind(state.attempts).forEach { lines += "  ${it.label}: ${it.text} ok" }
        val rows = byAddress(state.attempts)
        if (rows.isNotEmpty()) {
            lines += "  Direct by IP (default TLS vs TLS 1.2):"
            rows.forEach { lines += "    ${it.address}  default ${it.default.text}  TLS1.2 ${it.tls12.text}" }
        }
        lines += ""
        lines += "ATTEMPTS"
        state.attempts.forEach { a ->
            val mark = if (a.ok) "ok  " else "FAIL"
            val where = a.remoteIp ?: a.target
            val message = a.error ?: a.detail
            val extra = if (a.error != null && a.detail.isNotEmpty()) "  [${a.detail}]" else ""
            lines += "  #${a.index} ${a.kind.short} → $where $mark ${a.millis}ms  $message$extra"
        }
        return lines.joinToString("\n")
    }
}
