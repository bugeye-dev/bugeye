package dev.bugeye.runtime.tools

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.bugeye.network.HttpExchange
import dev.bugeye.network.HttpExchange.BodyCapture
import dev.bugeye.runtime.core.BugeyeHub
import dev.bugeye.tools.CallActionTool
import dev.bugeye.tools.CallInfo
import dev.bugeye.tools.FormTool
import java.util.TreeMap
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** A call action's form, to open with values from a call. */
internal class PrefillRequest(val action: CallActionTool, val call: CallInfo)

/** What a prefill gave: values, or the error to show above the fields. */
internal class Prefill(val values: Map<String, String>, val error: String?)

internal object CallActions {

    fun callInfo(exchange: HttpExchange): CallInfo = CallInfo(
        method = exchange.method,
        url = exchange.url,
        status = exchange.responseCode,
        requestHeaders = headers(exchange.requestHeaders),
        responseHeaders = headers(exchange.responseHeaders),
        requestBody = text(exchange.requestBody),
        responseBody = text(exchange.responseBody),
        bodyTruncated = cut(exchange.requestBody) || cut(exchange.responseBody),
    )

    private fun headers(pairs: List<Pair<String, String>>): Map<String, String> {
        val map = TreeMap<String, String>(String.CASE_INSENSITIVE_ORDER)
        for ((name, value) in pairs) map[name] = map[name]?.let { "$it, $value" } ?: value
        return map
    }

    private fun text(body: BodyCapture): String? = when (body) {
        is BodyCapture.Captured -> body.content
        is BodyCapture.Truncated -> body.content
        is BodyCapture.Incomplete -> body.content
        else -> null
    }

    private fun cut(body: BodyCapture): Boolean =
        body is BodyCapture.Truncated || body is BodyCapture.Incomplete || body is BodyCapture.TooLarge

    /** The actions to offer for [call]: their form exists and [CallActionTool.matches] said yes within 500 ms. */
    suspend fun matching(board: ToolBoard, call: CallInfo, runner: ToolRunner): List<CallActionTool> = coroutineScope {
        board.all<CallActionTool>()
            .filter { board.find(it.form) is FormTool }
            .map { action ->
                async {
                    action.takeIf {
                        runner.run(ToolRunner.MATCH_LIMIT_MS) { it.matches.matches(call) } ==
                            Outcome.Done(true)
                    }
                }
            }
            .awaitAll()
            .filterNotNull()
    }

    /** Runs the action's prefill off the main thread. A failure opens the form with its defaults. */
    suspend fun prefill(request: PrefillRequest, runner: ToolRunner): Prefill {
        val outcome = runner.run(ToolRunner.VALUE_LIMIT_MS) {
            // A Java prefill can hand back null, or null keys and values, whatever the signature says.
            @Suppress("USELESS_CAST")
            val raw = request.action.prefill.prefill(request.call) as Map<*, *>?
            raw.orEmpty().entries.mapNotNull { (key, value) ->
                if (key is String && value is String) key to value else null
            }.toMap()
        }
        return when (outcome) {
            is Outcome.Done -> Prefill(outcome.value, null)
            is Outcome.Failed -> Prefill(emptyMap(), outcome.message)
            Outcome.TimedOut -> Prefill(emptyMap(), ToolSession.TIMED_OUT)
        }
    }
}

/** The call actions to show on [exchange]'s detail, matched again when the call completes. */
@Composable
internal fun rememberCallActions(exchange: HttpExchange): List<CallActionTool> {
    val hub = BugeyeHub.instance ?: return emptyList()
    val board by hub.tools.board.collectAsState()
    var matched by remember(exchange.id) { mutableStateOf(emptyList<CallActionTool>()) }
    LaunchedEffect(exchange.id, exchange.state, board) {
        matched = if (board.all<CallActionTool>().isEmpty()) {
            emptyList()
        } else {
            CallActions.matching(board, CallActions.callInfo(exchange), hub.toolRunner)
        }
    }
    return matched
}
