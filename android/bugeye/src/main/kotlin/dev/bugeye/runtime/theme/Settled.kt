package dev.bugeye.runtime.theme

import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

/**
 * A value's first state, and whether it has moved since. Rows draw it plainly until it does, so a long list
 * never sets up a crossfade or colour animation for a row that will not change.
 */
internal class Settled<T>(val first: T) {
    var moved by mutableStateOf(false)
        private set

    /** True while [value] is still the first one and never left it. */
    fun still(value: T): Boolean = !moved && value == first

    fun markMoved() {
        moved = true
    }
}

@Composable
internal fun <T> rememberSettled(value: T): Settled<T> {
    val settled = remember { Settled(value) }
    if (!settled.still(value) && !settled.moved) SideEffect { settled.markMoved() }
    return settled
}
