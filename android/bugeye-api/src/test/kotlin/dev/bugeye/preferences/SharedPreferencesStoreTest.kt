package dev.bugeye.preferences

import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import dev.bugeye.Bugeye
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class SharedPreferencesStoreTest {

    private lateinit var prefs: SharedPreferences
    private lateinit var store: SharedPreferencesStore

    @Before
    fun setUp() {
        prefs =
            ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("secure", Context.MODE_PRIVATE)
        prefs.edit().clear().putString("name", "ada").commit()
        store = SharedPreferencesStore("secure", prefs)
    }

    @Test
    fun itReadsAndFollowsChanges() {
        val seen = mutableListOf<Map<String, Any>>()
        val registration = store.observe { seen += it }
        assertEquals(mapOf<String, Any>("name" to "ada"), seen.last())

        prefs.edit().putInt("launches", 3).commit()
        assertEquals(mapOf<String, Any>("name" to "ada", "launches" to 3), seen.last())

        registration.close()
        val count = seen.size
        prefs.edit().putInt("launches", 4).commit()
        assertEquals(count, seen.size)
        assertEquals("SharedPreferences", store.kind)
    }

    @Test
    fun itWritesEveryTypeAndRemovesAndClears() = runBlocking {
        store.put("flag", true)
        store.put("n", 7)
        store.put("big", 9_000_000_000L)
        store.put("f", 1.5f)
        store.put("d", 0.25)
        store.put("tags", setOf("a", "b"))
        assertEquals(true, prefs.getBoolean("flag", false))
        assertEquals(7, prefs.getInt("n", 0))
        assertEquals(9_000_000_000L, prefs.getLong("big", 0))
        assertEquals(1.5f, prefs.getFloat("f", 0f))
        assertEquals("0.25", prefs.getString("d", null))
        assertEquals(setOf("a", "b"), prefs.getStringSet("tags", null))

        store.remove("flag")
        assertTrue("flag" !in prefs.all)
        store.clear()
        assertTrue(prefs.all.isEmpty())
    }

    @Test
    fun registeringWithoutARuntimeIsANoOp() {
        Bugeye.resetForTest(runtimePresent = false)
        Bugeye.registerSharedPreferences("secure", prefs)
        assertTrue(!Bugeye.isInstalled)
    }

    @Test
    fun theSameNameAndInstanceAreEqual() {
        assertEquals(store, SharedPreferencesStore("secure", prefs))
    }
}
