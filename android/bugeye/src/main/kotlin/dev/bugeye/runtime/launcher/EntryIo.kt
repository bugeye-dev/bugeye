package dev.bugeye.runtime.launcher

import java.util.concurrent.Executors

/**
 * One background thread for the entry points' binder calls (notifications and shortcuts), so none
 * of them runs on the main thread during start. Work runs in the order it was submitted.
 */
internal object EntryIo {
    private val executor = Executors.newSingleThreadExecutor { task ->
        Thread(task, "bugeye-entry").apply { isDaemon = true }
    }

    fun run(block: () -> Unit) {
        runCatching { executor.execute { runCatching(block) } }
    }
}
