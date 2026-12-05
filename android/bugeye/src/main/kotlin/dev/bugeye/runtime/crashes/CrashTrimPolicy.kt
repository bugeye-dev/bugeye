package dev.bugeye.runtime.crashes

/** So a burst of breadcrumbs cannot push out the crashes that explain a restart. */
internal object CrashTrimPolicy {

    const val PROTECTED_FATALS = 50

    /**
     * Everything but the newest [PROTECTED_FATALS] fatal entries ages out first, whatever its kind.
     * A long crash history must not stop new breadcrumbs from being recorded.
     */
    fun trim(newestFirst: List<CrashRecord>, cap: Int): List<CrashRecord> = trim(newestFirst, cap) { it.isFatal }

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
