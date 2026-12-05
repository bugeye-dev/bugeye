package dev.bugeye.runtime.core

import android.os.Handler
import android.os.Looper

/**
 * Runs work on the main thread: at once when already there, else posted to it. State the tools
 * read when opening (the resumed activities, the screenshot) belongs to the main thread, so a call
 * from a deep-link handler or a coroutine must hop first.
 */
internal class MainThreadHop(
    private val isMainThread: () -> Boolean,
    private val post: (() -> Unit) -> Unit,
) {
    fun run(block: () -> Unit) {
        if (isMainThread()) block() else post(block)
    }

    companion object {
        /** The hop to the application's main looper. */
        fun toMainLooper(): MainThreadHop {
            val handler = Handler(Looper.getMainLooper())
            return MainThreadHop(
                isMainThread = { Looper.myLooper() == Looper.getMainLooper() },
                post = { block -> handler.post(block) },
            )
        }
    }
}
