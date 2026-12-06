package dev.bugeye.runtime.storage

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bugeye.runtime.core.counted
import dev.bugeye.runtime.storage.PrefsSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal enum class PrefType(val label: String) {
    INT("Int"),
    LONG("Long"),
    BOOLEAN("Boolean"),
    FLOAT("Float"),
    DOUBLE("Double"),
    STRING("String"),
    STRING_SET("String set"),
    UNSUPPORTED("Bytes"),
}

internal data class PrefEntry(val key: String, val type: PrefType, val value: Any) {
    val isSystem: Boolean = PrefsFiles.isSystem(key.substringBefore('/'))

    val isSecret: Boolean = SECRET_MARKERS.any { key.contains(it, ignoreCase = true) }

    val text: String = when (value) {
        is Set<*> -> value.joinToString("\n")
        is ByteArray -> counted(value.size, "byte")
        else -> value.toString()
    }
}

internal data class PrefEditing(val entry: PrefEntry, val input: String, val error: String? = null)

internal data class PrefsEditorState(
    val entries: List<PrefEntry> = emptyList(),
    val query: String = "",
    val revealedKeys: Set<String> = emptySet(),
    val editing: PrefEditing? = null,
    val confirmingClearAll: Boolean = false,
) {
    val filtered: List<PrefEntry> = entries.filter { it.key.contains(query.trim(), ignoreCase = true) }
}

internal sealed class PrefsEditorIntent {
    data class Search(val query: String) : PrefsEditorIntent()
    data class ToggleReveal(val key: String) : PrefsEditorIntent()
    data class StartEdit(val entry: PrefEntry) : PrefsEditorIntent()
    data class EditInput(val input: String) : PrefsEditorIntent()
    data object SaveEdit : PrefsEditorIntent()
    data object CancelEdit : PrefsEditorIntent()
    data class Delete(val key: String) : PrefsEditorIntent()
    data object RequestClearAll : PrefsEditorIntent()
    data object ConfirmClearAll : PrefsEditorIntent()
    data object CancelClearAll : PrefsEditorIntent()
}

internal class PrefsEditorViewModel(private val source: PrefsSource) : ViewModel() {

    private val _state = MutableStateFlow(PrefsEditorState())
    val state: StateFlow<PrefsEditorState> = _state.asStateFlow()

    private val intents = MutableSharedFlow<PrefsEditorIntent>(extraBufferCapacity = 16)

    init {
        viewModelScope.launch { intents.collect(::reduce) }
        viewModelScope.launch {
            source.changes().collect { prefs ->
                val entries = prefs.map { (key, value) -> PrefEntry(key, value.prefType(), value) }
                    .sortedBy { it.key.lowercase() }
                _state.update { it.copy(entries = entries) }
            }
        }
    }

    fun dispatch(intent: PrefsEditorIntent) {
        intents.tryEmit(intent)
    }

    private suspend fun reduce(intent: PrefsEditorIntent) {
        when (intent) {
            is PrefsEditorIntent.Search -> _state.update { it.copy(query = intent.query) }

            is PrefsEditorIntent.ToggleReveal -> _state.update {
                val revealed = it.revealedKeys
                it.copy(revealedKeys = if (intent.key in revealed) revealed - intent.key else revealed + intent.key)
            }

            is PrefsEditorIntent.StartEdit -> _state.update {
                it.copy(editing = PrefEditing(intent.entry, intent.entry.text))
            }

            is PrefsEditorIntent.EditInput -> _state.update {
                it.copy(editing = it.editing?.copy(input = intent.input, error = null))
            }

            PrefsEditorIntent.SaveEdit -> saveEdit()

            PrefsEditorIntent.CancelEdit -> _state.update { it.copy(editing = null) }

            is PrefsEditorIntent.Delete -> {
                withContext(Dispatchers.IO) { source.remove(intent.key) }
                Log.d(TAG, "Deleted key ${intent.key}")
            }

            PrefsEditorIntent.RequestClearAll -> _state.update { it.copy(confirmingClearAll = true) }

            PrefsEditorIntent.CancelClearAll -> _state.update { it.copy(confirmingClearAll = false) }

            PrefsEditorIntent.ConfirmClearAll -> {
                _state.update { it.copy(confirmingClearAll = false) }
                withContext(Dispatchers.IO) { source.clear() }
                Log.d(TAG, "Cleared all entries")
            }
        }
    }

    private suspend fun saveEdit() {
        val editing = _state.value.editing ?: return
        val parsed = parse(editing.entry.type, editing.input)
        if (parsed == null) {
            _state.update { it.copy(editing = editing.copy(error = "Not a valid ${editing.entry.type.label}")) }
            return
        }
        withContext(Dispatchers.IO) { source.put(editing.entry.key, parsed) }
        Log.d(TAG, "Updated key ${editing.entry.key} (${editing.entry.type.label})")
        _state.update { it.copy(editing = null) }
    }

    private fun parse(type: PrefType, input: String): Any? {
        val trimmed = input.trim()
        return when (type) {
            PrefType.INT -> trimmed.toIntOrNull()
            PrefType.LONG -> trimmed.toLongOrNull()
            PrefType.FLOAT -> trimmed.toFloatOrNull()
            PrefType.DOUBLE -> trimmed.toDoubleOrNull()
            PrefType.BOOLEAN -> trimmed.lowercase().toBooleanStrictOrNull()
            PrefType.STRING -> input
            PrefType.STRING_SET -> input.lines().filter { it.isNotBlank() }.toSet()
            PrefType.UNSUPPORTED -> null
        }
    }

    private companion object {
        const val TAG = "Bugeye"
    }
}

private val SECRET_MARKERS = listOf("token", "auth", "password", "session", "secret")

private fun Any.prefType(): PrefType = when (this) {
    is Int -> PrefType.INT
    is Long -> PrefType.LONG
    is Boolean -> PrefType.BOOLEAN
    is Float -> PrefType.FLOAT
    is Double -> PrefType.DOUBLE
    is String -> PrefType.STRING
    is Set<*> -> PrefType.STRING_SET
    else -> PrefType.UNSUPPORTED
}

private fun PrefsSource.changes(): Flow<Map<String, Any>> = callbackFlow {
    trySend(snapshot())
    val registration = addListener { trySend(it) }
    awaitClose { registration.close() }
}.flowOn(Dispatchers.IO)
