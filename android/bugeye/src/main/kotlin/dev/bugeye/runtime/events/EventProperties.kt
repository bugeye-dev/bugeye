package dev.bugeye.runtime.events

import dev.bugeye.runtime.persist.FieldCap
import dev.bugeye.runtime.privacy.Redactor

/** Masking and size caps for event property maps. */
internal object EventProperties {

    /** Sensitive keys at any depth become the mask; strings holding JSON go through the body rule. */
    fun mask(properties: Map<String, JsonValue>): Map<String, JsonValue> =
        properties.mapValuesTo(LinkedHashMap()) { (key, value) -> maskEntry(key, value) }

    private fun maskEntry(key: String, value: JsonValue): JsonValue =
        if (Redactor.isSensitiveName(key)) JsonValue.Str(Redactor.MASK) else maskValue(value)

    private fun maskValue(value: JsonValue): JsonValue = when (value) {
        is JsonValue.Obj -> JsonValue.Obj(mask(value.fields))
        is JsonValue.Arr -> JsonValue.Arr(value.items.map(::maskValue))
        is JsonValue.Str ->
            if (Redactor.isJsonContainer(value.text)) JsonValue.Str(Redactor.maskBody(value.text)) else value
        else -> value
    }

    /**
     * Keeps keys and values within [limit] UTF-8 bytes. Keys go in sorted order; the value that
     * crosses the budget is cut and the rest are dropped.
     */
    fun cap(properties: Map<String, JsonValue>, limit: Int = FieldCap.PROPERTY_MAP): Map<String, JsonValue> {
        val capped = properties.mapValues { (_, value) -> capLeaves(value, limit) }
        val total = capped.entries.sumOf { FieldCap.utf8Length(it.key) + size(it.value) }
        if (total <= limit) return capped
        val kept = LinkedHashMap<String, JsonValue>()
        var remaining = limit
        for (key in capped.keys.sorted()) {
            val keySize = FieldCap.utf8Length(key)
            if (remaining <= keySize) break
            remaining -= keySize
            val value = capped.getValue(key)
            // A container that does not fit is cut as its JSON text.
            val fitted = if (size(value) <= remaining) value else JsonValue.Str(FieldCap.truncate(value.searchText(), remaining))
            kept[key] = fitted
            remaining -= size(fitted)
        }
        return kept
    }

    private fun capLeaves(value: JsonValue, limit: Int): JsonValue = when (value) {
        is JsonValue.Str -> if (FieldCap.utf8Length(value.text) <= limit) value else JsonValue.Str(FieldCap.truncate(value.text, limit))
        is JsonValue.Arr -> JsonValue.Arr(value.items.map { capLeaves(it, limit) })
        is JsonValue.Obj -> JsonValue.Obj(value.fields.mapValues { (_, v) -> capLeaves(v, limit) })
        else -> value
    }

    private fun size(value: JsonValue): Int = when (value) {
        is JsonValue.Str -> FieldCap.utf8Length(value.text)
        is JsonValue.Arr, is JsonValue.Obj -> FieldCap.utf8Length(value.searchText())
        else -> value.searchText().length
    }
}
