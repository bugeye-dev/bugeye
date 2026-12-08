package dev.bugeye.runtime.tools

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The line under an item once it has run. */
internal sealed interface ToolResult {
    val text: String

    data class Success(override val text: String) : ToolResult

    data class Failure(override val text: String) : ToolResult
}

/** Where a run stands: started, then [slow] once it passes 30 s. */
internal class ToolRun(val slow: Boolean = false)

/**
 * What the open panel keeps for custom tools: runs in flight and their results. Runs outlive the page that
 * started them, so a second tap can't start one twice; results are dropped when the section closes.
 */
@Stable
internal class ToolSession(
    private val runner: ToolRunner,
    private val scope: CoroutineScope,
    private val slowAfterMillis: Long = ToolRunner.SLOW_AFTER_MS,
) {
    val runs = mutableStateMapOf<String, ToolRun>()
    val results = mutableStateMapOf<String, ToolResult>()

    private var generation = 0

    fun clearResults() {
        generation++
        results.clear()
    }

    /** Runs [action] off the main thread; ignored while it is already running. */
    fun run(action: ActionTool) {
        start(action.id) {
            when (val outcome = runner.run { action.run.run() }) {
                is Outcome.Done -> ToolResult.Success(outcome.value ?: "Done")
                is Outcome.Failed -> ToolResult.Failure(outcome.message)
                Outcome.TimedOut -> ToolResult.Failure(TIMED_OUT)
            }
        }
    }

    /** Starts [work] under [id] unless it is running, marks it slow after 30 s, and keeps its result. */
    fun start(id: String, work: suspend () -> ToolResult?) {
        if (id in runs) return
        runs[id] = ToolRun()
        val startedIn = generation
        scope.launch {
            val watch = launch {
                delay(slowAfterMillis)
                runs[id] = ToolRun(slow = true)
            }
            val result = try {
                work()
            } finally {
                watch.cancel()
                runs.remove(id)
            }
            if (result != null && startedIn == generation) results[id] = result
        }
    }

    /** On the main thread, as the spec asks: picking may restart the app or recreate screens. */
    fun select(choice: ChoiceTool, option: String) {
        when (val outcome = ToolRunner.attempt { choice.select.select(option) }) {
            is Outcome.Failed -> results[choice.id] = ToolResult.Failure(outcome.message)
            else -> results.remove(choice.id)
        }
    }

    companion object {
        const val TIMED_OUT = "Timed out"
    }
}
