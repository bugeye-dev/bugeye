package dev.bugeye.runtime.core

import android.os.Handler
import android.os.Looper

/** Runs work on the main thread, where the resumed activities and screenshot state live. */
internal class MainThreadHop(
    private val isMainThread: () -> Boolean,
    private val post: (() -> Unit) -> Unit,
) {
    fun run(block: () -> Unit) {
        if (isMainThread()) block() else post(block)
    }

    companion object {
        fun toMainLooper(): MainThreadHop {
            val handler = Handler(Looper.getMainLooper())
            return MainThreadHop(
                isMainThread = { Looper.myLooper() == Looper.getMainLooper() },
                post = { block -> handler.post(block) },
            )
        }
    }
}
