package dev.bugeye.runtime.launcher

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Where the next panel opening should go: set by the bubble's peek, taken by the panel. Main thread only. */
internal object PanelRequest {
    var pending: FailureTarget? by mutableStateOf(null)

    fun take(): FailureTarget? = pending.also { pending = null }
}
