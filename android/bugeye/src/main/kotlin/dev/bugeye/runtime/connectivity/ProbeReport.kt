package dev.bugeye.runtime.connectivity

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal data class Tally(val label: String, val ok: Int, val total: Int) {
    val text: String get() = "$ok/$total"
    val allGood: Boolean get() = ok == total
}

internal class AddressRow(val address: String, val default: Tally, val tls12: Tally)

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
