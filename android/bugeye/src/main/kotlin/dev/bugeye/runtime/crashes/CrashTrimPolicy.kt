package dev.bugeye.runtime.crashes

import dev.bugeye.crashes.CrashEntry

/**
 * Decides what to drop when the crash log outgrows its cap, so a burst of breadcrumbs cannot push
 * out the crashes that explain a restart.
 */
internal object CrashTrimPolicy {

    /** The newest this many uncaught entries are never evicted by non-fatal entries. */
    const val PROTECTED_FATALS = 50

    /**
     * Trims [newestFirst] to at most [cap] entries. Oldest non-fatal entries (breadcrumbs, handled
     * errors) go first; only if that is not enough do uncaught entries older than the newest
     * [PROTECTED_FATALS] go, oldest first. Order is preserved.
     */
    fun trim(newestFirst: List<CrashEntry>, cap: Int): List<CrashEntry> {
        var excess = newestFirst.size - cap
        if (excess <= 0) return newestFirst

        val fatalIndices = newestFirst.indices.filter { newestFirst[it].kind == CrashEntry.Kind.UNCAUGHT }
        val protected = fatalIndices.take(PROTECTED_FATALS).toSet()
        val evictionOrder = newestFirst.indices.reversed().let { oldestFirst ->
            oldestFirst.filter { it !in fatalIndices } +
                oldestFirst.filter { it in fatalIndices && it !in protected } +
                oldestFirst.filter { it in protected }
        }

        val evicted = HashSet<Int>()
        for (index in evictionOrder) {
            if (excess-- <= 0) break
            evicted += index
        }
        return newestFirst.filterIndexed { index, _ -> index !in evicted }
    }
}
