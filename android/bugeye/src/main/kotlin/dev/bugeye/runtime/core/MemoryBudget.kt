package dev.bugeye.runtime.core

import android.app.ActivityManager
import android.content.Context

/** Scales a body-memory budget to the device heap class, so a small phone keeps less. */
internal object MemoryBudget {

    private const val CLASS_MB = 128
    private const val SHARE_PER_CLASS = 4

    /** A quarter of [max] per 128 MB of heap class, never above [max]. */
    fun scaled(max: Long, memoryClassMb: Int): Long =
        (max * memoryClassMb / (CLASS_MB * SHARE_PER_CLASS)).coerceIn(max / SHARE_PER_CLASS / 2, max)

    fun forDevice(context: Context, max: Long): Long {
        val memoryClass = runCatching {
            (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).memoryClass
        }.getOrNull() ?: return max
        return scaled(max, memoryClass)
    }
}
