package dev.bugeye.runtime.storage

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.bugeye.preferences.PreferenceStore
import dev.bugeye.runtime.core.counted
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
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

/** The registered store a key lives in, such as a Preferences DataStore. */
internal data class PrefStoreLabel(val name: String, val kind: String)

/** A SharedPreferences [key] reads `file/key`; a registered store's key is bare and its [store] is set. */
internal data class PrefEntry(val key: String, val type: PrefType, val value: Any, val store: PrefStoreLabel? = null) {
    /** What search and masking read: `file/key`, or `name/key` in a registered store. */
    val path: String = if (store == null) key else "${store.name}/$key"

    val id: Pair<String?, String> get() = store?.name to key

    val isSystem: Boolean = store == null && PrefsFiles.isSystem(key.substringBefore('/'))

    val isSecret: Boolean = SECRET_MARKERS.any { path.contains(it, ignoreCase = true) }

    val text: String = when (value) {
        is Set<*> -> value.joinToString("\n")
        is ByteArray -> counted(value.size, "byte")
        else -> value.toString()
    }
}

/** An encrypted file nobody registered, Tink-based or [opaque] SDK ciphertext; [entries] are its raw, read-only contents. */
internal data class EncryptedPrefsFile(val name: String, val entries: List<PrefEntry>, val opaque: Boolean = false) {
    val keyCount: Int = EncryptedPrefs.keyCount(entries.map { it.key.substringAfter('/') })
}

internal data class PrefEditing(val entry: PrefEntry, val input: String, val error: String? = null)

internal data class PrefsEditorState(
    val entries: List<PrefEntry> = emptyList(),
    val query: String = "",
    val revealed: Set<Pair<String?, String>> = emptySet(),
    val editing: PrefEditing? = null,
    val confirmingClearAll: Boolean = false,
    val encrypted: List<EncryptedPrefsFile> = emptyList(),
    val expandedEncrypted: Set<String> = emptySet(),
) {
    val filtered: List<PrefEntry> = entries.filter { it.path.contains(query.trim(), ignoreCase = true) }
}

internal sealed class PrefsEditorIntent {
    data class Search(val query: String) : PrefsEditorIntent()
    data class ToggleReveal(val entry: PrefEntry) : PrefsEditorIntent()
    data class ToggleEncrypted(val name: String) : PrefsEditorIntent()
    data class StartEdit(val entry: PrefEntry) : PrefsEditorIntent()
    data class EditInput(val input: String) : PrefsEditorIntent()
    data object SaveEdit : PrefsEditorIntent()
    data object CancelEdit : PrefsEditorIntent()
    data class Delete(val entry: PrefEntry) : PrefsEditorIntent()
    data object RequestClearAll : PrefsEditorIntent()
    data object ConfirmClearAll : PrefsEditorIntent()
    data object CancelClearAll : PrefsEditorIntent()
}

internal class PrefsEditorViewModel(
    private val source: PrefsSource,
    private val stores: StateFlow<List<PreferenceStore>> = MutableStateFlow(emptyList()),
) : ViewModel() {

    private val _state = MutableStateFlow(PrefsEditorState())
    val state: StateFlow<PrefsEditorState> = _state.asStateFlow()

    private val intents = MutableSharedFlow<PrefsEditorIntent>(extraBufferCapacity = 16)

    // Both are only touched on the main thread.
    private var shared: List<PrefEntry> = emptyList()
    private var registered: Map<String, List<PrefEntry>> = emptyMap()

    init {
        viewModelScope.launch { intents.collect(::reduce) }
        viewModelScope.launch {
            source.changes().collect { prefs ->
                shared = prefs.map { (key, value) -> PrefEntry(key, value.prefType(), value) }
                publish()
            }
        }
        viewModelScope.launch {
            stores.collectLatest { current ->
                registered = registered.filterKeys { name -> current.any { it.name == name } }
                publish()
                coroutineScope { current.forEach { store -> launch { follow(store) } } }
            }
        }
    }

    fun dispatch(intent: PrefsEditorIntent) {
        intents.tryEmit(intent)
    }

    private suspend fun follow(store: PreferenceStore) {
        val label = PrefStoreLabel(store.name, store.kind)
        store.changes().collect { prefs ->
            val entries = prefs.map { (key, value) -> PrefEntry(key, value.prefType(), value, label) }
            registered = registered + (store.name to entries)
            publish()
        }
    }

    private fun publish() {
        val files = shared.groupBy { it.key.substringBefore('/') }
        val registeredNames = stores.value.mapTo(HashSet()) { it.name }
        val tinkNames = files.filterValues {
            EncryptedPrefs.isEncrypted(it.map { e -> e.key.substringAfter('/') })
        }
            .keys
        val opaqueNames = files.filter { (name, es) ->
            name !in tinkNames && name !in registeredNames &&
                EncryptedPrefs.isOpaque(name, es.associate { e -> e.key.substringAfter('/') to e.value })
        }
            .keys
        val encryptedNames = tinkNames + opaqueNames
        val encrypted = encryptedNames.filterNot { it in registeredNames }.sorted()
            .map { EncryptedPrefsFile(it, files.getValue(it).sortedBy { e -> e.key.lowercase() }, it in opaqueNames) }
        val entries = shared.filterNot { it.key.substringBefore('/') in encryptedNames }
            .sortedBy { it.key.lowercase() } +
            registered.entries.sortedBy { it.key.lowercase() }.flatMap { (_, entries) ->
                entries.sortedBy { it.key.lowercase() }
            }
        _state.update { it.copy(entries = entries, encrypted = encrypted) }
    }

    private suspend fun reduce(intent: PrefsEditorIntent) {
        when (intent) {
            is PrefsEditorIntent.Search -> _state.update { it.copy(query = intent.query) }

            is PrefsEditorIntent.ToggleReveal -> _state.update {
                val id = intent.entry.id
                it.copy(revealed = if (id in it.revealed) it.revealed - id else it.revealed + id)
            }

            is PrefsEditorIntent.ToggleEncrypted -> _state.update {
                val open = intent.name in it.expandedEncrypted
                it.copy(
                    expandedEncrypted = if (open) {
                        it.expandedEncrypted - intent.name
                    } else {
                        it.expandedEncrypted +
                            intent.name
                    },
                )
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
                val key = intent.entry.key
                write(intent.entry, { remove(key) }, { remove(key) })
                Log.d(TAG, "Deleted key ${intent.entry.path}")
            }

            PrefsEditorIntent.RequestClearAll -> _state.update { it.copy(confirmingClearAll = true) }

            PrefsEditorIntent.CancelClearAll -> _state.update { it.copy(confirmingClearAll = false) }

            PrefsEditorIntent.ConfirmClearAll -> {
                _state.update { it.copy(confirmingClearAll = false) }
                withContext(Dispatchers.IO) { source.clear() }
                stores.value.forEach { store -> guarded(store) { clear() } }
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
        val key = editing.entry.key
        write(editing.entry, { put(key, parsed) }, { put(key, parsed) })
        Log.d(TAG, "Updated key ${editing.entry.path} (${editing.entry.type.label})")
        _state.update { it.copy(editing = null) }
    }

    /** Sends the write to the store [entry] came from. */
    private suspend fun write(
        entry: PrefEntry,
        toShared: PrefsSource.() -> Unit,
        toStore: suspend PreferenceStore.() -> Unit,
    ) {
        val name = entry.store?.name
        if (name == null) {
            withContext(Dispatchers.IO) { source.toShared() }
            return
        }
        val store = stores.value.firstOrNull { it.name == name } ?: return
        guarded(store, toStore)
    }

    // The app's store may fail a write, for example on a full disk; that must not take the app down.
    private suspend fun guarded(store: PreferenceStore, block: suspend PreferenceStore.() -> Unit) {
        try {
            withContext(Dispatchers.IO) { store.block() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Could not write to ${store.kind} ${store.name}", e)
        }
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

private fun PreferenceStore.changes(): Flow<Map<String, Any>> = callbackFlow {
    val registration = observe { trySend(it) }
    awaitClose { registration.close() }
}.conflate()
    .catch { Log.w("Bugeye", "Could not read $kind $name", it) }
    .flowOn(Dispatchers.IO)
