package dev.bugeye.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dev.bugeye.Bugeye

/** Shows the app's Preferences DataStore instances on the Preferences screen. */
public object BugeyeDataStore {

    /**
     * Lists [dataStore] as [name], live and editable, reading its `data` and writing through `edit`.
     * Without the runtime, as in release builds, it does nothing and keeps no reference.
     */
    @JvmStatic
    public fun register(name: String, dataStore: DataStore<Preferences>) {
        Bugeye.registerPreferenceStore(DataStorePreferenceStore(name, dataStore))
    }
}
