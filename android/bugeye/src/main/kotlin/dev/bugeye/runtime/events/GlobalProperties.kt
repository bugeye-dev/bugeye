package dev.bugeye.runtime.events

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A mirror of live state, not a history, so nothing is bounded or persisted. */
internal class GlobalProperties {

    private val _properties = MutableStateFlow<Map<String, JsonValue>>(emptyMap())
    val properties: StateFlow<Map<String, JsonValue>> = _properties.asStateFlow()

    fun set(properties: Map<String, JsonValue>) {
        _properties.value = properties
    }
}
