package dev.bugeye.runtime.events

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Latest snapshot of the registered analytics super (global) properties. Overwritten in full on
 * every change — this is a mirror of live state, not a history, so there is nothing to bound or
 * persist.
 */
internal class GlobalProperties {

    private val _properties = MutableStateFlow<Map<String, JsonValue>>(emptyMap())
    val properties: StateFlow<Map<String, JsonValue>> = _properties.asStateFlow()

    fun set(properties: Map<String, JsonValue>) {
        _properties.value = properties
    }
}
