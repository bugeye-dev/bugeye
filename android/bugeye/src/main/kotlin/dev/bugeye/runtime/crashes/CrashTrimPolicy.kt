package dev.bugeye.runtime.crashes

/**
 * Decides what to drop when the crash log outgrows its cap, so a burst of breadcrumbs cannot push
 * out the crashes that explain a restart.
 */
internal object CrashTrimPolicy {

    /** The newest this many fatal entries are never evicted by non-fatal entries. */
    const val PROTECTED_FATALS = 50

    /**
     * Trims [newestFirst] to at most [cap] entries. Everything except the newest [PROTECTED_FATALS]
     * fatal entries ages out together, oldest first, whatever its kind: a long crash history must
     * not stop new breadcrumbs and handled errors from being recorded. The protected entries go
     * last, oldest first. Order is preserved.
     */
    fun trim(newestFirst: List<CrashRecord>, cap: Int): List<CrashRecord> = trim(newestFirst, cap) { it.isFatal }

    /** [trim] for any entry type, [isFatal] telling which entries are the protected kind. */
    fun <T> trim(newestFirst: List<T>, cap: Int, isFatal: (T) -> Boolean): List<T> {
        var excess = newestFirst.size - cap
        if (excess <= 0) return newestFirst

        val fatalIndices = newestFirst.indices.filter { isFatal(newestFirst[it]) }
        val protected = fatalIndices.take(PROTECTED_FATALS).toSet()
        val evictionOrder = newestFirst.indices.reversed().let { oldestFirst ->
            oldestFirst.filter { it !in protected } + oldestFirst.filter { it in protected }
        }

        val evicted = HashSet<Int>()
        for (index in evictionOrder) {
            if (excess-- <= 0) break
            evicted += index
        }
        return newestFirst.filterIndexed { index, _ -> index !in evicted }
    }
}
