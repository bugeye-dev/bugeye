package dev.bugeye.runtime.perf

import android.content.Context
import androidx.core.content.edit
import dev.bugeye.runtime.crashes.CrashKind
import dev.bugeye.runtime.crashes.CrashRecord
import dev.bugeye.runtime.persist.BugeyeStorage
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Remembers when the Performance screen was last open, for the hub badge. */
internal class PerfAttention(
    initial: Long,
    private val persist: (Long) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val _seenAt = MutableStateFlow(initial)
    val seenAt: StateFlow<Long> = _seenAt.asStateFlow()

    fun markSeen() {
        val at = now()
        if (at <= _seenAt.value) return
        _seenAt.value = at
        persist(at)
    }

    companion object {
        /**
         * Abnormal exits and freezes of [FreezeRecords.BADGE_THRESHOLD_MS] or more.
         * Handled errors and short freezes are not a problem with the app's health.
         */
        fun unseen(records: List<CrashRecord>, seenAt: Long): Int = records.count {
            it.timestampMillis > seenAt &&
                (it.kind == CrashKind.ABNORMAL_EXIT || (it.kind == CrashKind.HANG && !FreezeRecords.isShort(it)))
        }

        fun of(context: Context): PerfAttention {
            val prefs = BugeyeStorage.uiPreferences(context)
            return PerfAttention(prefs.getLong(KEY, 0L), { prefs.edit { putLong(KEY, it) } })
        }

        private const val KEY = "perf.seenAt"
    }
}
