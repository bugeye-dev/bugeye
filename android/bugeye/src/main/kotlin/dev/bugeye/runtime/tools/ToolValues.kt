package dev.bugeye.runtime.tools

import dev.bugeye.runtime.privacy.Redactor
import dev.bugeye.tools.InfoValue

/** An info value or a choice's current option, as read for a page. */
internal sealed interface ToolValue {
    data object Loading : ToolValue

    data class Ready(val text: String?) : ToolValue

    data class Failed(val message: String) : ToolValue
}

/** Reads [value] off the main thread, within the 2 s an info gets. */
internal suspend fun ToolRunner.read(value: InfoValue): ToolValue =
    when (val outcome = run(ToolRunner.VALUE_LIMIT_MS) { value.read() }) {
        is Outcome.Done -> ToolValue.Ready(outcome.value)
        is Outcome.Failed -> ToolValue.Failed(outcome.message)
        Outcome.TimedOut -> ToolValue.Failed(ToolSession.TIMED_OUT)
    }

internal object InfoText {
    const val NONE = "—"

    /** How an info value reads on its row: a dash for null, masked when [secret]. */
    fun shown(value: String?, secret: Boolean): String = when {
        value == null -> NONE
        secret -> masked(value)
        else -> value
    }

    /** The mask plus the last 4 characters once there are 8 or more, else the mask alone. */
    fun masked(value: String): String {
        val count = value.codePointCount(0, value.length)
        if (count < 8) return Redactor.MASK
        return Redactor.MASK + value.substring(value.offsetByCodePoints(value.length, -4))
    }
}
