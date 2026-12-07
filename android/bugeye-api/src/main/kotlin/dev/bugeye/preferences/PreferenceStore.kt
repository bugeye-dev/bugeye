package dev.bugeye.preferences

import dev.bugeye.BugeyeInternalApi

/** A key-value store the app registers for the Preferences screen, such as a Preferences DataStore. */
@BugeyeInternalApi
public interface PreferenceStore {
    /** The name the app registered it under. A later store with the same name replaces it. */
    public val name: String

    /** The kind of store, shown next to [name], such as "DataStore". */
    public val kind: String

    /** Calls [listener], on any thread, with every key and value now and after each change, until closed. */
    public fun observe(listener: (Map<String, Any>) -> Unit): AutoCloseable

    /** Writes [value] under [key] with the value's own type. */
    public suspend fun put(key: String, value: Any)

    /** Removes [key]. */
    public suspend fun remove(key: String)

    /** Removes every key. */
    public suspend fun clear()
}
