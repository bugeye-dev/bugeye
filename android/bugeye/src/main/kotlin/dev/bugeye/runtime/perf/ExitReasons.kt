package dev.bugeye.runtime.perf

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.edit
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashLog
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.persist.BugeyeStorage
import java.io.InputStream

/** One entry of the system's exit history, kept free of framework types so it can be tested. */
internal class ExitInfo(
    val timestampMillis: Long,
    val reason: Int,
    val processName: String,
    val description: String?,
    val status: Int,
    val importance: Int,
    val pssKb: Long,
    val rssKb: Long,
    val anrTrace: () -> String? = { null },
)

internal interface ExitMarker {
    fun read(): Long?
    fun write(timestampMillis: Long)
}

/**
 * Turns the previous process deaths that point at a problem into `abnormalExit` records, once each.
 * User stops, the app exiting itself, debugger kills, updates and Java crashes (already recorded as
 * `uncaught`) are never problems.
 */
internal class ExitRecorder(
    private val readExits: () -> List<ExitInfo>,
    private val marker: ExitMarker,
    private val record: (CrashRecord) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    fun run() {
        val exits = readExits()
        val newest = exits.maxOfOrNull { it.timestampMillis }
        val seen = marker.read()
        // First run: older deaths happened before anyone was watching, so start from here.
        if (seen == null) return marker.write(newest ?: now())
        exits.filter { it.timestampMillis > seen }
            .sortedBy { it.timestampMillis }
            .forEach { exit -> problemName(exit.reason)?.let { record(toRecord(exit, it)) } }
        if (newest != null && newest > seen) marker.write(newest)
    }

    companion object {
        fun problemName(reason: Int): String? = when (reason) {
            ApplicationExitInfo.REASON_ANR -> "ANR"
            ApplicationExitInfo.REASON_CRASH_NATIVE -> "Native crash"
            ApplicationExitInfo.REASON_LOW_MEMORY -> "Low memory kill"
            ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "Excessive resource use"
            ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "Initialization failure"
            else -> null
        }

        fun toRecord(exit: ExitInfo, name: String): CrashRecord {
            val details = linkedMapOf("reason" to name, "process" to exit.processName)
            details["importance"] = importanceName(exit.importance)
            details["status"] = exit.status.toString()
            if (exit.pssKb > 0) details["pss-kb"] = exit.pssKb.toString()
            if (exit.rssKb > 0) details["rss-kb"] = exit.rssKb.toString()
            return CrashRecord(
                kind = CrashKind.ABNORMAL_EXIT,
                type = name,
                message = exit.description?.takeIf { it.isNotBlank() }
                    ?: "The previous process ended with no exception: $name.",
                stackTrace = if (exit.reason == ApplicationExitInfo.REASON_ANR) exit.anrTrace() else null,
                threadName = null,
                details = details,
                timestampMillis = exit.timestampMillis,
            )
        }

        private fun importanceName(importance: Int): String = when {
            importance <= 100 -> "foreground"
            importance <= 125 -> "foreground service"
            importance <= 230 -> "visible"
            importance <= 300 -> "service"
            importance < 1000 -> "cached"
            else -> "gone"
        }

        /** API 30+. Reads the system history off the main thread, since it is a binder call. */
        fun start(context: Context, crashLog: CrashLog) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return
            val app = context.applicationContext
            BugeyeStorage.post {
                val prefs = BugeyeStorage.uiPreferences(app)
                ExitRecorder(
                    readExits = { systemExits(app) },
                    marker = PrefsMarker(prefs),
                    record = { crashLog.record(it, synchronous = true) },
                ).run()
            }
        }

        @RequiresApi(Build.VERSION_CODES.R)
        private fun systemExits(context: Context): List<ExitInfo> {
            val manager = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            return manager.getHistoricalProcessExitReasons(null, 0, 0).map { info ->
                ExitInfo(
                    timestampMillis = info.timestamp,
                    reason = info.reason,
                    processName = info.processName,
                    description = info.description,
                    status = info.status,
                    importance = info.importance,
                    pssKb = info.pss,
                    rssKb = info.rss,
                    anrTrace = { runCatching { info.traceInputStream?.use { readText(it) } }.getOrNull() },
                )
            }
        }

        private fun readText(stream: InputStream): String {
            val buffer = ByteArray(TRACE_LIMIT)
            var length = 0
            while (length < buffer.size) {
                val read = stream.read(buffer, length, buffer.size - length)
                if (read < 0) break
                length += read
            }
            return String(buffer, 0, length, Charsets.UTF_8)
        }

        private const val TRACE_LIMIT = 64 * 1024
    }

    private class PrefsMarker(private val prefs: SharedPreferences) : ExitMarker {
        override fun read(): Long? = if (prefs.contains(KEY)) prefs.getLong(KEY, 0L) else null

        override fun write(timestampMillis: Long) {
            prefs.edit(commit = true) { putLong(KEY, timestampMillis) }
        }

        private companion object {
            const val KEY = "perf.exitsSeenAt"
        }
    }
}
