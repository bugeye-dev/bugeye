package dev.bugeye.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import dev.bugeye.Bugeye
import dev.bugeye.BugeyeRuntime
import dev.bugeye.preferences.PreferenceStore
import java.lang.reflect.Proxy
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BugeyeDataStoreTest {

    private class UntouchedDataStore : DataStore<Preferences> {
        var touched = false

        override val data: Flow<Preferences>
            get() = emptyFlow<Preferences>().also { touched = true }

        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            touched = true
            error("Bugeye must not write without its runtime")
        }
    }

    @Test
    fun withoutTheRuntimeRegisteringTouchesNothingAndKeepsNothing() {
        // This module's tests have no runtime on the classpath, as in a release build.
        val dataStore = UntouchedDataStore()
        BugeyeDataStore.register(name = "settings", dataStore = dataStore)
        BugeyeDataStore.register(name = "settings", dataStore = dataStore)

        assertFalse(dataStore.touched)
        assertFalse(Bugeye.isInstalled)

        val handed = mutableListOf<PreferenceStore>()
        val runtime = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(BugeyeRuntime::class.java)) {
                _,
                method,
                args,
            ->
            if (method.name == "registerPreferenceStore") handed += args[0] as PreferenceStore
            null
        } as BugeyeRuntime
        Bugeye.attachRuntime(runtime)
        assertTrue("Nothing was kept to hand over", handed.isEmpty())
    }
}
