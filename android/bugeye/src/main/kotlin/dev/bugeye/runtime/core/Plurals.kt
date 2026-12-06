package dev.bugeye.runtime.core

/** "1 call", "2 calls". Pass [many] for irregular plurals such as "address" and "addresses". */
internal fun counted(count: Long, noun: String, many: String = noun + "s"): String =
    "$count ${if (count == 1L) noun else many}"

internal fun counted(count: Int, noun: String, many: String = noun + "s"): String = counted(count.toLong(), noun, many)
