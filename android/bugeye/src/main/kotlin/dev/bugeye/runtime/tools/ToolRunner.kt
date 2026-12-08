package dev.bugeye.runtime.tools

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeoutOrNull

/** How an app callback ended. */
internal sealed interface Outcome<out T> {
    data class Done<T>(val value: T) : Outcome<T>

    data class Failed(val message: String) : Outcome<Nothing>

    data object TimedOut : Outcome<Nothing>
}

/** Runs app callbacks so that nothing they throw, and no time they take, reaches the host or Bugeye's UI. */
internal class ToolRunner(background: CoroutineDispatcher = Dispatchers.IO) {

    // Not tied to any screen: a callback that overruns finishes here, and its late result is dropped.
    private val scope = CoroutineScope(SupervisorJob() + background)

    /** Runs [block] off the main thread, giving up after [limitMillis] when set. */
    suspend fun <T> run(limitMillis: Long? = null, block: () -> T): Outcome<T> {
        val work = scope.async { attempt(block) }
        if (limitMillis == null) return work.await()
        return withTimeoutOrNull(limitMillis) { work.await() } ?: Outcome.TimedOut
    }

    companion object {
        const val VALUE_LIMIT_MS = 2_000L
        const val MATCH_LIMIT_MS = 500L
        const val SLOW_AFTER_MS = 30_000L

        /** Shared by the background and main-thread paths. */
        fun <T> attempt(block: () -> T): Outcome<T> = try {
            Outcome.Done(block())
        } catch (error: Throwable) {
            Outcome.Failed(messageOf(error))
        }

        /** The error's message, or its type when it has none. */
        fun messageOf(error: Throwable): String =
            error.message?.takeIf { it.isNotBlank() } ?: error::class.java.simpleName.ifEmpty { error::class.java.name }
    }
}
