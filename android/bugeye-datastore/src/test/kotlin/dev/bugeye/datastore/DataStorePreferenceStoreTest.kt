package dev.bugeye.datastore

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.byteArrayPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataStorePreferenceStoreTest {

    @get:Rule
    val folder = TemporaryFolder()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dataStore by lazy {
        PreferenceDataStoreFactory.create(scope = scope) { File(folder.root, "settings.preferences_pb") }
    }
    private val store by lazy { DataStorePreferenceStore("settings", dataStore) }

    private val darkMode = booleanPreferencesKey("dark_mode")
    private val launches = intPreferencesKey("launches")
    private val lastSync = longPreferencesKey("last_sync")
    private val fontScale = floatPreferencesKey("font_scale")
    private val ratio = doublePreferencesKey("ratio")
    private val username = stringPreferencesKey("username")
    private val topics = stringSetPreferencesKey("topics")
    private val avatar = byteArrayPreferencesKey("avatar")

    @After
    fun stop() = scope.cancel()

    private fun seed() = runBlocking {
        dataStore.edit {
            it[darkMode] = true
            it[launches] = 3
            it[lastSync] = 1_700_000_000_000L
            it[fontScale] = 1.5f
            it[ratio] = 0.25
            it[username] = "ada"
            it[topics] = setOf("news", "sport")
            it[avatar] = byteArrayOf(1, 2, 3)
        }
    }

    /** What a listener was handed, in order, as the Preferences screen receives it. */
    private class Seen<T> : (T) -> Unit {
        private val queue = LinkedBlockingQueue<T>()

        override fun invoke(value: T) = queue.put(value)

        fun until(what: String, done: (T) -> Boolean): T {
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            while (true) {
                val left = deadline - System.nanoTime()
                val next = queue.poll(left.coerceAtLeast(0), TimeUnit.NANOSECONDS)
                    ?: throw AssertionError("Timed out waiting for $what")
                if (done(next)) return next
            }
        }

        fun isEmpty() = queue.isEmpty()
    }

    @Test
    fun readsEveryTypeByKeyName() {
        seed()
        val seen = Seen<Map<String, Any>>()

        store.observe(seen).use {
            val values = seen.until("the seeded values") { it.size == 8 }
            assertEquals(true, values["dark_mode"])
            assertEquals(3, values["launches"])
            assertEquals(1_700_000_000_000L, values["last_sync"])
            assertEquals(1.5f, values["font_scale"])
            assertEquals(0.25, values["ratio"])
            assertEquals("ada", values["username"])
            assertEquals(setOf("news", "sport"), values["topics"])
            assertArrayEquals(byteArrayOf(1, 2, 3), values["avatar"] as ByteArray)
        }
    }

    @Test
    fun editsEachTypeAndTheAppsOwnCollectorSeesIt() {
        seed()
        val app = Seen<Preferences>()
        scope.launch { dataStore.data.collect { app(it) } }

        runBlocking {
            store.put("dark_mode", false)
            store.put("launches", 4)
            store.put("last_sync", 1_800_000_000_000L)
            store.put("font_scale", 2.5f)
            store.put("ratio", 0.5)
            store.put("topics", setOf("news", "music"))
            store.put("username", "grace")
        }

        // The app reads with its own typed keys, so a value stored with the wrong type would not match.
        val latest = app.until("the last edit") { it[username] == "grace" }
        assertEquals(false, latest[darkMode])
        assertEquals(4, latest[launches])
        assertEquals(1_800_000_000_000L, latest[lastSync])
        assertEquals(2.5f, latest[fontScale])
        assertEquals(0.5, latest[ratio])
        assertEquals(setOf("news", "music"), latest[topics])
        assertArrayEquals(byteArrayOf(1, 2, 3), latest[avatar])
    }

    @Test
    fun removesOneKeyOfAnyTypeAndClearsAll() {
        seed()

        runBlocking { store.remove("dark_mode") }
        val afterRemove = runBlocking { dataStore.data.first() }
        assertNull(afterRemove[darkMode])
        assertEquals(7, afterRemove.asMap().size)

        runBlocking { store.clear() }
        assertTrue(runBlocking { dataStore.data.first() }.asMap().isEmpty())
    }

    @Test
    fun followsTheAppsWritesUntilClosed() {
        val seen = Seen<Map<String, Any>>()
        val registration = store.observe(seen)
        seen.until("the empty store") { it.isEmpty() }

        runBlocking { dataStore.edit { it[launches] = 1 } }
        assertEquals(1, seen.until("the app's write") { it.isNotEmpty() }["launches"])

        registration.close()
        runBlocking { dataStore.edit { it[launches] = 2 } }
        Thread.sleep(200)
        assertTrue("A closed registration must stop listening", seen.isEmpty())
    }

    @Test
    fun aStoreThatCannotBeReadEndsQuietly() {
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flow { throw IOException("Corrupt file") }
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences) = throw IOException()
        }
        val seen = Seen<Map<String, Any>>()
        val uncaught = LinkedBlockingQueue<Throwable>()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.put(e) }
        try {
            val registration = DataStorePreferenceStore("broken", broken).observe(seen)
            Thread.sleep(200)
            registration.close()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }

        assertTrue(seen.isEmpty())
        assertTrue(uncaught.toString(), uncaught.isEmpty())
    }

    @Test
    fun theSameInstanceUnderTheSameNameIsOneStore() {
        assertEquals(DataStorePreferenceStore("settings", dataStore), store)
        assertEquals(DataStorePreferenceStore("settings", dataStore).hashCode(), store.hashCode())
        assertNotEquals(DataStorePreferenceStore("account", dataStore), store)
        assertEquals("DataStore", store.kind)
    }
}
