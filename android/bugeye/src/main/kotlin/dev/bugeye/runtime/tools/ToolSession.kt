package dev.bugeye.runtime.tools

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.snapshots.SnapshotStateMap
import dev.bugeye.tools.ActionTool
import dev.bugeye.tools.ChoiceTool
import dev.bugeye.tools.FormResult
import dev.bugeye.tools.FormTool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The line under an item once it has run. */
internal sealed interface ToolResult {
    val text: String

    /** A form's body, shown under the result. */
    val body: String?

    data class Success(override val text: String, override val body: String? = null) : ToolResult

    data class Failure(override val text: String, override val body: String? = null) : ToolResult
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

    /** Field values by form id. They stay while the panel is open. */
    private val forms = HashMap<String, SnapshotStateMap<String, String>>()

    /** The prefill applied last, so going back to its form never applies it twice. */
    var appliedPrefill: PrefillRequest? = null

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

    /** [form]'s values, kept from the last visit unless [reset] starts again from defaults and [prefill]. */
    fun values(
        form: FormTool,
        prefill: Map<String, String>? = null,
        reset: Boolean = false,
    ): SnapshotStateMap<String, String> {
        val kept = forms[form.id]
        val fresh = FormValues.initial(form, prefill, previous = kept.takeUnless { reset })
        if (kept != null && kept.toMap() == fresh) return kept
        return mutableStateMapOf<String, String>().apply { putAll(fresh) }.also { forms[form.id] = it }
    }

    /** Submits checked values off the main thread. A throw is an error with no body. */
    fun submit(form: FormTool, values: Map<String, String>) {
        val submit = form.submit
        start(form.id) {
            if (submit == null) return@start ToolResult.Failure("This form has no onSubmit")
            // Java can return null whatever the signature says.
            @Suppress("USELESS_CAST")
            when (val outcome = runner.run { submit.submit(values) as FormResult? }) {
                is Outcome.Done -> resultOf(outcome.value)
                is Outcome.Failed -> ToolResult.Failure(outcome.message)
                Outcome.TimedOut -> ToolResult.Failure(TIMED_OUT)
            }
        }
    }

    private fun resultOf(result: FormResult?): ToolResult = when {
        result == null -> ToolResult.Failure("onSubmit returned null")
        result.isError -> ToolResult.Failure(result.message ?: "Failed", result.body)
        else -> ToolResult.Success(result.message ?: "Done", result.body)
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
